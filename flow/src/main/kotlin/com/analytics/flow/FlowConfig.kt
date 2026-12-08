package com.analytics.flow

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
    val csv: CsvConfig,
    val mapping: Map<String, String>
)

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

object FlowConfigLoader {
    private val yamlMapper: ObjectMapper = ObjectMapper(YAMLFactory())
        .registerModule(KotlinModule.Builder().build())

    fun load(path: Path): FlowConfig = yamlMapper.readValue(path.toFile())
}
