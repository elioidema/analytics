package com.analytics.flow

import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonGenerator
import de.siegmar.fastcsv.reader.CsvReader
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

class CsvIngestor(
    private val solr: SolrHttpClient
) {
    private val jsonFactory = JsonFactory()

    data class IngestResult(
        val totalRows: Long,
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
        val csvPath = flowDir.resolve(config.csv.file).normalize()
        require(Files.exists(csvPath)) { "CSV file not found: $csvPath" }

        println("== Running CSV flow for project '$projectName' ==")
        println("   CSV: $csvPath (${String.format("%.1f", Files.size(csvPath) / (1024.0 * 1024.0))} MB)")
        println("   Mode: ${config.mode} | Batch: ${config.batchSize} | Threads: ${config.threads}")

        solr.ensureCore(projectName, dataDir)
        if (config.mode.equals("replace", ignoreCase = true)) {
            print("   Clearing existing index... ")
            solr.deleteAll(projectName)
            println("done.")
        }

        val startNs = System.nanoTime()
        val threads = config.threads.coerceAtLeast(1)
        val batchSize = config.batchSize.coerceAtLeast(100)
        val sentinel = ByteArray(0)
        val queue = ArrayBlockingQueue<ByteArray>(threads * 2)
        val workerError = AtomicReference<Throwable?>(null)
        val docsPosted = AtomicLong(0)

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
                        solr.postJsonBatch(projectName, batch)
                    }
                } catch (t: Throwable) {
                    workerError.compareAndSet(null, t)
                }
            }
        }

        val delimiter = config.csv.delimiter.firstOrNull() ?: ','
        val charset = Charset.forName(config.csv.charset)
        var totalRows = 0L
        var lastLogRows = 0L

        Files.newBufferedReader(csvPath, charset).use { reader ->
            val csvReader = CsvReader.builder()
                .fieldSeparator(delimiter)
                .ofCsvRecord(reader)

            val iterator = csvReader.iterator()
            require(iterator.hasNext()) { "CSV file is empty: $csvPath" }

            val headerRecord = iterator.next()
            val headerIndex = HashMap<String, Int>(headerRecord.fieldCount * 2)
            for (i in 0 until headerRecord.fieldCount) {
                headerIndex[headerRecord.getField(i).trim()] = i
            }

            // Pre-compile mapping expressions once for maximum throughput
            val fieldNames = ArrayList<String>(config.mapping.size)
            val evaluators = ArrayList<(Array<String>) -> Any?>(config.mapping.size)
            for ((solrField, expr) in config.mapping) {
                fieldNames.add(solrField)
                evaluators.add(ExpressionCompiler.compile(expr, headerIndex))
            }

            val rowBuffer = Array(headerRecord.fieldCount) { "" }
            val baos = ByteArrayOutputStream(batchSize * 256)
            var gen: JsonGenerator = startBatch(baos)
            var inBatch = 0

            while (iterator.hasNext()) {
                workerError.get()?.let { throw it }

                val rec = iterator.next()
                val cols = minOf(rec.fieldCount, rowBuffer.size)
                for (i in 0 until cols) rowBuffer[i] = rec.getField(i)
                for (i in cols until rowBuffer.size) rowBuffer[i] = ""

                gen.writeStartObject()
                for (f in fieldNames.indices) {
                    val value = evaluators[f](rowBuffer) ?: continue
                    writeJsonValue(gen, fieldNames[f], value)
                }
                gen.writeEndObject()

                inBatch++
                totalRows++

                if (inBatch >= batchSize) {
                    gen.writeEndArray()
                    gen.close()
                    queue.put(baos.toByteArray())
                    docsPosted.addAndGet(inBatch.toLong())

                    baos.reset()
                    gen = startBatch(baos)
                    inBatch = 0

                    if (totalRows - lastLogRows >= 250_000) {
                        val elapsedSec = (System.nanoTime() - startNs) / 1_000_000_000.0
                        val rate = totalRows / elapsedSec
                        println(String.format("   [%,10d rows] %,8.0f docs/sec | elapsed %.1fs", totalRows, rate, elapsedSec))
                        lastLogRows = totalRows
                    }
                }
            }

            if (inBatch > 0) {
                gen.writeEndArray()
                gen.close()
                queue.put(baos.toByteArray())
                docsPosted.addAndGet(inBatch.toLong())
            } else {
                gen.close()
            }
        }

        queue.put(sentinel)
        executor.shutdown()
        executor.awaitTermination(30, TimeUnit.MINUTES)
        workerError.get()?.let { throw RuntimeException("Indexing failed", it) }

        val streamSec = (System.nanoTime() - startNs) / 1_000_000_000.0
        print("   Committing index (building DocValues & opening searcher)... ")
        val commitStartNs = System.nanoTime()
        solr.commit(projectName)
        val commitSec = (System.nanoTime() - commitStartNs) / 1_000_000_000.0
        val totalSec = (System.nanoTime() - startNs) / 1_000_000_000.0
        println(String.format("done (%.2fs).", commitSec))
        println(
            String.format(
                "== Ingested %,d rows in %.2fs (avg %,8.0f docs/sec; stream %.2fs + commit %.2fs) ==",
                totalRows, totalSec, totalRows / totalSec, streamSec, commitSec
            )
        )
        return IngestResult(totalRows, streamSec, commitSec, totalSec)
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
