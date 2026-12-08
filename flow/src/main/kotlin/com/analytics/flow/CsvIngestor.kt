package com.analytics.flow

import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonGenerator
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import de.siegmar.fastcsv.reader.CsvReader
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

object CsvFileResolver {
    fun resolve(flowDir: Path, pattern: String): List<Path> {
        val hasGlob = pattern.contains('*') || pattern.contains('?') || pattern.contains('[')
        if (!hasGlob) {
            val single = flowDir.resolve(pattern).normalize()
            require(Files.exists(single)) { "Source file not found: $single" }
            return listOf(single)
        }

        val normalized = pattern.replace('\\', '/')
        val firstWildcard = normalized.indexOfFirst { it == '*' || it == '?' || it == '[' }
        val lastSlashBeforeWild = normalized.lastIndexOf('/', firstWildcard)
        val baseDir = if (lastSlashBeforeWild >= 0) {
            flowDir.resolve(normalized.substring(0, lastSlashBeforeWild)).normalize()
        } else {
            flowDir.normalize()
        }
        val globTail = if (lastSlashBeforeWild >= 0) normalized.substring(lastSlashBeforeWild + 1) else normalized
        require(Files.exists(baseDir)) { "Source directory not found: $baseDir" }

        val matcher = FileSystems.getDefault().getPathMatcher("glob:$globTail")
        val matched = Files.walk(baseDir).use { stream ->
            stream
                .filter { Files.isRegularFile(it) }
                .filter { p ->
                    val rel = baseDir.relativize(p)
                    matcher.matches(rel) || matcher.matches(p.fileName)
                }
                .sorted()
                .toList()
        }
        require(matched.isNotEmpty()) { "No source files matched pattern '$pattern' under $baseDir" }
        return matched
    }
}

/**
 * Unified high-throughput streaming ingestor supporting:
 *   - CSV files / globs (FastCSV)
 *   - JSONL / NDJSON files / globs (Jackson streaming, supports dot-notation nested fields)
 *   - SQL databases via JDBC (ResultSet cursor streaming + incremental watermark sync + dynamic vendor JARs)
 */
class CsvIngestor(
    private val solr: SolrHttpClient
) {
    private val jsonFactory = JsonFactory()
    private val jsonMapper = ObjectMapper()

    data class IngestResult(
        val totalRows: Long,
        val filteredRows: Long,
        val badRows: Long,
        val filesProcessed: Int,
        val swapped: Boolean,
        val streamSeconds: Double,
        val commitSeconds: Double,
        val totalSeconds: Double,
        val newWatermark: String? = null
    )

    private class RowStreamStats {
        var indexedRows: Long = 0L
        var filteredRows: Long = 0L
        var badRows: Long = 0L
        var lastLogRows: Long = 0L
        var inBatch: Int = 0
        var maxWatermark: String? = null
    }

    fun run(projectName: String, projectDir: Path): IngestResult {
        val flowDir = projectDir.resolve("flow")
        val dataDir = projectDir.resolve("data")
        val configFile = flowDir.resolve("flow.yaml")
        require(Files.exists(configFile)) { "Missing flow config: $configFile" }

        val config = FlowConfigLoader.load(configFile)
        require(config.activeSourceCount() == 1) {
            "flow.yaml must define exactly one source block: 'csv:', 'jsonl:', or 'jdbc:'"
        }

        val rowTransform: RowTransform? = config.transformScript?.let { scriptRel ->
            val scriptPath = flowDir.resolve(scriptRel).normalize()
            println("   Compiling transform script: $scriptPath")
            TransformCompiler.compile(scriptPath)
        }

        val csvFiles = config.csv?.let { CsvFileResolver.resolve(flowDir, it.file) } ?: emptyList()
        val jsonlFiles = config.jsonl?.let { CsvFileResolver.resolve(flowDir, it.file) } ?: emptyList()

        // Read incremental watermark if configured on JDBC
        val watermarkFile = dataDir.resolve(".watermark")
        val mode = config.mode.lowercase()
        val activeWatermark: String? = config.jdbc?.watermarkColumn?.let {
            if (mode == "upsert" && Files.exists(watermarkFile)) {
                Files.readString(watermarkFile, StandardCharsets.UTF_8).trim().ifEmpty { config.jdbc.watermarkInitial }
            } else {
                config.jdbc.watermarkInitial
            }
        }

        when {
            config.csv != null -> {
                val totalBytes = csvFiles.sumOf { Files.size(it) }
                println("== Running CSV flow for project '$projectName' ==")
                println(
                    String.format(
                        Locale.US,
                        "   Files: %d (%.1f MB total) | Mode: %s | Batch: %d | Threads: %d",
                        csvFiles.size, totalBytes / 1_048_576.0, config.mode, config.batchSize, config.threads
                    )
                )
            }
            config.jsonl != null -> {
                val totalBytes = jsonlFiles.sumOf { Files.size(it) }
                println("== Running JSONL flow for project '$projectName' ==")
                println(
                    String.format(
                        Locale.US,
                        "   Files: %d (%.1f MB total) | Mode: %s | Batch: %d | Threads: %d",
                        jsonlFiles.size, totalBytes / 1_048_576.0, config.mode, config.batchSize, config.threads
                    )
                )
            }
            config.jdbc != null -> {
                println("== Running JDBC SQL flow for project '$projectName' ==")
                val wmInfo = if (config.jdbc.watermarkColumn != null) " | Watermark(${config.jdbc.watermarkColumn})>$activeWatermark" else ""
                println(
                    String.format(
                        Locale.US,
                        "   URL: %s | FetchSize: %d | Mode: %s%s",
                        EnvInterpolator.resolve(config.jdbc.url), config.jdbc.fetchSize, config.mode, wmInfo
                    )
                )
            }
        }

        // Determine target core (supports zero-downtime slot_a <-> slot_b atomic SWAP)
        val existingInfo = solr.getCoreInfo(projectName)
        var targetCore = projectName
        var stagingCore: String? = null
        var targetSlotDir: Path? = null

        if (mode == "swap") {
            if (existingInfo == null) {
                val slotA = dataDir.resolve("slot_a")
                solr.createCore(projectName, slotA)
                targetSlotDir = slotA
            } else {
                val activeFolder = existingInfo.instanceDir.fileName?.toString()
                if (activeFolder == "slot_a" || activeFolder == "slot_b") {
                    val nextSlotName = if (activeFolder == "slot_a") "slot_b" else "slot_a"
                    val nextSlotDir = dataDir.resolve(nextSlotName)
                    val stageName = "${projectName}__staging"
                    if (solr.coreExists(stageName)) {
                        solr.unloadCore(stageName, deleteData = true)
                    }
                    if (Files.exists(nextSlotDir)) {
                        nextSlotDir.toFile().deleteRecursively()
                    }
                    println("   Zero-downtime SWAP: active=$activeFolder -> staging=$nextSlotName ($stageName)")
                    solr.createCore(stageName, nextSlotDir)
                    targetCore = stageName
                    stagingCore = stageName
                    targetSlotDir = nextSlotDir
                } else {
                    println("   Note: core '$projectName' uses legacy data/ layout (not slot_a/slot_b); falling back to in-place replace.")
                    print("   Clearing existing index... ")
                    solr.deleteAll(projectName)
                    println("done.")
                }
            }
        } else {
            val defaultDir = if (Files.exists(dataDir.resolve("core.properties"))) dataDir else dataDir.resolve("slot_a")
            solr.ensureCore(projectName, defaultDir)
            if (mode == "replace") {
                print("   Clearing existing index... ")
                solr.deleteAll(projectName)
                println("done.")
            }
        }

        val startNs = System.nanoTime()
        val threads = config.threads.coerceAtLeast(1)
        val batchSize = config.batchSize.coerceAtLeast(100)
        val sentinel = ByteArray(0)
        val queue = ArrayBlockingQueue<ByteArray>(threads * 2)
        val workerError = AtomicReference<Throwable?>(null)

        val executor = Executors.newFixedThreadPool(threads)
        repeat(threads) {
            executor.submit {
                try {
                    while (true) {
                        val batch = queue.take()
                        if (batch === sentinel) {
                            queue.put(sentinel)
                            break
                        }
                        if (workerError.get() != null) continue
                        solr.postJsonBatch(targetCore, batch)
                    }
                } catch (t: Throwable) {
                    workerError.compareAndSet(null, t)
                }
            }
        }

        val stats = RowStreamStats()
        val baos = ByteArrayOutputStream(batchSize * 256)
        var gen: JsonGenerator = startBatch(baos)

        fun emitRow(
            sourceLabel: String,
            rowBuffer: Array<String>,
            fieldNames: List<String>,
            evaluators: List<(Array<String>) -> Any?>,
            filterFn: ((Array<String>) -> Boolean)?,
            docMap: LinkedHashMap<String, Any?>?
        ) {
            workerError.get()?.let { throw it }
            try {
                if (filterFn != null && !filterFn(rowBuffer)) {
                    stats.filteredRows++
                    return
                }

                if (rowTransform != null && docMap != null) {
                    docMap.clear()
                    for (f in fieldNames.indices) {
                        val value = evaluators[f](rowBuffer)
                        if (value != null) docMap[fieldNames[f]] = value
                    }
                    if (!rowTransform.transform(docMap)) {
                        stats.filteredRows++
                        return
                    }
                    gen.writeStartObject()
                    for ((k, v) in docMap) {
                        if (v != null) writeJsonValue(gen, k, v)
                    }
                    gen.writeEndObject()
                } else {
                    gen.writeStartObject()
                    for (f in fieldNames.indices) {
                        val value = evaluators[f](rowBuffer) ?: continue
                        writeJsonValue(gen, fieldNames[f], value)
                    }
                    gen.writeEndObject()
                }

                stats.inBatch++
                stats.indexedRows++

                if (stats.inBatch >= batchSize) {
                    gen.writeEndArray()
                    gen.close()
                    queue.put(baos.toByteArray())
                    baos.reset()
                    gen = startBatch(baos)
                    stats.inBatch = 0

                    if (stats.indexedRows - stats.lastLogRows >= 250_000) {
                        val elapsedSec = (System.nanoTime() - startNs) / 1_000_000_000.0
                        println(
                            String.format(
                                Locale.US,
                                "   [%,10d rows] %,8.0f docs/sec | elapsed %.1fs",
                                stats.indexedRows, stats.indexedRows / elapsedSec, elapsedSec
                            )
                        )
                        stats.lastLogRows = stats.indexedRows
                    }
                }
            } catch (ex: Exception) {
                if (!config.skipBadRows) throw ex
                stats.badRows++
                if (stats.badRows <= 5) {
                    System.err.println("   [WARN] Skipped bad row #${stats.badRows} in $sourceLabel: ${ex.message}")
                }
            }
        }

        val sourcesProcessed: Int
        try {
            when {
                config.csv != null -> {
                    sourcesProcessed = csvFiles.size
                    streamCsvSources(config, config.csv, csvFiles, rowTransform != null, ::emitRow)
                }
                config.jsonl != null -> {
                    sourcesProcessed = jsonlFiles.size
                    streamJsonlSources(config, config.jsonl, jsonlFiles, rowTransform != null, stats, ::emitRow)
                }
                else -> {
                    sourcesProcessed = 1
                    streamJdbcSource(flowDir, config, config.jdbc!!, activeWatermark, rowTransform != null, stats, ::emitRow)
                }
            }

            if (stats.inBatch > 0) {
                gen.writeEndArray()
                gen.close()
                queue.put(baos.toByteArray())
            } else {
                gen.close()
            }
        } catch (t: Throwable) {
            queue.put(sentinel)
            executor.shutdownNow()
            stagingCore?.let { runCatching { solr.unloadCore(it, deleteData = true) } }
            throw t
        }

        queue.put(sentinel)
        executor.shutdown()
        executor.awaitTermination(30, TimeUnit.MINUTES)
        workerError.get()?.let { err ->
            stagingCore?.let { runCatching { solr.unloadCore(it, deleteData = true) } }
            throw RuntimeException("Indexing failed", err)
        }

        val streamSec = (System.nanoTime() - startNs) / 1_000_000_000.0
        print("   Committing index (building DocValues & opening searcher)... ")
        val commitStartNs = System.nanoTime()
        solr.commit(targetCore)
        if (config.optimizeSegments != null && config.optimizeSegments > 0) {
            print("optimizing to ${config.optimizeSegments} segment(s)... ")
            solr.optimize(targetCore, config.optimizeSegments)
        }
        val commitSec = (System.nanoTime() - commitStartNs) / 1_000_000_000.0
        println(String.format(Locale.US, "done (%.2fs).", commitSec))

        var swapped = false
        if (stagingCore != null) {
            print("   Performing zero-downtime atomic SWAP ($projectName <-> $stagingCore)... ")
            solr.swapCores(projectName, stagingCore)
            targetSlotDir?.let { solr.writeRelativeCoreProperties(it, projectName) }
            solr.unloadCore(stagingCore, deleteData = true)
            swapped = true
            println("done!")
        }

        // Persist updated incremental watermark ONLY after commit/swap succeeds
        val savedWatermark = stats.maxWatermark?.also { wm ->
            Files.createDirectories(dataDir)
            Files.writeString(watermarkFile, wm, StandardCharsets.UTF_8)
            println("   Updated watermark (${config.jdbc?.watermarkColumn}) -> $wm")
        }

        val totalSec = (System.nanoTime() - startNs) / 1_000_000_000.0
        val rate = if (totalSec > 0) stats.indexedRows / totalSec else 0.0
        println(
            String.format(
                Locale.US,
                "== Ingested %,d rows (filtered: %,d, bad: %,d) in %.2fs (avg %,8.0f docs/sec; stream %.2fs + commit %.2fs) ==",
                stats.indexedRows, stats.filteredRows, stats.badRows, totalSec, rate, streamSec, commitSec
            )
        )
        return IngestResult(
            stats.indexedRows, stats.filteredRows, stats.badRows, sourcesProcessed,
            swapped, streamSec, commitSec, totalSec, savedWatermark
        )
    }

    private fun streamCsvSources(
        config: FlowConfig,
        csvCfg: CsvConfig,
        csvFiles: List<Path>,
        hasTransform: Boolean,
        emitRow: (String, Array<String>, List<String>, List<(Array<String>) -> Any?>, ((Array<String>) -> Boolean)?, LinkedHashMap<String, Any?>?) -> Unit
    ) {
        val delimiter = csvCfg.delimiter.firstOrNull() ?: ','
        val charset = Charset.forName(csvCfg.charset)

        for (csvPath in csvFiles) {
            Files.newBufferedReader(csvPath, charset).use { reader ->
                val csvReader = CsvReader.builder()
                    .fieldSeparator(delimiter)
                    .ofCsvRecord(reader)

                val iterator = csvReader.iterator()
                if (!iterator.hasNext()) return@use

                val headerIndex = HashMap<String, Int>()
                var firstDataRecord: de.siegmar.fastcsv.reader.CsvRecord? = null
                val colCount: Int

                if (csvCfg.hasHeader) {
                    val headerRecord = iterator.next()
                    colCount = headerRecord.fieldCount
                    for (i in 0 until colCount) {
                        headerIndex[headerRecord.getField(i).trim()] = i
                    }
                } else {
                    firstDataRecord = iterator.next()
                    colCount = firstDataRecord.fieldCount
                    for (i in 0 until colCount) {
                        headerIndex[i.toString()] = i
                    }
                }

                val (fieldNames, evaluators, filterFn) = compileMappings(config, headerIndex)
                var rowBuffer = Array(colCount) { "" }
                val docMap = if (hasTransform) LinkedHashMap<String, Any?>(fieldNames.size * 2) else null

                fun feed(rec: de.siegmar.fastcsv.reader.CsvRecord) {
                    if (rec.fieldCount > rowBuffer.size) rowBuffer = Array(rec.fieldCount) { "" }
                    for (i in 0 until rec.fieldCount) rowBuffer[i] = rec.getField(i)
                    for (i in rec.fieldCount until rowBuffer.size) rowBuffer[i] = ""
                    emitRow(csvPath.fileName.toString(), rowBuffer, fieldNames, evaluators, filterFn, docMap)
                }

                firstDataRecord?.let { feed(it) }
                while (iterator.hasNext()) feed(iterator.next())
            }
        }
    }

    private fun streamJsonlSources(
        config: FlowConfig,
        jsonlCfg: JsonlConfig,
        jsonlFiles: List<Path>,
        hasTransform: Boolean,
        stats: RowStreamStats,
        emitRow: (String, Array<String>, List<String>, List<(Array<String>) -> Any?>, ((Array<String>) -> Boolean)?, LinkedHashMap<String, Any?>?) -> Unit
    ) {
        val charset = Charset.forName(jsonlCfg.charset)
        // Extract all referenced JSON key paths from mapping + filter once
        val keyList = extractReferencedKeys(config)
        val headerIndex = HashMap<String, Int>(keyList.size * 2)
        keyList.forEachIndexed { idx, key -> headerIndex[key] = idx }
        val (fieldNames, evaluators, filterFn) = compileMappings(config, headerIndex)
        val rowBuffer = Array(keyList.size) { "" }
        val docMap = if (hasTransform) LinkedHashMap<String, Any?>(fieldNames.size * 2) else null

        for (file in jsonlFiles) {
            Files.newBufferedReader(file, charset).use { reader ->
                var lineNum = 0L
                while (true) {
                    val line = reader.readLine() ?: break
                    lineNum++
                    if (line.isBlank()) continue
                    try {
                        val root = jsonMapper.readTree(line)
                        for (i in keyList.indices) {
                            rowBuffer[i] = resolveJsonPath(root, keyList[i])
                        }
                        emitRow("${file.fileName}:$lineNum", rowBuffer, fieldNames, evaluators, filterFn, docMap)
                    } catch (ex: Exception) {
                        if (!config.skipBadRows) throw RuntimeException("Invalid JSON at ${file.fileName}:$lineNum: ${ex.message}", ex)
                        stats.badRows++
                        if (stats.badRows <= 5) {
                            System.err.println("   [WARN] Skipped bad JSON line ${file.fileName}:$lineNum: ${ex.message}")
                        }
                    }
                }
            }
        }
    }

    private fun extractReferencedKeys(config: FlowConfig): List<String> {
        val keys = linkedSetOf<String>()
        val varRegex = Regex("""\$\{([^}]+)}""")
        val fnArgRegex = Regex("""(?:double|long|int|bool|lower|upper|trim|coalesce|concat|replace|hierarchy|split|isoDate)\(([^)]+)\)""", RegexOption.IGNORE_CASE)

        fun scan(expr: String) {
            for (m in varRegex.findAll(expr)) keys.add(m.groupValues[1].trim())
            for (m in fnArgRegex.findAll(expr)) {
                for (rawArg in m.groupValues[1].split(',')) {
                    val a = rawArg.trim()
                    if (a.isEmpty() || a.startsWith("'") || a.startsWith("\"") || a.toDoubleOrNull() != null) continue
                    val clean = a.removePrefix("\${").removeSuffix("}")
                    if (!clean.contains('(')) keys.add(clean)
                }
            }
        }

        config.mapping.values.forEach(::scan)
        config.filter?.let(::scan)
        return keys.toList()
    }

    private fun resolveJsonPath(root: JsonNode, dotPath: String): String {
        var cur: JsonNode? = root
        for (part in dotPath.split('.')) {
            cur = cur?.get(part) ?: return ""
        }
        if (cur == null || cur.isNull || cur.isMissingNode) return ""
        return if (cur.isValueNode) cur.asText() else cur.toString()
    }

    private fun streamJdbcSource(
        flowDir: Path,
        config: FlowConfig,
        jdbcCfg: JdbcConfig,
        activeWatermark: String?,
        hasTransform: Boolean,
        stats: RowStreamStats,
        emitRow: (String, Array<String>, List<String>, List<(Array<String>) -> Any?>, ((Array<String>) -> Boolean)?, LinkedHashMap<String, Any?>?) -> Unit
    ) {
        JdbcDriverLoader.openConnection(flowDir, jdbcCfg).use { opened ->
            val conn = opened.connection
            runCatching { conn.autoCommit = false }
            runCatching { conn.isReadOnly = true }

            val hasWatermarkParam = activeWatermark != null && jdbcCfg.query.contains(":watermark")
            val sqlToRun = if (hasWatermarkParam) jdbcCfg.query.replace(":watermark", "?") else jdbcCfg.query

            val stmt: PreparedStatement = conn.prepareStatement(
                sqlToRun,
                ResultSet.TYPE_FORWARD_ONLY,
                ResultSet.CONCUR_READ_ONLY
            )
            stmt.use { ps ->
                if (jdbcCfg.fetchSize > 0) {
                    runCatching { ps.fetchSize = jdbcCfg.fetchSize }
                }
                if (hasWatermarkParam && activeWatermark != null) {
                    // Bind numeric watermark as Long/Double when possible, otherwise String/Timestamp-compatible string
                    val asLong = activeWatermark.toLongOrNull()
                    if (asLong != null) {
                        ps.setLong(1, asLong)
                    } else {
                        ps.setString(1, activeWatermark)
                    }
                }

                ps.executeQuery().use { rs ->
                    val meta = rs.metaData
                    val colCount = meta.columnCount
                    val headerIndex = HashMap<String, Int>(colCount * 4)
                    for (c in 1..colCount) {
                        val label = meta.getColumnLabel(c).trim()
                        headerIndex[label] = c - 1
                        headerIndex.putIfAbsent(label.lowercase(), c - 1)
                        headerIndex.putIfAbsent((c - 1).toString(), c - 1)
                    }

                    val wmColIdx: Int? = jdbcCfg.watermarkColumn?.let { wmCol ->
                        headerIndex[wmCol] ?: headerIndex[wmCol.lowercase()]
                            ?: error("jdbc.watermark_column '$wmCol' not found in SQL result columns: ${headerIndex.keys}")
                    }

                    val (fieldNames, evaluators, filterFn) = compileMappings(config, headerIndex)
                    val rowBuffer = Array(colCount) { "" }
                    val docMap = if (hasTransform) LinkedHashMap<String, Any?>(fieldNames.size * 2) else null

                    while (rs.next()) {
                        for (c in 1..colCount) {
                            rowBuffer[c - 1] = jdbcValueToString(rs.getObject(c))
                        }
                        if (wmColIdx != null) {
                            val wmVal = rowBuffer[wmColIdx]
                            if (wmVal.isNotEmpty()) {
                                stats.maxWatermark = pickMaxWatermark(stats.maxWatermark, wmVal)
                            }
                        }
                        emitRow("jdbc", rowBuffer, fieldNames, evaluators, filterFn, docMap)
                    }
                }
            }
        }
    }

    private fun pickMaxWatermark(current: String?, candidate: String): String {
        if (current == null) return candidate
        val curLong = current.toLongOrNull()
        val candLong = candidate.toLongOrNull()
        if (curLong != null && candLong != null) {
            return if (candLong >= curLong) candidate else current
        }
        return if (candidate >= current) candidate else current
    }

    private fun jdbcValueToString(value: Any?): String = when (value) {
        null -> ""
        is Timestamp -> value.toInstant().atOffset(ZoneOffset.UTC).format(DateTimeFormatter.ISO_INSTANT)
        is java.sql.Date -> value.toLocalDate().toString()
        else -> value.toString()
    }

    private fun compileMappings(
        config: FlowConfig,
        headerIndex: Map<String, Int>
    ): Triple<List<String>, List<(Array<String>) -> Any?>, ((Array<String>) -> Boolean)?> {
        val fieldNames = ArrayList<String>(config.mapping.size)
        val evaluators = ArrayList<(Array<String>) -> Any?>(config.mapping.size)
        for ((solrField, expr) in config.mapping) {
            fieldNames.add(solrField)
            evaluators.add(ExpressionCompiler.compile(expr, headerIndex))
        }
        val filterFn = config.filter?.let { ExpressionCompiler.compileFilter(it, headerIndex) }
        return Triple(fieldNames, evaluators, filterFn)
    }

    private fun startBatch(baos: ByteArrayOutputStream): JsonGenerator {
        val gen = jsonFactory.createGenerator(baos)
        gen.writeStartArray()
        return gen
    }

    private fun writeJsonValue(gen: JsonGenerator, field: String, value: Any) {
        when (value) {
            is String -> gen.writeStringField(field, value)
            is Double -> gen.writeNumberField(field, value)
            is Long -> gen.writeNumberField(field, value)
            is Int -> gen.writeNumberField(field, value)
            is Boolean -> gen.writeBooleanField(field, value)
            is List<*> -> {
                if (value.isEmpty()) return
                gen.writeArrayFieldStart(field)
                for (item in value) {
                    if (item != null) gen.writeString(item.toString())
                }
                gen.writeEndArray()
            }
            else -> gen.writeStringField(field, value.toString())
        }
    }
}
