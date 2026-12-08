package com.analytics.flow

import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonGenerator
import de.siegmar.fastcsv.reader.CsvReader
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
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
            require(Files.exists(single)) { "CSV file not found: $single" }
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
        require(Files.exists(baseDir)) { "CSV source directory not found: $baseDir" }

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
        require(matched.isNotEmpty()) { "No CSV files matched pattern '$pattern' under $baseDir" }
        return matched
    }
}

/**
 * Unified high-throughput streaming ingestor supporting BOTH:
 *   - CSV files / globs (FastCSV)
 *   - SQL databases via JDBC (ResultSet cursor streaming + dynamic vendor driver JARs)
 *
 * Both sources share the exact same pre-compiled ExpressionCompiler, row filtering,
 * in-memory compiled RowTransform hook, multi-threaded JSON batching, and zero-downtime
 * atomic core SWAP (slot_a <-> slot_b).
 */
class CsvIngestor(
    private val solr: SolrHttpClient
) {
    private val jsonFactory = JsonFactory()

    data class IngestResult(
        val totalRows: Long,
        val filteredRows: Long,
        val badRows: Long,
        val filesProcessed: Int,
        val swapped: Boolean,
        val streamSeconds: Double,
        val commitSeconds: Double,
        val totalSeconds: Double
    )

    private class RowStreamStats {
        var indexedRows: Long = 0L
        var filteredRows: Long = 0L
        var badRows: Long = 0L
        var lastLogRows: Long = 0L
        var inBatch: Int = 0
    }

    fun run(projectName: String, projectDir: Path): IngestResult {
        val flowDir = projectDir.resolve("flow")
        val dataDir = projectDir.resolve("data")
        val configFile = flowDir.resolve("flow.yaml")
        require(Files.exists(configFile)) { "Missing flow config: $configFile" }

        val config = FlowConfigLoader.load(configFile)
        require((config.csv != null) xor (config.jdbc != null)) {
            "flow.yaml must define exactly one source block: either 'csv:' or 'jdbc:'"
        }

        val rowTransform: RowTransform? = config.transformScript?.let { scriptRel ->
            val scriptPath = flowDir.resolve(scriptRel).normalize()
            println("   Compiling transform script: $scriptPath")
            TransformCompiler.compile(scriptPath)
        }

        val csvFiles = config.csv?.let { CsvFileResolver.resolve(flowDir, it.file) } ?: emptyList()

        if (config.csv != null) {
            val totalBytes = csvFiles.sumOf { Files.size(it) }
            println("== Running CSV flow for project '$projectName' ==")
            println(
                String.format(
                    Locale.US,
                    "   Files: %d (%.1f MB total) | Mode: %s | Batch: %d | Threads: %d",
                    csvFiles.size, totalBytes / 1_048_576.0, config.mode, config.batchSize, config.threads
                )
            )
        } else if (config.jdbc != null) {
            println("== Running JDBC SQL flow for project '$projectName' ==")
            println(
                String.format(
                    Locale.US,
                    "   URL: %s | FetchSize: %d | Mode: %s | Batch: %d | Threads: %d",
                    EnvInterpolator.resolve(config.jdbc.url), config.jdbc.fetchSize, config.mode, config.batchSize, config.threads
                )
            )
        }

        // Determine target core (supports zero-downtime slot_a <-> slot_b atomic SWAP)
        val mode = config.mode.lowercase()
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
            if (config.csv != null) {
                sourcesProcessed = csvFiles.size
                streamCsvSources(config, config.csv, csvFiles, rowTransform != null, ::emitRow)
            } else {
                sourcesProcessed = 1
                streamJdbcSource(flowDir, config, config.jdbc!!, rowTransform != null, ::emitRow)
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

        val totalSec = (System.nanoTime() - startNs) / 1_000_000_000.0
        val rate = if (totalSec > 0) stats.indexedRows / totalSec else 0.0
        println(
            String.format(
                Locale.US,
                "== Ingested %,d rows (filtered: %,d, bad: %,d) in %.2fs (avg %,8.0f docs/sec; stream %.2fs + commit %.2fs) ==",
                stats.indexedRows, stats.filteredRows, stats.badRows, totalSec, rate, streamSec, commitSec
            )
        )
        return IngestResult(stats.indexedRows, stats.filteredRows, stats.badRows, sourcesProcessed, swapped, streamSec, commitSec, totalSec)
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

    private fun streamJdbcSource(
        flowDir: Path,
        config: FlowConfig,
        jdbcCfg: JdbcConfig,
        hasTransform: Boolean,
        emitRow: (String, Array<String>, List<String>, List<(Array<String>) -> Any?>, ((Array<String>) -> Boolean)?, LinkedHashMap<String, Any?>?) -> Unit
    ) {
        JdbcDriverLoader.openConnection(flowDir, jdbcCfg).use { opened ->
            val conn = opened.connection
            // Cursor-based streaming requires autoCommit=false on PostgreSQL and several other JDBC drivers
            runCatching { conn.autoCommit = false }
            runCatching { conn.isReadOnly = true }

            conn.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY).use { stmt ->
                if (jdbcCfg.fetchSize > 0) {
                    runCatching { stmt.fetchSize = jdbcCfg.fetchSize }
                }
                stmt.executeQuery(jdbcCfg.query).use { rs ->
                    val meta = rs.metaData
                    val colCount = meta.columnCount
                    val headerIndex = HashMap<String, Int>(colCount * 4)
                    for (c in 1..colCount) {
                        val label = meta.getColumnLabel(c).trim()
                        headerIndex[label] = c - 1
                        // Also register lowercase alias so case-insensitive SQL engines (H2/Oracle/Postgres) match seamlessly
                        headerIndex.putIfAbsent(label.lowercase(), c - 1)
                        headerIndex.putIfAbsent((c - 1).toString(), c - 1)
                    }

                    val (fieldNames, evaluators, filterFn) = compileMappings(config, headerIndex)
                    val rowBuffer = Array(colCount) { "" }
                    val docMap = if (hasTransform) LinkedHashMap<String, Any?>(fieldNames.size * 2) else null

                    while (rs.next()) {
                        for (c in 1..colCount) {
                            rowBuffer[c - 1] = jdbcValueToString(rs.getObject(c))
                        }
                        emitRow("jdbc", rowBuffer, fieldNames, evaluators, filterFn, docMap)
                    }
                }
            }
        }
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
