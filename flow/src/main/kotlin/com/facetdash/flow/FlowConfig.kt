package com.facetdash.flow

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import com.fasterxml.jackson.module.kotlin.KotlinModule
import com.fasterxml.jackson.module.kotlin.readValue
import java.nio.file.Path

@JsonIgnoreProperties(ignoreUnknown = true)
data class FlowConfig(
    /** "replace" (clear & reload), "swap" (zero-downtime slot_a/slot_b atomic swap), or "upsert" */
    val mode: String = "replace",
    @JsonProperty("batch_size") val batchSize: Int = 5000,
    val threads: Int = 6,
    /** Optional: optimize index to N segments after a replace/swap load (e.g. 1 or 4) */
    @JsonProperty("optimize_segments") val optimizeSegments: Int? = null,
    @JsonProperty("skip_bad_rows") val skipBadRows: Boolean = false,
    /** Optional row filter expression (e.g. "long(quantity) > 0") */
    val filter: String? = null,
    val csv: CsvConfig? = null,
    val jsonl: JsonlConfig? = null,
    val jdbc: JdbcConfig? = null,
    val command: CommandConfig? = null,
    val stream: StreamConfig? = null,
    val mapping: Map<String, String>
) {
    val transformScript: String?
        get() = csv?.transformScript ?: jsonl?.transformScript ?: jdbc?.transformScript ?: command?.transformScript

    fun activeSourceCount(): Int = listOfNotNull(csv, jsonl, jdbc, command).size
}

@JsonIgnoreProperties(ignoreUnknown = true)
data class CsvConfig(
    // Single CSV file path or glob pattern relative to flow/ (e.g. "sources/sales_*.csv")
    val file: String,
    val delimiter: String = ",",
    @JsonProperty("has_header") val hasHeader: Boolean = true,
    val charset: String = "UTF-8",
    // Optional Java transform class relative to flow/ (compiled in-memory via JDK 21 javac)
    @JsonProperty("transform_script") val transformScript: String? = null
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class JsonlConfig(
    // Single JSONL/NDJSON file path or glob pattern relative to flow/ (e.g. "sources/events_*.jsonl")
    val file: String,
    val charset: String = "UTF-8",
    @JsonProperty("transform_script") val transformScript: String? = null
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class JdbcConfig(
    // JDBC connection URL (supports ${env:VAR} interpolation)
    val url: String,
    val user: String? = null,
    val password: String? = null,
    // Optional explicit JDBC driver class name (auto-discovered via ServiceLoader if omitted)
    val driver: String? = null,
    // Optional driver JAR path relative to flow/ (also auto-scans flow/drivers/ and engine/app/drivers/)
    @JsonProperty("driver_jar") val driverJar: String? = null,
    // SQL SELECT query (supports :watermark placeholder when watermark_column is configured)
    val query: String,
    @JsonProperty("fetch_size") val fetchSize: Int = 5000,
    // Optional incremental sync watermark column (stored in <project>/data/.watermark after commit)
    @JsonProperty("watermark_column") val watermarkColumn: String? = null,
    @JsonProperty("watermark_initial") val watermarkInitial: String = "0",
    // Optional Java transform class relative to flow/
    @JsonProperty("transform_script") val transformScript: String? = null
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class CommandConfig(
    /** Executable and arguments (e.g. ["python", "sources/fetch_api.py"]), run with cwd = projects/<name>/flow/ */
    val exec: List<String> = emptyList(),
    /** Optional extra environment variables passed to the command (supports ${env:VAR} interpolation) */
    val env: Map<String, String> = emptyMap(),
    val charset: String = "UTF-8",
    /** Optional incremental watermark JSON dot-path (passed via FACETDASH_WATERMARK env var and ${watermark} arg placeholder) */
    @JsonProperty("watermark_column") val watermarkColumn: String? = null,
    @JsonProperty("watermark_initial") val watermarkInitial: String = "0",
    /** Optional Java transform class relative to flow/ */
    @JsonProperty("transform_script") val transformScript: String? = null
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class StreamConfig(
    val enabled: Boolean = false,
    /** Flush & soft-commit buffered events to Solr at least every N milliseconds */
    @JsonProperty("flush_interval_ms") val flushIntervalMs: Long = 2000L,
    /** Flush early whenever N events accumulate in the streaming buffer */
    @JsonProperty("flush_batch_size") val flushBatchSize: Int = 200,
    /** Optional stop limit (0 = stream continuously until EOF or Ctrl+C) */
    @JsonProperty("max_events") val maxEvents: Long = 0L
)

object EnvInterpolator {
    private val envRegex = Regex("""\$\{env:([A-Za-z0-9_]+)(?::-(.*?))?}""")

    fun resolve(value: String?): String? {
        if (value == null) return null
        return envRegex.replace(value) { m ->
            val varName = m.groupValues[1]
            val defaultVal = m.groupValues[2]
            System.getenv(varName) ?: defaultVal
        }
    }
}

object FlowConfigLoader {
    private val yamlMapper: ObjectMapper = ObjectMapper(YAMLFactory())
        .registerModule(KotlinModule.Builder().build())

    fun load(path: Path): FlowConfig = yamlMapper.readValue(path.toFile())
}
