package com.analytics.flow

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Pre-compiles declarative flow.yaml mapping expressions into fast lambdas
 * operating directly on column indices (zero regex overhead per row for 5M+ rows).
 */
object ExpressionCompiler {

    private val colRefRegex = Regex("""^\$\{([^}]+)}$""")
    private val funcRegex = Regex("""^([a-zA-Z_][a-zA-Z0-9_]*)\((.*)\)$""")
    private val arithmeticRegex = Regex("""^(.+?)\s*([+\-*/])\s*(.+)$""")
    private val templateVarRegex = Regex("""\$\{([^}]+)}""")

    fun compile(expr: String, headerIndex: Map<String, Int>): (Array<String>) -> Any? {
        val trimmed = expr.trim()

        // 1. Direct column reference: ${col}
        colRefRegex.matchEntire(trimmed)?.let { m ->
            val idx = requireCol(m.groupValues[1].trim(), headerIndex)
            return { row -> row.getOrNull(idx)?.takeIf { it.isNotEmpty() } }
        }

        // 2. Function call (must check before arithmetic so nested args aren't split)
        funcRegex.matchEntire(trimmed)?.let { m ->
            val fnName = m.groupValues[1].trim()
            val argsStr = m.groupValues[2].trim()
            if (isBalancedSingleCall(trimmed)) {
                return compileFunction(fnName, splitArgs(argsStr), headerIndex)
            }
        }

        // 3. Binary arithmetic: expr1 op expr2 (e.g. double(unit_price) * long(quantity))
        arithmeticRegex.matchEntire(trimmed)?.let { m ->
            val left = compileNumeric(m.groupValues[1].trim(), headerIndex)
            val op = m.groupValues[2]
            val right = compileNumeric(m.groupValues[3].trim(), headerIndex)
            return when (op) {
                "+" -> { row -> left(row) + right(row) }
                "-" -> { row -> left(row) - right(row) }
                "*" -> { row -> left(row) * right(row) }
                "/" -> { row ->
                    val r = right(row)
                    if (r == 0.0) 0.0 else left(row) / r
                }
                else -> error("Unsupported operator: $op")
            }
        }

        // 4. String template containing ${...}
        if (trimmed.contains("\${")) {
            val parts = mutableListOf<(Array<String>) -> String>()
            var lastEnd = 0
            for (m in templateVarRegex.findAll(trimmed)) {
                if (m.range.first > lastEnd) {
                    val literal = trimmed.substring(lastEnd, m.range.first)
                    parts.add { literal }
                }
                val idx = requireCol(m.groupValues[1].trim(), headerIndex)
                parts.add { row -> row.getOrNull(idx) ?: "" }
                lastEnd = m.range.last + 1
            }
            if (lastEnd < trimmed.length) {
                val tail = trimmed.substring(lastEnd)
                parts.add { tail }
            }
            return { row ->
                val sb = StringBuilder()
                for (p in parts) sb.append(p(row))
                sb.toString().trim().takeIf { it.isNotEmpty() }
            }
        }

        // 5. Constant literal
        val unquoted = trimmed.removeSurrounding("'").removeSurrounding("\"")
        return { unquoted }
    }

    private fun compileFunction(
        fnName: String,
        args: List<String>,
        headerIndex: Map<String, Int>
    ): (Array<String>) -> Any? {
        return when (fnName.lowercase()) {
            "double" -> {
                val idx = requireCol(unquote(args[0]), headerIndex)
                val fn: (Array<String>) -> Any? = { row -> row.getOrNull(idx)?.trim()?.toDoubleOrNull() ?: 0.0 }
                fn
            }
            "long", "int" -> {
                val idx = requireCol(unquote(args[0]), headerIndex)
                val fn: (Array<String>) -> Any? = { row -> row.getOrNull(idx)?.trim()?.toLongOrNull() ?: 0L }
                fn
            }
            "hierarchy" -> {
                val indices = args.map { requireCol(unquote(it), headerIndex) }.toIntArray()
                val fn: (Array<String>) -> Any? = { row -> buildHierarchyPaths(indices, row) }
                fn
            }
            "split" -> {
                val idx = requireCol(unquote(args[0]), headerIndex)
                val delim = if (args.size > 1) unquote(args[1]) else ";"
                val fn: (Array<String>) -> Any? = { row ->
                    val raw = row.getOrNull(idx)
                    if (raw.isNullOrBlank()) null
                    else raw.split(delim).map { it.trim() }.filter { it.isNotEmpty() }
                }
                fn
            }
            "isodate" -> {
                val idx = requireCol(unquote(args[0]), headerIndex)
                val pattern = if (args.size > 1) unquote(args[1]) else "yyyy-MM-dd"
                val hasTime = pattern.contains('H') || pattern.contains('h')
                val formatter = DateTimeFormatter.ofPattern(pattern)
                if (pattern == "yyyy-MM-dd") {
                    // Fast path for standard ISO date strings (avoids DateTimeFormatter overhead for 5M rows)
                    val fn: (Array<String>) -> Any? = { row ->
                        val raw = row.getOrNull(idx)?.trim()
                        if (raw != null && raw.length == 10 && raw[4] == '-' && raw[7] == '-') {
                            "${raw}T00:00:00Z"
                        } else if (!raw.isNullOrEmpty()) {
                            LocalDate.parse(raw, formatter).atStartOfDay(ZoneOffset.UTC).format(DateTimeFormatter.ISO_INSTANT)
                        } else null
                    }
                    fn
                } else if (hasTime) {
                    val fn: (Array<String>) -> Any? = { row ->
                        val raw = row.getOrNull(idx)?.trim()
                        if (raw.isNullOrEmpty()) null
                        else LocalDateTime.parse(raw, formatter).atOffset(ZoneOffset.UTC).format(DateTimeFormatter.ISO_INSTANT)
                    }
                    fn
                } else {
                    val fn: (Array<String>) -> Any? = { row ->
                        val raw = row.getOrNull(idx)?.trim()
                        if (raw.isNullOrEmpty()) null
                        else LocalDate.parse(raw, formatter).atStartOfDay(ZoneOffset.UTC).format(DateTimeFormatter.ISO_INSTANT)
                    }
                    fn
                }
            }
            else -> error("Unknown mapping function: $fnName")
        }
    }

    private fun compileNumeric(expr: String, headerIndex: Map<String, Int>): (Array<String>) -> Double {
        expr.toDoubleOrNull()?.let { c -> return { c } }
        val compiled = compile(expr, headerIndex)
        return { row ->
            when (val v = compiled(row)) {
                is Number -> v.toDouble()
                is String -> v.toDoubleOrNull() ?: 0.0
                else -> 0.0
            }
        }
    }

    fun buildHierarchyPaths(indices: IntArray, row: Array<String>): List<String> {
        val result = ArrayList<String>(indices.size)
        val path = StringBuilder()
        var depth = 0
        for (idx in indices) {
            val part = row.getOrNull(idx)?.trim()
            if (part.isNullOrEmpty()) break
            if (depth > 0) path.append('/')
            path.append(part)
            result.add("$depth/$path")
            depth++
        }
        return result
    }

    private fun isBalancedSingleCall(s: String): Boolean {
        val openIdx = s.indexOf('(')
        if (openIdx < 0 || !s.endsWith(')')) return false
        var depth = 0
        for (i in openIdx until s.length) {
            when (s[i]) {
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0 && i < s.length - 1) return false
                }
            }
        }
        return depth == 0
    }

    private fun splitArgs(argsStr: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var quoteChar = '\''
        for (ch in argsStr) {
            if (!inQuotes && (ch == '\'' || ch == '"')) {
                inQuotes = true
                quoteChar = ch
                current.append(ch)
            } else if (inQuotes && ch == quoteChar) {
                inQuotes = false
                current.append(ch)
            } else if (!inQuotes && ch == ',') {
                result.add(current.toString().trim())
                current.setLength(0)
            } else {
                current.append(ch)
            }
        }
        if (current.isNotEmpty()) result.add(current.toString().trim())
        return result
    }

    private fun unquote(s: String): String =
        s.trim().removeSurrounding("'").removeSurrounding("\"").removePrefix("\${").removeSuffix("}")

    private fun requireCol(colName: String, headerIndex: Map<String, Int>): Int =
        headerIndex[colName] ?: error("CSV column '$colName' not found in header: ${headerIndex.keys}")
}
