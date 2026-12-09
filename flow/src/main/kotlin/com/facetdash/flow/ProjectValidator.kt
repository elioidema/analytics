package com.facetdash.flow

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import de.siegmar.fastcsv.reader.CsvReader
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

data class ValidationReport(
    val errors: List<String>,
    val warnings: List<String>,
    val csvFilesMatched: Int,
    val dashboardsChecked: Int
) {
    val isValid: Boolean get() = errors.isEmpty()
}

object ProjectValidator {
    private val yamlMapper = ObjectMapper(YAMLFactory())
    private val jsonMapper = ObjectMapper()

    fun validate(projectName: String, projectDir: Path, explicitFile: String? = null): ValidationReport {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        var csvCount = 0
        var dashCount = 0

        if (!Files.isDirectory(projectDir)) {
            return ValidationReport(listOf("Project directory does not exist: $projectDir"), emptyList(), 0, 0)
        }

        // 1. Validate required 3-folder structure
        for (sub in listOf("data", "flow", "dashboards")) {
            if (!Files.isDirectory(projectDir.resolve(sub))) {
                errors.add("Missing required folder '$sub/' in $projectDir")
            }
        }

        // 2. Validate flow/*.yaml (single flow.yaml or multiple fact flow files + optional hierarchies.yaml)
        val flowDir = projectDir.resolve("flow")
        val flowFiles = if (Files.isDirectory(flowDir)) {
            try {
                FlowConfigLoader.resolveFlowFiles(flowDir, explicitFile)
            } catch (e: Exception) {
                if (!explicitFile.isNullOrBlank()) {
                    errors.add(e.message ?: "Missing flow config: $explicitFile")
                } else {
                    warnings.add("No flow YAML files found in flow/ (ingestion not configured yet).")
                }
                emptyList()
            }
        } else {
            emptyList()
        }

        for (flowYaml in flowFiles) {
            val fileLabel = flowYaml.fileName.toString()
            try {
                val cfg = FlowConfigLoader.load(flowYaml)
                val factName = FlowConfigLoader.effectiveFactName(flowYaml, cfg)
                if (cfg.mode.lowercase() !in setOf("replace", "replace_fact", "swap", "upsert")) {
                    errors.add("$fileLabel: invalid flow mode '${cfg.mode}'. Expected: replace, replace_fact, swap, or upsert.")
                }
                if (cfg.mode.equals("replace_fact", ignoreCase = true) && factName == null) {
                    errors.add("$fileLabel: 'mode: replace_fact' requires 'fact: <name>' (or a named fact file).")
                }
                if (cfg.mapping.isEmpty()) {
                    errors.add("$fileLabel: 'mapping' must define at least one field (including 'id').")
                } else if (!cfg.mapping.containsKey("id")) {
                    errors.add("$fileLabel: 'mapping' is missing required unique key field 'id'.")
                }
                if (cfg.activeSourceCount() != 1) {
                    errors.add("$fileLabel: must specify exactly one source block: 'csv:', 'jsonl:', 'jdbc:', or 'command:'.")
                }
                if (cfg.stream?.enabled == true && cfg.mode.lowercase() in setOf("swap", "replace_fact")) {
                    errors.add("$fileLabel: cannot combine 'stream.enabled: true' with 'mode: ${cfg.mode}'. Use 'mode: upsert' for streaming.")
                }

                // Validate merged hierarchies (project-level flow/hierarchies.yaml + per-file overrides)
                try {
                    val mergedH = FlowConfigLoader.loadMergedHierarchies(flowDir, cfg)
                    HierarchyEnricher.build(flowDir, mergedH)
                } catch (e: Exception) {
                    errors.add("$fileLabel hierarchies validation failed: ${e.message}")
                }

                // Validate JSONL source if configured
                cfg.jsonl?.let { jsonlCfg ->
                    if (jsonlCfg.file.trim() != "-") {
                        val files = try {
                            CsvFileResolver.resolve(flowDir, jsonlCfg.file)
                        } catch (e: Exception) {
                            warnings.add("$fileLabel JSONL check skipped: ${e.message}")
                            emptyList()
                        }
                        csvCount += files.size
                    }
                }

                // Validate external command plugin source if configured (does not execute it)
                cfg.command?.let { cmdCfg ->
                    if (cmdCfg.exec.isEmpty() || cmdCfg.exec.first().isBlank()) {
                        errors.add("$fileLabel: command.exec must be a non-empty list of [executable, ...args].")
                    }
                }

                // Validate CSV source if configured
                cfg.csv?.let { csvCfg ->
                    val files = try {
                        CsvFileResolver.resolve(flowDir, csvCfg.file)
                    } catch (e: Exception) {
                        warnings.add("$fileLabel CSV check skipped: ${e.message}")
                        emptyList()
                    }
                    csvCount += files.size

                    if (files.isNotEmpty()) {
                        val firstCsv = files.first()
                        val delim = csvCfg.delimiter.firstOrNull() ?: ','
                        Files.newBufferedReader(firstCsv, Charset.forName(csvCfg.charset)).use { r ->
                            val it = CsvReader.builder().fieldSeparator(delim).ofCsvRecord(r).iterator()
                            if (!it.hasNext()) {
                                errors.add("$fileLabel: CSV file is empty: $firstCsv")
                            } else {
                                val headerRec = it.next()
                                val headerIdx = HashMap<String, Int>()
                                for (i in 0 until headerRec.fieldCount) {
                                    val key = if (csvCfg.hasHeader) headerRec.getField(i).trim() else i.toString()
                                    headerIdx[key] = i
                                }
                                for ((field, expr) in cfg.mapping) {
                                    try {
                                        ExpressionCompiler.compile(expr, headerIdx)
                                    } catch (e: Exception) {
                                        errors.add("$fileLabel mapping '$field: $expr' failed: ${e.message}")
                                    }
                                }
                                cfg.filter?.let { fExpr ->
                                    try {
                                        ExpressionCompiler.compileFilter(fExpr, headerIdx)
                                    } catch (e: Exception) {
                                        errors.add("$fileLabel filter '$fExpr' failed: ${e.message}")
                                    }
                                }
                            }
                        }
                    }
                }

                // Validate JDBC source if configured
                cfg.jdbc?.let { jdbcCfg ->
                    val resolvedUrl = EnvInterpolator.resolve(jdbcCfg.url)?.trim()
                    if (resolvedUrl.isNullOrEmpty()) {
                        errors.add("$fileLabel: jdbc.url is empty or unresolved.")
                    }
                    if (jdbcCfg.query.isBlank()) {
                        errors.add("$fileLabel: jdbc.query must not be blank.")
                    }
                    jdbcCfg.driverJar?.let { jarRel ->
                        val jarPath = flowDir.resolve(jarRel).normalize()
                        if (!Files.exists(jarPath)) {
                            errors.add("$fileLabel: jdbc.driver_jar not found: $jarPath")
                        }
                    }
                }

                // Validate transform_script compiles cleanly
                cfg.transformScript?.let { scriptRel ->
                    try {
                        TransformCompiler.compile(flowDir.resolve(scriptRel).normalize())
                    } catch (e: Exception) {
                        errors.add("$fileLabel transform_script '$scriptRel' failed: ${e.message}")
                    }
                }
            } catch (e: Exception) {
                errors.add("Failed to parse flow/$fileLabel: ${e.message}")
            }
        }

        // 3. Validate dashboards/*.yaml|yml|json
        val dashDir = projectDir.resolve("dashboards")
        if (Files.isDirectory(dashDir)) {
            val dashFiles = Files.list(dashDir).use { s ->
                s.filter { Files.isRegularFile(it) }
                    .filter { it.fileName.toString().matches(Regex(".*\\.(ya?ml|json)$", RegexOption.IGNORE_CASE)) }
                    .sorted()
                    .toList()
            }
            if (dashFiles.isEmpty()) {
                warnings.add("No dashboard definitions (*.yaml / *.json) found in dashboards/.")
            }
            for (df in dashFiles) {
                dashCount++
                try {
                    val mapper = if (df.fileName.toString().endsWith(".json", true)) jsonMapper else yamlMapper
                    val node = mapper.readTree(df.toFile())
                    if (!node.hasNonNull("id")) errors.add("${df.fileName}: missing required 'id' field.")
                    if (!node.hasNonNull("title")) errors.add("${df.fileName}: missing required 'title' field.")
                    val facets = node.path("facets")
                    if (facets.isArray) {
                        for (f in facets) {
                            if (!f.hasNonNull("field")) errors.add("${df.fileName}: facet entry missing 'field'.")
                        }
                    }
                } catch (e: Exception) {
                    errors.add("${df.fileName}: invalid syntax — ${e.message}")
                }
            }
        }

        println("== Validation report for project '$projectName' ==")
        println("   CSV files matched: $csvCount | Dashboards checked: $dashCount")
        for (w in warnings) println("   [WARN]  $w")
        for (e in errors) println("   [ERROR] $e")
        if (errors.isEmpty()) println("   [OK] Project configuration is valid.")
        return ValidationReport(errors, warnings, csvCount, dashCount)
    }

    fun printStats(projectName: String, projectDir: Path, solr: SolrHttpClient) {
        println("== Project Stats: '$projectName' ==")
        println("   Path: $projectDir")
        val info = solr.getCoreInfo(projectName)
        if (info == null) {
            println("   Solr Core: NOT LOADED (run 'flow run $projectName' to create & ingest)")
        } else {
            println("   Solr Core:    ${info.name} (active dir: ${info.instanceDir.fileName})")
            println(String.format(Locale.US, "   Documents:    %,d (maxDoc: %,d, deleted: %,d)", info.numDocs, info.maxDoc, info.deletedDocs))
            println(String.format(Locale.US, "   Index Size:   %.1f MB (%.2f GB) across %d segment(s)", info.sizeInBytes / 1_048_576.0, info.sizeInBytes / 1_073_741_824.0, info.segmentCount))
        }
        val dashDir = projectDir.resolve("dashboards")
        if (Files.isDirectory(dashDir)) {
            val dashes = Files.list(dashDir).use { s ->
                s.filter { Files.isRegularFile(it) }.map { it.fileName.toString() }.sorted().toList()
            }
            println("   Dashboards:   ${if (dashes.isEmpty()) "(none)" else dashes.joinToString(", ")}")
        }
    }
}
