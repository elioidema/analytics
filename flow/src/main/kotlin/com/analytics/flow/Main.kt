package com.analytics.flow

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    if (args.isEmpty()) {
        printUsage()
        exitProcess(1)
    }

    val command = args[0].lowercase()
    val positional = mutableListOf<String>()
    val options = mutableMapOf<String, String>()

    var i = 1
    while (i < args.size) {
        val a = args[i]
        if (a.startsWith("--")) {
            val eqIdx = a.indexOf('=')
            if (eqIdx > 0) {
                options[a.substring(2, eqIdx)] = a.substring(eqIdx + 1)
            } else if (i + 1 < args.size) {
                options[a.substring(2)] = args[++i]
            } else {
                options[a.substring(2)] = "true"
            }
        } else {
            positional.add(a)
        }
        i++
    }

    val projectsDir = Paths.get(
        options["projects-dir"]
            ?: System.getenv("ANALYTICS_PROJECTS_DIR")
            ?: "../projects"
    ).toAbsolutePath().normalize()

    val solrUrl = options["solr"]
        ?: System.getenv("ANALYTICS_SOLR_URL")
        ?: "http://localhost:8080/solr"

    when (command) {
        "init" -> {
            val project = positional.firstOrNull() ?: fail("Usage: flow init <project-name>")
            initProject(projectsDir.resolve(project), project)
        }
        "generate" -> {
            val project = positional.firstOrNull() ?: fail("Usage: flow generate <project-name> [--rows 5000000]")
            val rows = options["rows"]?.toLongOrNull() ?: 5_000_000L
            val outFile = options["output"]?.let { Paths.get(it) }
                ?: projectsDir.resolve(project).resolve("flow/sources/sales.csv")
            SyntheticDataGenerator.generate(outFile, rows)
        }
        "validate" -> {
            val project = positional.firstOrNull() ?: fail("Usage: flow validate <project-name>")
            val report = ProjectValidator.validate(project, projectsDir.resolve(project))
            if (!report.isValid) exitProcess(1)
        }
        "stats" -> {
            val project = positional.firstOrNull() ?: fail("Usage: flow stats <project-name>")
            val solr = SolrHttpClient(solrUrl)
            if (!solr.isAlive()) fail("Cannot reach Solr at $solrUrl. Start the engine first.")
            ProjectValidator.printStats(project, projectsDir.resolve(project), solr)
        }
        "optimize" -> {
            val project = positional.firstOrNull() ?: fail("Usage: flow optimize <project-name> [--segments 4]")
            val segments = options["segments"]?.toIntOrNull() ?: 4
            val solr = SolrHttpClient(solrUrl)
            if (!solr.isAlive()) fail("Cannot reach Solr at $solrUrl. Start the engine first.")
            val before = solr.getCoreInfo(project) ?: fail("Core '$project' is not loaded in Solr.")
            println("== Optimizing '$project' (${before.segmentCount} segments -> max $segments segments) ==")
            val t0 = System.nanoTime()
            solr.optimize(project, segments)
            val sec = (System.nanoTime() - t0) / 1_000_000_000.0
            val after = solr.getCoreInfo(project)!!
            println(String.format(java.util.Locale.US, "== Done in %.2fs: %d segments (%.1f MB) ==", sec, after.segmentCount, after.sizeInBytes / 1_048_576.0))
        }
        "run" -> {
            val project = positional.firstOrNull() ?: fail("Usage: flow run <project-name>")
            val solr = SolrHttpClient(solrUrl)
            if (!solr.isAlive()) {
                fail("Cannot reach Solr at $solrUrl. Start the engine first via engine/bin/start.cmd (or start.sh).")
            }
            CsvIngestor(solr).run(project, projectsDir.resolve(project))
        }
        "bench" -> {
            val project = positional.firstOrNull() ?: fail("Usage: flow bench <project-name> [--iterations 25]")
            val iterations = options["iterations"]?.toIntOrNull() ?: 25
            val solr = SolrHttpClient(solrUrl)
            if (!solr.isAlive()) {
                fail("Cannot reach Solr at $solrUrl. Start the engine first via engine/bin/start.cmd (or start.sh).")
            }
            BenchmarkRunner(solr).run(project, projectsDir.resolve(project), iterations)
        }
        else -> {
            System.err.println("Unknown command: $command")
            printUsage()
            exitProcess(1)
        }
    }
}

private fun initProject(projectDir: Path, name: String) {
    // Use data/slot_a/ so zero-downtime mode: swap alternates cleanly between slot_a and slot_b
    val slotADir = projectDir.resolve("data/slot_a")
    val flowDir = projectDir.resolve("flow")
    val dashDir = projectDir.resolve("dashboards")
    Files.createDirectories(slotADir)
    Files.createDirectories(flowDir.resolve("sources"))
    Files.createDirectories(dashDir)

    val coreProps = slotADir.resolve("core.properties")
    if (!Files.exists(coreProps)) {
        Files.writeString(coreProps, "name=$name\nconfigSet=endeca_default\ndataDir=index\n", StandardCharsets.UTF_8)
    }

    val flowYaml = flowDir.resolve("flow.yaml")
    if (!Files.exists(flowYaml)) {
        Files.writeString(
            flowYaml,
            """
            mode: swap                          # "swap" (zero-downtime), "replace", or "upsert"
            batch_size: 5000
            threads: 6
            skip_bad_rows: false
            csv:
              file: "sources/*.csv"
              delimiter: ","
              has_header: true
            mapping:
              id: "${'$'}{id}"
              txt_title: "${'$'}{title}"
              dim_category: "${'$'}{category}"
              num_value: "double(value)"
            """.trimIndent() + "\n",
            StandardCharsets.UTF_8
        )
    }

    val dashYaml = dashDir.resolve("overview.yaml")
    if (!Files.exists(dashYaml)) {
        Files.writeString(
            dashYaml,
            """
            id: overview
            title: "$name Explorer"
            default_search:
              fields: ["txt_title^3", "_text_"]
              placeholder: "Search records..."
            kpis:
              - { id: total_records, label: "Records", expr: "count()", format: integer }
              - { id: total_value,   label: "Total Value", expr: "sum(num_value)", format: number }
              - { id: avg_value,     label: "Average", expr: "avg(num_value)", format: number }
            facets:
              - { field: dim_category, label: "Category", type: terms, multi_select: OR, limit: 15, metric: "sum(num_value)", sort_by: metric_desc }
            charts: []
            records_table:
              page_size: 25
              columns:
                - { field: txt_title, label: "Title" }
                - { field: dim_category, label: "Category" }
                - { field: num_value, label: "Value", format: number }
            """.trimIndent() + "\n",
            StandardCharsets.UTF_8
        )
    }
    println("Initialized portable project '$name' (swap-ready slot_a layout) at: $projectDir")
}

private fun printUsage() {
    println(
        """
        Analytics Flow CLI (Pure JVM + Apache Solr)
        Commands:
          init <project>                      Create a new swap-ready project (data/, flow/, dashboards/)
          validate <project>                  Validate flow.yaml, CSV headers, transform script, and dashboards
          stats <project>                     Show live Solr core stats (docs, size, segments, dashboards)
          optimize <project> [--segments N]   Merge Lucene segments for faster analytics (default: 4)
          generate <project> [--rows N]       Generate synthetic retail CSV (default 5,000,000 rows)
          run <project>                       Stream-ingest CSV(s) via flow/flow.yaml into Solr
          bench <project> [--iterations N]    Run Endeca faceted analytics benchmark suite

        Global options:
          --projects-dir <path>               Path to projects/ folder (default: ../projects)
          --solr <url>                        Solr base URL (default: http://localhost:8080/solr)
        """.trimIndent()
    )
}

private fun fail(msg: String): Nothing {
    System.err.println("ERROR: $msg")
    exitProcess(1)
}
