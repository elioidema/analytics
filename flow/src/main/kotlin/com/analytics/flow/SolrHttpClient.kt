package com.analytics.flow

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

class SolrHttpClient(
    baseUrl: String
) {
    private val solrUrl = baseUrl.trimEnd('/')
    private val mapper = ObjectMapper()
    private val client: HttpClient = HttpClient.newBuilder()
        .version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(Duration.ofSeconds(10))
        .build()

    fun isAlive(): Boolean {
        return try {
            val req = HttpRequest.newBuilder()
                .uri(URI.create("$solrUrl/admin/cores?action=STATUS&wt=json"))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build()
            val resp = client.send(req, HttpResponse.BodyHandlers.discarding())
            resp.statusCode() == 200
        } catch (_: Exception) {
            false
        }
    }

    fun coreExists(coreName: String): Boolean {
        val encoded = encode(coreName)
        val req = HttpRequest.newBuilder()
            .uri(URI.create("$solrUrl/admin/cores?action=STATUS&core=$encoded&wt=json"))
            .GET()
            .build()
        val resp = client.send(req, HttpResponse.BodyHandlers.ofString())
        if (resp.statusCode() != 200) error("Solr STATUS failed (${resp.statusCode()}): ${resp.body()}")
        val root = mapper.readTree(resp.body())
        val coreNode = root.path("status").path(coreName)
        return coreNode.isObject && coreNode.has("name")
    }

    fun ensureCore(coreName: String, projectDataDir: Path, configSet: String = "endeca_default") {
        if (coreExists(coreName)) return

        Files.createDirectories(projectDataDir)
        val propsFile = projectDataDir.resolve("core.properties")
        if (Files.exists(propsFile)) {
            // Core directory already has core.properties; ask Solr to reload/create or verify
            val instanceDir = encode(projectDataDir.toAbsolutePath().normalize().toString())
            val createUrl = "$solrUrl/admin/cores?action=CREATE&name=${encode(coreName)}&instanceDir=$instanceDir&configSet=${encode(configSet)}&dataDir=index&wt=json"
            // If core.properties exists, Solr CREATE refuses unless removed first; remove & let CREATE write it or rewrite relative after
            Files.deleteIfExists(propsFile)
            val resp = sendGet(createUrl)
            if (resp.statusCode() != 200) error("Failed to create Solr core '$coreName': ${resp.body()}")
        } else {
            val instanceDir = encode(projectDataDir.toAbsolutePath().normalize().toString())
            val createUrl = "$solrUrl/admin/cores?action=CREATE&name=${encode(coreName)}&instanceDir=$instanceDir&configSet=${encode(configSet)}&dataDir=index&wt=json"
            val resp = sendGet(createUrl)
            if (resp.statusCode() != 200) error("Failed to create Solr core '$coreName': ${resp.body()}")
        }
        // Rewrite core.properties cleanly with strictly relative paths so the folder stays 100% movable
        Files.writeString(
            propsFile,
            "name=$coreName\nconfigSet=$configSet\ndataDir=index\n",
            StandardCharsets.UTF_8
        )
    }

    fun deleteAll(coreName: String) {
        val body = """{"delete":{"query":"*:*"}}""".toByteArray(StandardCharsets.UTF_8)
        val req = HttpRequest.newBuilder()
            .uri(URI.create("$solrUrl/${encode(coreName)}/update?commit=true"))
            .header("Content-Type", "application/json")
            .timeout(Duration.ofMinutes(2))
            .POST(HttpRequest.BodyPublishers.ofByteArray(body))
            .build()
        val resp = client.send(req, HttpResponse.BodyHandlers.ofString())
        if (resp.statusCode() != 200) {
            error("Solr deleteAll failed (${resp.statusCode()}): ${resp.body()}")
        }
    }

    fun postJsonBatch(coreName: String, jsonPayload: ByteArray) {
        val req = HttpRequest.newBuilder()
            .uri(URI.create("$solrUrl/${encode(coreName)}/update/json/docs"))
            .header("Content-Type", "application/json")
            .timeout(Duration.ofMinutes(5))
            .POST(HttpRequest.BodyPublishers.ofByteArray(jsonPayload))
            .build()
        val resp = client.send(req, HttpResponse.BodyHandlers.ofString())
        if (resp.statusCode() != 200) {
            error("Solr batch update failed (${resp.statusCode()}): ${resp.body()}")
        }
    }

    fun commit(coreName: String) {
        val req = HttpRequest.newBuilder()
            .uri(URI.create("$solrUrl/${encode(coreName)}/update?commit=true&waitSearcher=true&wt=json"))
            .header("Content-Type", "application/json")
            .timeout(Duration.ofMinutes(5))
            .POST(HttpRequest.BodyPublishers.ofString("{}"))
            .build()
        val resp = client.send(req, HttpResponse.BodyHandlers.ofString())
        if (resp.statusCode() != 200) {
            error("Solr commit failed (${resp.statusCode()}): ${resp.body()}")
        }
    }

    fun query(coreName: String, jsonQuery: String): Pair<JsonNode, Double> {
        val startNs = System.nanoTime()
        val req = HttpRequest.newBuilder()
            .uri(URI.create("$solrUrl/${encode(coreName)}/query"))
            .header("Content-Type", "application/json")
            .timeout(Duration.ofMinutes(2))
            .POST(HttpRequest.BodyPublishers.ofString(jsonQuery))
            .build()
        val resp = client.send(req, HttpResponse.BodyHandlers.ofString())
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
        if (resp.statusCode() != 200) {
            error("Solr query failed (${resp.statusCode()}): ${resp.body()}")
        }
        return mapper.readTree(resp.body()) to elapsedMs
    }

    private fun sendGet(url: String): HttpResponse<String> {
        val req = HttpRequest.newBuilder()
            .uri(URI.create(url))
            .timeout(Duration.ofSeconds(30))
            .GET()
            .build()
        return client.send(req, HttpResponse.BodyHandlers.ofString())
    }

    private fun encode(v: String): String = URLEncoder.encode(v, StandardCharsets.UTF_8)
}
