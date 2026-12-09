package com.facetdash.flow

import de.siegmar.fastcsv.reader.CsvReader
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.Path
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.Year
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/**
 * Ingestion-time mixed-grain hierarchy enricher.
 *
 * Reconciles facts ingested at different grains (e.g. actuals at `dt_day` / `dim_team` / `dim_gl_code`
 * vs. budgets at `dt_month` / `dim_department` / `dim_account`) by automatically rolling up any
 * document's finest populated level into every coarser conformed level plus an optional slash-encoded
 * `hier_*` drill-down path (`0/A`, `1/A/B`, ...).
 */
class HierarchyEnricher private constructor(
    private val rules: List<CompiledHierarchy>
) {
    val isEmpty: Boolean get() = rules.isEmpty()

    private sealed interface CompiledHierarchy {
        val name: String
        fun enrich(doc: MutableMap<String, Any?>)
        fun unmappedCount(): Long = 0L
        fun unmappedSamples(): List<String> = emptyList()
    }

    private class CalendarHierarchy(
        override val name: String,
        private val levels: List<CalendarLevel>, // coarsest -> finest
        private val pathField: String?
    ) : CompiledHierarchy {
        data class CalendarLevel(val field: String, val grain: String, val isDateField: Boolean)

        override fun enrich(doc: MutableMap<String, Any?>) {
            // Locate finest populated level on this document
            var finestIdx = -1
            var finestDate: LocalDate? = null
            for (i in levels.indices.reversed()) {
                val raw = doc[levels[i].field]?.toString()?.trim()
                if (!raw.isNullOrEmpty()) {
                    val parsed = parseCalendarValue(raw, levels[i].grain) ?: continue
                    finestIdx = i
                    finestDate = parsed
                    break
                }
            }
            if (finestIdx < 0 || finestDate == null) return

            val pathParts = if (pathField != null) ArrayList<String>(finestIdx + 1) else null

            for (i in 0..finestIdx) {
                val lvl = levels[i]
                val computed = formatCalendarLevel(finestDate, lvl.grain, lvl.isDateField)
                if (doc[lvl.field] == null || doc[lvl.field].toString().isBlank()) {
                    doc[lvl.field] = computed
                }
                if (pathParts != null) {
                    pathParts.add(formatCalendarPathToken(finestDate, lvl.grain))
                }
            }

            if (pathField != null && pathParts != null && pathParts.isNotEmpty() && doc[pathField] == null) {
                doc[pathField] = encodeHierarchyPath(pathParts)
            }
        }
    }

    private class LookupHierarchy(
        override val name: String,
        private val levels: List<String>, // Solr field names coarsest -> finest
        private val levelIndexMaps: List<Map<String, List<String>>>, // per level i: value -> full ancestor chain [0..i]
        private val pathField: String?,
        private val onUnmapped: String
    ) : CompiledHierarchy {
        private var unmapped = 0L
        private val samples = LinkedHashSet<String>()

        override fun unmappedCount(): Long = unmapped
        override fun unmappedSamples(): List<String> = samples.toList()

        override fun enrich(doc: MutableMap<String, Any?>) {
            var finestIdx = -1
            var finestVal: String? = null
            for (i in levels.indices.reversed()) {
                val raw = doc[levels[i]]?.toString()?.trim()
                if (!raw.isNullOrEmpty()) {
                    finestIdx = i
                    finestVal = raw
                    break
                }
            }
            if (finestIdx < 0 || finestVal == null) return

            val chain = levelIndexMaps[finestIdx][finestVal]
            if (chain == null) {
                unmapped++
                if (samples.size < 5) samples.add("${levels[finestIdx]}=$finestVal")
                if (onUnmapped == "error") {
                    error("Hierarchy '$name': unmapped value '${levels[finestIdx]}=$finestVal'")
                }
                // Still construct path from any explicitly populated fields on the doc
                if (pathField != null && doc[pathField] == null) {
                    val explicitParts = (0..finestIdx).mapNotNull { idx ->
                        doc[levels[idx]]?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                    }
                    if (explicitParts.isNotEmpty()) doc[pathField] = encodeHierarchyPath(explicitParts)
                }
                return
            }

            for (i in 0..finestIdx) {
                val f = levels[i]
                if (doc[f] == null || doc[f].toString().isBlank()) {
                    doc[f] = chain[i]
                }
            }
            if (pathField != null && doc[pathField] == null) {
                val resolvedParts = (0..finestIdx).map { i ->
                    doc[levels[i]]?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: chain[i]
                }
                doc[pathField] = encodeHierarchyPath(resolvedParts)
            }
        }
    }

    fun enrich(doc: MutableMap<String, Any?>) {
        for (rule in rules) {
            rule.enrich(doc)
        }
    }

    fun reportWarnings() {
        for (rule in rules) {
            val count = rule.unmappedCount()
            if (count > 0) {
                val sampleStr = rule.unmappedSamples().joinToString(", ")
                System.err.println("   [WARN] Hierarchy '${rule.name}': $count row(s) had unmapped keys (e.g. $sampleStr)")
            }
        }
    }

    companion object {
        private val validCalendarGrains = setOf("year", "quarter", "month", "week", "day")

        fun build(flowDir: Path, hierarchies: Map<String, HierarchyConfig>): HierarchyEnricher {
            if (hierarchies.isEmpty()) return HierarchyEnricher(emptyList())
            val compiled = hierarchies.map { (name, cfg) ->
                when (cfg.type.lowercase()) {
                    "calendar" -> compileCalendar(name, cfg)
                    "lookup" -> compileLookup(flowDir, name, cfg)
                    else -> error("Hierarchy '$name': unknown type '${cfg.type}'. Expected 'calendar' or 'lookup'.")
                }
            }
            return HierarchyEnricher(compiled)
        }

        private fun compileCalendar(name: String, cfg: HierarchyConfig): CalendarHierarchy {
            require(cfg.levels.isNotEmpty()) { "Calendar hierarchy '$name' must define at least one level." }
            val levels = cfg.levels.map { lvl ->
                val grain = (lvl.grain ?: error("Calendar hierarchy '$name' level '${lvl.field}' requires 'grain'.")).lowercase()
                require(grain in validCalendarGrains) {
                    "Calendar hierarchy '$name' level '${lvl.field}' has invalid grain '$grain'. Expected one of: $validCalendarGrains"
                }
                CalendarHierarchy.CalendarLevel(
                    field = lvl.field,
                    grain = grain,
                    isDateField = lvl.field.startsWith("dt_")
                )
            }
            return CalendarHierarchy(name, levels, cfg.pathField?.trim()?.takeIf { it.isNotEmpty() })
        }

        private fun compileLookup(flowDir: Path, name: String, cfg: HierarchyConfig): LookupHierarchy {
            require(cfg.levels.size >= 2) { "Lookup hierarchy '$name' must define at least 2 levels (parent -> child)." }
            val onUnmapped = cfg.onUnmapped.lowercase()
            require(onUnmapped in setOf("warn", "error", "ignore")) {
                "Lookup hierarchy '$name' invalid on_unmapped '$onUnmapped'. Expected warn, error, or ignore."
            }

            val rows: List<Map<String, String>> = if (cfg.rows.isNotEmpty()) {
                cfg.rows
            } else {
                val fileRel = cfg.file?.trim()?.takeIf { it.isNotEmpty() }
                    ?: error("Lookup hierarchy '$name' must define either 'file:' or inline 'rows:'.")
                val path = flowDir.resolve(fileRel).normalize()
                require(Files.isRegularFile(path)) { "Lookup hierarchy '$name' file not found: $path" }
                readCsvRows(path, cfg.delimiter.firstOrNull() ?: ',', Charset.forName(cfg.charset))
            }

            require(rows.isNotEmpty()) { "Lookup hierarchy '$name' contains no rows." }
            val colNames = cfg.levels.map { it.column?.trim()?.takeIf { c -> c.isNotEmpty() } ?: it.field }
            val sampleCols = rows.first().keys
            for (col in colNames) {
                require(col in sampleCols) {
                    "Lookup hierarchy '$name' missing column '$col'. Available columns: ${sampleCols.joinToString(", ")}"
                }
            }

            // Build per-level unambiguous lookup maps: level i value -> [val0, ..., vali]
            val maps = List(cfg.levels.size) { HashMap<String, List<String>>() }
            for ((rowIdx, row) in rows.withIndex()) {
                val chain = ArrayList<String>(cfg.levels.size)
                for (i in cfg.levels.indices) {
                    val v = row[colNames[i]]?.trim().orEmpty()
                    if (v.isEmpty()) break
                    chain.add(v)
                    val prefix = chain.toList()
                    val existing = maps[i][v]
                    if (existing != null && existing != prefix) {
                        error(
                            "Lookup hierarchy '$name' has ambiguous rollup for '${colNames[i]}=$v' " +
                                "(row ${rowIdx + 1}): maps to both '${existing.joinToString(" > ")}' and '${prefix.joinToString(" > ")}'."
                        )
                    }
                    maps[i][v] = prefix
                }
            }

            return LookupHierarchy(
                name = name,
                levels = cfg.levels.map { it.field },
                levelIndexMaps = maps,
                pathField = cfg.pathField?.trim()?.takeIf { it.isNotEmpty() },
                onUnmapped = onUnmapped
            )
        }

        private fun readCsvRows(path: Path, delimiter: Char, charset: Charset): List<Map<String, String>> {
            val result = ArrayList<Map<String, String>>()
            CsvReader.builder().fieldSeparator(delimiter).ofNamedCsvRecord(path, charset).use { reader ->
                for (rec in reader) {
                    val map = LinkedHashMap<String, String>()
                    for (h in rec.header) {
                        map[h.trim()] = rec.getField(h).trim()
                    }
                    result.add(map)
                }
            }
            return result
        }

        internal fun parseCalendarValue(raw: String, grain: String): LocalDate? {
            val s = raw.trim()
            if (s.isEmpty()) return null
            // ISO instant / Solr pdate: 2026-04-17T00:00:00Z
            if (s.length >= 10 && s[4] == '-' && s[7] == '-') {
                return runCatching { LocalDate.parse(s.substring(0, 10)) }.getOrNull()
                    ?: runCatching { Instant.parse(s).atZone(ZoneOffset.UTC).toLocalDate() }.getOrNull()
            }
            // Year-Month: 2026-04
            if (s.length == 7 && s[4] == '-') {
                return runCatching { YearMonth.parse(s).atDay(1) }.getOrNull()
            }
            // Quarter: 2026-Q2
            val qm = Regex("""^(\d{4})-Q([1-4])$""", RegexOption.IGNORE_CASE).matchEntire(s)
            if (qm != null) {
                val yr = qm.groupValues[1].toInt()
                val q = qm.groupValues[2].toInt()
                return LocalDate.of(yr, (q - 1) * 3 + 1, 1)
            }
            // Year: 2026
            if (s.length == 4 && s.all { it.isDigit() }) {
                return runCatching { Year.of(s.toInt()).atDay(1) }.getOrNull()
            }
            return if (grain == "day") runCatching { LocalDate.parse(s) }.getOrNull() else null
        }

        internal fun truncateDate(date: LocalDate, grain: String): LocalDate = when (grain.lowercase()) {
            "year" -> LocalDate.of(date.year, 1, 1)
            "quarter" -> LocalDate.of(date.year, ((date.monthValue - 1) / 3) * 3 + 1, 1)
            "month" -> date.withDayOfMonth(1)
            "week" -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            "day" -> date
            else -> error("Unsupported calendar grain '$grain'")
        }

        internal fun formatCalendarLevel(date: LocalDate, grain: String, isDateField: Boolean): String {
            if (isDateField) {
                return truncateDate(date, grain).atStartOfDay(ZoneOffset.UTC).format(DateTimeFormatter.ISO_INSTANT)
            }
            return formatCalendarPathToken(date, grain)
        }

        internal fun formatCalendarPathToken(date: LocalDate, grain: String): String = when (grain.lowercase()) {
            "year" -> String.format(Locale.US, "%04d", date.year)
            "quarter" -> String.format(Locale.US, "%04d-Q%d", date.year, ((date.monthValue - 1) / 3) + 1)
            "month" -> String.format(Locale.US, "%04d-%02d", date.year, date.monthValue)
            "week" -> truncateDate(date, "week").toString()
            "day" -> date.toString()
            else -> error("Unsupported calendar grain '$grain'")
        }

        internal fun encodeHierarchyPath(parts: List<String>): List<String> {
            val out = ArrayList<String>(parts.size)
            val sb = StringBuilder()
            for (i in parts.indices) {
                if (i > 0) sb.append('/')
                sb.append(parts[i])
                out.add("$i/$sb")
            }
            return out
        }
    }
}
