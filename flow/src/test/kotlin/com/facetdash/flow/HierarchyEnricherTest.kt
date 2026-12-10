package com.facetdash.flow

import com.facetdash.flow.demo.SyntheticDataGenerator
import com.facetdash.flow.demo.SyntheticIndustry
import com.facetdash.flow.demo.SyntheticLanguage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

class HierarchyEnricherTest {

    @Test
    fun `calendar and lookup hierarchies roll up leaf actuals and coarse budgets to conformed levels`(@TempDir tmp: Path) {
        val sources = tmp.resolve("sources")
        Files.createDirectories(sources)
        Files.writeString(
            sources.resolve("org_hierarchy.csv"),
            "division,department,team\nTechnology,Engineering,Platform\nTechnology,Engineering,Frontend\nCommercial,Sales,Enterprise Sales\n",
            StandardCharsets.UTF_8
        )

        val enricher = HierarchyEnricher.build(
            tmp,
            mapOf(
                "period" to HierarchyConfig(
                    type = "calendar",
                    levels = listOf(
                        HierarchyLevelConfig("dim_year", grain = "year"),
                        HierarchyLevelConfig("dim_quarter", grain = "quarter"),
                        HierarchyLevelConfig("dt_month", grain = "month"),
                        HierarchyLevelConfig("dt_day", grain = "day")
                    ),
                    pathField = "hier_period"
                ),
                "org" to HierarchyConfig(
                    type = "lookup",
                    file = "sources/org_hierarchy.csv",
                    levels = listOf(
                        HierarchyLevelConfig("dim_division", column = "division"),
                        HierarchyLevelConfig("dim_department", column = "department"),
                        HierarchyLevelConfig("dim_team", column = "team")
                    ),
                    pathField = "hier_org"
                )
            )
        )

        // Leaf actual doc (day + team)
        val actualDoc = linkedMapOf<String, Any?>(
            "id" to "TX-1",
            "dt_day" to "2026-04-17T00:00:00Z",
            "dim_team" to "Platform",
            "num_actual" to 1200.0
        )
        enricher.enrich(actualDoc)

        assertEquals("2026-04-01T00:00:00Z", actualDoc["dt_month"])
        assertEquals("2026-Q2", actualDoc["dim_quarter"])
        assertEquals("2026", actualDoc["dim_year"])
        assertEquals(
            listOf("0/2026", "1/2026/2026-Q2", "2/2026/2026-Q2/2026-04", "3/2026/2026-Q2/2026-04/2026-04-17"),
            actualDoc["hier_period"]
        )
        assertEquals("Engineering", actualDoc["dim_department"])
        assertEquals("Technology", actualDoc["dim_division"])
        assertEquals(
            listOf("0/Technology", "1/Technology/Engineering", "2/Technology/Engineering/Platform"),
            actualDoc["hier_org"]
        )

        // Coarser budget doc (month + department only)
        val budgetDoc = linkedMapOf<String, Any?>(
            "id" to "BUD-1",
            "dt_month" to "2026-04-01T00:00:00Z",
            "dim_department" to "Engineering",
            "num_budget" to 50000.0
        )
        enricher.enrich(budgetDoc)

        assertNull(budgetDoc["dt_day"])
        assertNull(budgetDoc["dim_team"])
        assertEquals("2026-Q2", budgetDoc["dim_quarter"])
        assertEquals("2026", budgetDoc["dim_year"])
        assertEquals(
            listOf("0/2026", "1/2026/2026-Q2", "2/2026/2026-Q2/2026-04"),
            budgetDoc["hier_period"]
        )
        assertEquals("Technology", budgetDoc["dim_division"])
        assertEquals(
            listOf("0/Technology", "1/Technology/Engineering"),
            budgetDoc["hier_org"]
        )
    }

    @Test
    fun `ambiguous lookup hierarchy fails fast and on_unmapped error rejects unknown leaf`(@TempDir tmp: Path) {
        val sources = tmp.resolve("sources")
        Files.createDirectories(sources)
        Files.writeString(
            sources.resolve("bad_org.csv"),
            "division,department,team\nTech,Engineering,Platform\nOps,Operations,Platform\n",
            StandardCharsets.UTF_8
        )

        val err = assertThrows(IllegalStateException::class.java) {
            HierarchyEnricher.build(
                tmp,
                mapOf(
                    "org" to HierarchyConfig(
                        type = "lookup",
                        file = "sources/bad_org.csv",
                        levels = listOf(
                            HierarchyLevelConfig("dim_division", column = "division"),
                            HierarchyLevelConfig("dim_department", column = "department"),
                            HierarchyLevelConfig("dim_team", column = "team")
                        )
                    )
                )
            )
        }
        assertTrue(err.message!!.contains("ambiguous rollup"))

        val strict = HierarchyEnricher.build(
            tmp,
            mapOf(
                "org" to HierarchyConfig(
                    type = "lookup",
                    rows = listOf(mapOf("department" to "Engineering", "team" to "Platform")),
                    levels = listOf(
                        HierarchyLevelConfig("dim_department", column = "department"),
                        HierarchyLevelConfig("dim_team", column = "team")
                    ),
                    onUnmapped = "error"
                )
            )
        )
        assertThrows(IllegalStateException::class.java) {
            strict.enrich(linkedMapOf("dim_team" to "UnknownTeam"))
        }
    }

    @Test
    fun `isoDate month-year patterns and truncDate evaluate cleanly`() {
        val headers = mapOf("posting_date" to 0, "month" to 1, "yr" to 2)
        val row = arrayOf("2026-05-19", "2026-05", "2026")

        assertEquals("2026-05-01T00:00:00Z", ExpressionCompiler.compile("isoDate(month, 'yyyy-MM')", headers)(row))
        assertEquals("2026-01-01T00:00:00Z", ExpressionCompiler.compile("isoDate(yr, 'yyyy')", headers)(row))
        assertEquals("2026-05-01T00:00:00Z", ExpressionCompiler.compile("truncDate(posting_date, 'month')", headers)(row))
        assertEquals("2026-04-01T00:00:00Z", ExpressionCompiler.compile("truncDate(posting_date, 'quarter')", headers)(row))
        assertEquals("2026-01-01T00:00:00Z", ExpressionCompiler.compile("truncDate(posting_date, 'year')", headers)(row))
    }

    @Test
    fun `finance synthetic generator scaffolds valid multi-fact EN and NL projects`(@TempDir tmp: Path) {
        for (lang in listOf(SyntheticLanguage.EN, SyntheticLanguage.NL)) {
            val projName = "fin_${lang.cliName}"
            val projDir = tmp.resolve(projName)
            SyntheticDataGenerator.scaffoldProjectIfMissing(
                projectDir = projDir,
                projectName = projName,
                industry = SyntheticIndustry.FINANCE,
                language = lang
            )
            val actualsCsv = projDir.resolve("flow/sources/actuals.csv")
            SyntheticDataGenerator.generate(actualsCsv, 600L, SyntheticIndustry.FINANCE, lang)

            val budgetCsv = projDir.resolve("flow/sources/budget.csv")
            assertTrue(Files.isRegularFile(projDir.resolve("flow/hierarchies.yaml")))
            assertTrue(Files.isRegularFile(projDir.resolve("flow/actuals.yaml")))
            assertTrue(Files.isRegularFile(projDir.resolve("flow/budget.yaml")))
            assertTrue(Files.isRegularFile(projDir.resolve("flow/sources/org_hierarchy.csv")))
            assertTrue(Files.isRegularFile(projDir.resolve("flow/sources/account_hierarchy.csv")))
            assertTrue(Files.isRegularFile(budgetCsv))
            assertTrue(Files.isRegularFile(projDir.resolve("dashboards/actuals_vs_budget.yaml")))

            val actualLines = Files.readAllLines(actualsCsv, StandardCharsets.UTF_8)
            assertEquals(601, actualLines.size)
            // Actuals CSV stays strictly at leaf grain (posting_date, team, gl_code — no month/department/account!)
            assertFalse(actualLines.first().contains(",month,"))
            assertFalse(actualLines.first().contains(",department,"))

            val budgetLines = Files.readAllLines(budgetCsv, StandardCharsets.UTF_8)
            assertTrue(budgetLines.size in 50..500, "Expected coarse monthly budget rows, got ${budgetLines.size - 1}")

            val report = ProjectValidator.validate(projName, projDir)
            assertTrue(report.isValid, "Validation errors for $projName: ${report.errors}")
        }
    }
}
