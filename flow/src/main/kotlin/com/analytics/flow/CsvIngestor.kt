package com.analytics.flow

import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonGenerator
import de.siegmar.fastcsv.reader.CsvReader
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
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

        // Split into static base directory and relative glob pattern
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

    fun run(projectName: String, projectDir: Path): IngestResult {
        val flowDir = projectDir.resolve("flow")
        val dataDir = projectDir.resolve("data")
        val configFile = flowDir.resolve("flow.yaml")
        require(Files.exists(configFile)) { "Missing flow config: $configFile" }

        val config = FlowConfigLoader.load(configFile)
        val csvFiles = CsvFileResolver.resolve(flowDir, config.csv.file)
        val totalBytes = csvFiles.sumOf { Files.size(it) }

        val rowTransform: RowTransform? = config.csv.transformScript?.let { scriptRel ->
            val scriptPath = flowDir.resolve(scriptRel).normalize()
            println("   Compiling transform script: $scriptPath")
            TransformCompiler.compile(scriptPath)
        }

        println("== Running CSV flow for project '$projectName' ==")
        println(
            String.format(
                Locale.US,
                "   Files: %d (%.1f MB total) | Mode: %s | Batch: %d | Threads: %d",
                csvFiles.size, totalBytes / 1_048_576.0, config.mode, config.batchSize, config.threads
            )
        )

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

        val delimiter = config.csv.delimiter.firstOrNull() ?: ','
        val charset = Charset.forName(config.csv.charset)
        var indexedRows = 0L
        var filteredRows = 0L
        var badRows = 0L
        var lastLogRows = 0L

        val baos = ByteArrayOutputStream(batchSize * 256)
        var gen: JsonGenerator = startBatch(baos)
        var inBatch = 0

        try {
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

                    if (config.csv.hasHeader) {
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

                    val fieldNames = ArrayList<String>(config.mapping.size)
                    val evaluators = ArrayList<(Array<String>) -> Any?>(config.mapping.size)
                    for ((solrField, expr) in config.mapping) {
                        fieldNames.add(solrField)
                        evaluators.add(ExpressionCompiler.compile(expr, headerIndex))
                    }
                    val filterFn = config.filter?.let { ExpressionCompiler.compileFilter(it, headerIndex) }

                    var rowBuffer = Array(colCount) { "" }
                    val docMap = if (rowTransform != null) LinkedHashMap<String, Any?>(fieldNames.size * 2) else null

                    fun processRecord(rec: de.siegmar.fastcsv.reader.CsvRecord) {
                        workerError.get()?.let { throw it }

                        if (rec.fieldCount > rowBuffer.size) {
                            rowBuffer = Array(rec.fieldCount) { "" }
                        }
                        for (i in 0 until rec.fieldCount) rowBuffer[i] = rec.getField(i)
                        for (i in rec.fieldCount until rowBuffer.size) rowBuffer[i] = ""

                        try {
                            if (filterFn != null && !filterFn(rowBuffer)) {
                                filteredRows++
                                return
                            }

                            if (rowTransform != null && docMap != null) {
                                docMap.clear()
                                for (f in fieldNames.indices) {
                                    val value = evaluators[f](rowBuffer)
                                    if (value != null) docMap[fieldNames[f]] = value
                                }
                                if (!rowTransform.transform(docMap)) {
                                    filteredRows++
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

                            inBatch++
                            indexedRows++

                            if (inBatch >= batchSize) {
                                gen.writeEndArray()
                                gen.close()
                                queue.put(baos.toByteArray())
                                baos.reset()
                                gen = startBatch(baos)
                                inBatch = 0

                                if (indexedRows - lastLogRows >= 250_000) {
                                    val elapsedSec = (System.nanoTime() - startNs) / 1_000_000_000.0
                                    println(
                                        String.format(
                                            Locale.US,
                                            "   [%,10d rows] %,8.0f docs/sec | elapsed %.1fs",
                                            indexedRows, indexedRows / elapsedSec, elapsedSec
                                        )
                                    )
                                    lastLogRows = indexedRows
                                }
                            }
                        } catch (ex: Exception) {
                            if (!config.skipBadRows) throw ex
                            badRows++
                            if (badRows <= 5) {
                                System.err.println("   [WARN] Skipped bad row #$badRows in ${csvPath.fileName}: ${ex.message}")
                            }
                        }
                    }

                    firstDataRecord?.let { processRecord(it) }
                    while (iterator.hasNext()) {
                        processRecord(iterator.next())
                    }
                }
            }

            if (inBatch > 0) {
                gen.writeEndArray()
                gen.close()
                queue.put(baos.toByteArray())
            } else {
                gen.close()
            }
        } catch (t: Throwable) {
            queue.put(sentinel)
            executor.shutdownNow()
            // Clean up failed staging core so live core stays completely untouched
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
        val rate = if (totalSec > 0) indexedRows / totalSec else 0.0
        println(
            String.format(
                Locale.US,
                "== Ingested %,d rows (filtered: %,d, bad: %,d) in %.2fs (avg %,8.0f docs/sec; stream %.2fs + commit %.2fs) ==",
                indexedRows, filteredRows, badRows, totalSec, rate, streamSec, commitSec
            )
        )
        return IngestResult(indexedRows, filteredRows, badRows, csvFiles.size, swapped, streamSec, commitSec, totalSec)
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
