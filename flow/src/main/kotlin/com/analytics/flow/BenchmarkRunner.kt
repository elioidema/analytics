package com.analytics.flow

import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.ceil

class BenchmarkRunner(private val solr: SolrHttpClient) {

    data class BenchCase(val name: String, val jsonQuery: String)

    fun run(projectName: String, projectDir: Path, iterations: Int = 25) {
        println("== Running Endeca Faceted Analytics Benchmark on '$projectName' ($iterations warm iterations/query) ==")

        val indexDir = projectDir.resolve("data/index")
        if (Files.exists(indexDir)) {
            val sizeBytes = Files.walk(indexDir).use { s ->
                s.filter { Files.isRegularFile(it) }.mapToLong { Files.size(it) }.sum()
            }
            println(String.format("   Index size on disk (data/index): %.1f MB (%.2f GB)", sizeBytes / 1_048_576.0, sizeBytes / 1_073_741_824.0))
        }

        val cases = listOf(
            BenchCase(
                "Q1: Global KPIs + 5 Facets (sum/avg/hll) on full dataset",
                """
                {
                  "query": "*:*",
                  "limit": 25,
                  "facet": {
                    "total_revenue": "sum(num_revenue)",
                    "avg_price": "avg(num_price)",
                    "total_profit": "sum(num_profit)",
                    "unique_buyers": "hll(dim_customer_id)",
                    "hier_category": {
                      "type": "terms", "field": "hier_category", "prefix": "0/", "limit": 20, "mincount": 1,
                      "sort": "rev desc",
                      "facet": { "rev": "sum(num_revenue)", "avgP": "avg(num_price)" }
                    },
                    "dim_brand": {
                      "type": "terms", "field": "dim_brand", "limit": 15, "mincount": 1,
                      "sort": "rev desc",
                      "facet": { "rev": "sum(num_revenue)", "avgP": "avg(num_price)" }
                    },
                    "dim_region": {
                      "type": "terms", "field": "dim_region", "limit": 10, "mincount": 1,
                      "sort": "rev desc",
                      "facet": { "rev": "sum(num_revenue)" }
                    },
                    "dim_channel": {
                      "type": "terms", "field": "dim_channel", "limit": 10, "mincount": 1,
                      "facet": { "rev": "sum(num_revenue)" }
                    },
                    "price_band": {
                      "type": "range", "field": "num_price", "start": 0, "end": 2500, "gap": 500,
                      "facet": { "rev": "sum(num_revenue)" }
                    }
                  }
                }
                """.trimIndent()
            ),
            BenchCase(
                "Q2: Full-text ('noise cancelling') + Multi-Select OR (excludeTags) + Metric-Sorted Facets",
                """
                {
                  "query": "noise cancelling",
                  "params": {
                    "defType": "edismax",
                    "qf": "txt_title^3 _text_",
                    "fq": [
                      "{!tag=dim_brand}dim_brand:(\"Sony\" OR \"Bose\")",
                      "{!tag=dim_region}dim_region:(\"North America\" OR \"Western Europe\")"
                    ]
                  },
                  "limit": 25,
                  "facet": {
                    "total_revenue": "sum(num_revenue)",
                    "avg_price": "avg(num_price)",
                    "unique_buyers": "hll(dim_customer_id)",
                    "dim_brand": {
                      "type": "terms", "field": "dim_brand", "limit": 15, "mincount": 1,
                      "domain": { "excludeTags": "dim_brand" },
                      "sort": "rev desc",
                      "facet": { "rev": "sum(num_revenue)" }
                    },
                    "dim_region": {
                      "type": "terms", "field": "dim_region", "limit": 10, "mincount": 1,
                      "domain": { "excludeTags": "dim_region" },
                      "sort": "rev desc",
                      "facet": { "rev": "sum(num_revenue)" }
                    },
                    "hier_category": {
                      "type": "terms", "field": "hier_category", "prefix": "0/", "limit": 20, "mincount": 1,
                      "facet": { "rev": "sum(num_revenue)" }
                    }
                  }
                }
                """.trimIndent()
            ),
            BenchCase(
                "Q3: Hierarchy Drill (1/Electronics/Audio) + Date Histogram (+1MONTH) + Facets",
                """
                {
                  "query": "*:*",
                  "params": {
                    "fq": [
                      "{!tag=hier_category}hier_category:\"1/Electronics/Audio\"",
                      "{!tag=num_price}num_price:[100 TO 800]"
                    ]
                  },
                  "limit": 25,
                  "facet": {
                    "total_revenue": "sum(num_revenue)",
                    "avg_price": "avg(num_price)",
                    "hier_category": {
                      "type": "terms", "field": "hier_category", "prefix": "2/Electronics/Audio/", "limit": 20, "mincount": 1,
                      "facet": { "rev": "sum(num_revenue)" }
                    },
                    "monthly_rev": {
                      "type": "range", "field": "dt_order_date",
                      "start": "2025-01-01T00:00:00Z", "end": "2027-01-01T00:00:00Z", "gap": "+1MONTH",
                      "facet": { "rev": "sum(num_revenue)", "avgP": "avg(num_price)" }
                    },
                    "dim_brand": {
                      "type": "terms", "field": "dim_brand", "limit": 15, "mincount": 1,
                      "sort": "rev desc",
                      "facet": { "rev": "sum(num_revenue)" }
                    }
                  }
                }
                """.trimIndent()
            ),
            BenchCase(
                "Q4: Heavy (Search + P95 Percentile + Product Rollup Collapse + Facets)",
                """
                {
                  "query": "wireless",
                  "params": {
                    "defType": "edismax",
                    "qf": "txt_title^3 _text_",
                    "fq": [
                      "{!collapse field=rollup_id sort='num_revenue desc'}"
                    ]
                  },
                  "limit": 25,
                  "facet": {
                    "total_revenue": "sum(num_revenue)",
                    "p95_price": "percentile(num_price, 95)",
                    "unique_buyers": "hll(dim_customer_id)",
                    "dim_brand": {
                      "type": "terms", "field": "dim_brand", "limit": 15, "mincount": 1,
                      "sort": "rev desc",
                      "facet": { "rev": "sum(num_revenue)" }
                    }
                  }
                }
                """.trimIndent()
            )
        )

        println()
        println(String.format("%-75s | %8s | %8s | %8s | %8s | %10s", "Query", "Cold ms", "p50 ms", "p95 ms", "QTime50", "Hits"))
        println("-".repeat(132))

        for (c in cases) {
            val (coldNode, coldMs) = solr.query(projectName, c.jsonQuery)
            val hits = coldNode.path("response").path("numFound").asLong()
            val times = DoubleArray(iterations)
            val qTimes = LongArray(iterations)
            for (i in 0 until iterations) {
                val (node, ms) = solr.query(projectName, c.jsonQuery)
                times[i] = ms
                qTimes[i] = node.path("responseHeader").path("QTime").asLong()
            }
            times.sort()
            qTimes.sort()
            val p50 = percentile(times, 50.0)
            val p95 = percentile(times, 95.0)
            val q50 = qTimes[qTimes.size / 2]
            println(String.format("%-75s | %8.1f | %8.1f | %8.1f | %6dms | %,10d", c.name, coldMs, p50, p95, q50, hits))
        }
        println()
    }

    private fun percentile(sorted: DoubleArray, p: Double): Double {
        if (sorted.isEmpty()) return 0.0
        val idx = (ceil(p / 100.0 * sorted.size).toInt() - 1).coerceIn(0, sorted.lastIndex)
        return sorted[idx]
    }
}
