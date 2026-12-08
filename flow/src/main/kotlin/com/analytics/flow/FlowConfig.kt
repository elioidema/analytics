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
    val mode: String = "replace",
    @JsonProperty("batch_size") val batchSize: Int = 5000,
    val threads: Int = 6,
    val csv: CsvConfig,
    val mapping: Map<String, String>
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class CsvConfig(
    val file: String,
    val delimiter: String = ",",
    @JsonProperty("has_header") val hasHeader: Boolean = true,
    val charset: String = "UTF-8"
)

object FlowConfigLoader {
    private val yamlMapper: ObjectMapper = ObjectMapper(YAMLFactory())
        .registerModule(KotlinModule.Builder().build())

    fun load(path: Path): FlowConfig = yamlMapper.readValue(path.toFile())
}
