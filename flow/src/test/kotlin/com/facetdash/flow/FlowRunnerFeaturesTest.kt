package com.facetdash.flow

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FlowRunnerFeaturesTest {

    @Test
    fun `resolves multi-file CSV globs in deterministic order`(@TempDir tmp: Path) {
        val sources = tmp.resolve("sources")
        Files.createDirectories(sources)
        Files.writeString(sources.resolve("2026_02.csv"), "id\n2\n")
        Files.writeString(sources.resolve("2026_01.csv"), "id\n1\n")
        Files.writeString(sources.resolve("notes.txt"), "ignore\n")

        val matched = CsvFileResolver.resolve(tmp, "sources/*.csv")
        assertEquals(listOf("2026_01.csv", "2026_02.csv"), matched.map { it.fileName.toString() })
    }

    @Test
    fun `compiles and executes in-memory RowTransform script`(@TempDir tmp: Path) {
        val script = tmp.resolve("CustomTransform.java")
        Files.writeString(
            script,
            """
            import com.facetdash.flow.RowTransform;
            import java.util.Map;

            public class CustomTransform implements RowTransform {
                @Override
                public boolean transform(Map<String, Object> doc) {
                    double rev = ((Number) doc.get("num_revenue")).doubleValue();
                    if (rev <= 0) return false;
                    doc.put("dim_tier", rev >= 500 ? "Enterprise" : "Standard");
                    return true;
                }
            }
            """.trimIndent()
        )

        val transform = TransformCompiler.compile(script)
        val doc1 = mutableMapOf<String, Any?>("id" to "1", "num_revenue" to 750.0)
        val doc2 = mutableMapOf<String, Any?>("id" to "2", "num_revenue" to 0.0)

        assertTrue(transform.transform(doc1))
        assertEquals("Enterprise", doc1["dim_tier"])
        assertFalse(transform.transform(doc2))
    }

    @Test
    fun `validates project structure, flow expressions, and dashboard specs`(@TempDir tmp: Path) {
        val proj = tmp.resolve("sample_proj")
        Files.createDirectories(proj.resolve("data/slot_a"))
        Files.createDirectories(proj.resolve("flow/sources"))
        Files.createDirectories(proj.resolve("dashboards"))

        Files.writeString(proj.resolve("flow/sources/a.csv"), "id,brand,price\n1,Sony,100\n")
        Files.writeString(
            proj.resolve("flow/flow.yaml"),
            """
            mode: swap
            csv:
              file: "sources/*.csv"
            mapping:
              id: "${'$'}{id}"
              dim_brand: "${'$'}{brand}"
              num_price: "double(price)"
            """.trimIndent()
        )
        Files.writeString(
            proj.resolve("dashboards/main.yaml"),
            """
            id: main
            title: Main Dashboard
            facets:
              - { field: dim_brand, label: Brand }
            """.trimIndent()
        )

        val okReport = ProjectValidator.validate("sample_proj", proj)
        assertTrue(okReport.isValid, "Expected valid report, got errors: ${okReport.errors}")
        assertEquals(1, okReport.csvFilesMatched)
        assertEquals(1, okReport.dashboardsChecked)

        // Introduce a bad column mapping and verify validator catches it
        Files.writeString(
            proj.resolve("flow/flow.yaml"),
            """
            mode: swap
            csv:
              file: "sources/*.csv"
            mapping:
              id: "${'$'}{id}"
              dim_missing: "${'$'}{nonexistent_col}"
            """.trimIndent()
        )
        val badReport = ProjectValidator.validate("sample_proj", proj)
        assertFalse(badReport.isValid)
        assertTrue(badReport.errors.any { it.contains("nonexistent_col") })
    }
}
