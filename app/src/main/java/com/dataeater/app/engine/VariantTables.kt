package com.dataeater.app.engine

import com.dataeater.app.model.Chunk

/** Only compare complete, repeated grids. Never infer a missing cell or translate a symbol. */
internal class VariantTables(private val chunks: List<Chunk>) {
    data class Match(val table: Chunk, val display: String, val key: Chunk?)
    private data class Grid(val title: String, val rows: Map<String, List<String>>)
    private data class Table(val source: Chunk, val measure: String, val columns: List<String>, val grids: List<Grid>)
    private val spaces = Regex("""\s+""")
    private val word = Regex("""[\p{L}\d]+""")
    private val heading = Regex("""[\p{L}\d][\p{L}\d ()/.-]{1,70}""")
    private val cell = Regex("""[-–—]|[+−-]?[\p{L}\d][\p{L}\d.,/+%-]{0,20}""")
    private val series = Regex("""(?iu)\b(order|sequence|chart|порядок|последовательность)\b""")
    private fun words(text: String) = word.findAll(text.lowercase()).map { it.value }.toSet()

    private fun parse(c: Chunk): Table? {
        if (c.page != c.pageEnd || c.text.length !in 24..4096) return null
        val lines = c.text.lineSequence().map { it.trim().replace(spaces, " ") }.filter { it.isNotEmpty() }.toList()
        if (lines.size !in 10..100 || lines[1].length > 80 || lines[2].length > 80) return null
        val columns = lines[2].split(' ')
        if (columns.size !in 2..5 || columns.distinct().size != columns.size ||
            columns.any { !cell.matches(it) || it.none(Char::isLetter) } || !heading.matches(lines[1])) return null
        val starts = lines.indices.filter { lines[it] == lines[1] }.map { it - 1 }
        if (starts.size !in 2..5 || starts.first() != 0) return null
        val grids = mutableListOf<Grid>()
        for ((i, start) in starts.withIndex()) {
            val end = starts.getOrNull(i+1) ?: lines.size
            if (end-start < 5 || lines[start+2] != lines[2] || !heading.matches(lines[start])) return null
            val rows = linkedMapOf<String, List<String>>()
            for (j in start+3 until end) {
                val fields = lines[j].split(' ')
                if (fields.size != columns.size+1 || fields.any { !cell.matches(it) }) return null
                val id = fields.first()
                if (id.none(Char::isDigit) || rows.keys.any { it.equals(id, true) }) return null
                rows[id] = fields.drop(1)
            }
            grids.add(Grid(lines[start], rows))
        }
        if (grids.map { it.title.lowercase() }.distinct().size != grids.size) return null
        val common = grids.map { words(it.title) }.reduce { a,b -> a intersect b }
        if (common.none { it.any(Char::isLetter) }) return null
        if (grids.map { it.rows.keys }.reduce { a,b -> a intersect b }.size < 2) return null
        return Table(c, lines[1], columns, grids)
    }

    private fun legend(table: Table, values: List<String>, terms: Set<String>): Chunk? {
        val symbols = values.flatMap { it.split(',') }.filter { it.any(Char::isLetter) }.toSet()
        if (symbols.size < 2) return null
        val c = table.source
        val candidates = chunks.asSequence().filter {
            it.id != c.id && it.sourceId == c.sourceId && c.page > 0 && it.page == c.page && it.pageEnd == c.page &&
                it.searchContext == c.searchContext && it.text.length <= 2400
        }.take(65).toList()
        if (candidates.size > 64) return null
        return candidates.singleOrNull { candidate ->
            val starts = candidate.text.lineSequence().map { it.trim().substringBefore(' ') }.toSet()
            starts.containsAll(symbols) && words(candidate.text).any { it.length >= 4 && it.removeSuffix("s") in terms }
        }
    }

    fun match(query: String, head: Chunk): Match? {
        if (ExplicitCodeQuery.pattern(query) != null) return null
        val terms = words(query)
        val topic = terms.map { it.removeSuffix("s") }.toSet()
        val table = parse(head)
        if (table != null) {
            val ids = table.grids.flatMap { it.rows.keys }.distinct().filter { it.lowercase() in terms }
            if (ids.isEmpty() && series.containsMatchIn(query)) {
                val key = legend(table, table.grids.flatMap { it.rows.values.flatten() }, topic) ?: return null
                return Match(head, "", key)
            }
            if (ids.size != 1) return null
            val id = ids.single()
            val rows = table.grids.map { it.rows[id] ?: return null }
            if (rows.distinct().size == 1) return null
            val display = buildString {
                appendLine("${table.measure} · $id")
                table.grids.forEachIndexed { i, grid ->
                    appendLine(grid.title)
                    appendLine(table.columns.zip(rows[i]).joinToString("   ·   ") { (column, value) -> "$column  $value" })
                }
            }.trimEnd()
            if (display.length > 700) return null
            return Match(head, display, legend(table, rows.flatten(), topic))
        }
        // A request for a sequence may rank the introductory paragraph above the grid.
        // Require a shared branch and an independently matching key in the same source.
        if (!series.containsMatchIn(query) || head.searchContext.isBlank() || head.page <= 0) return null
        val parent = head.searchContext.substringBeforeLast(" > ", "")
        val adjacent = chunks.asSequence().filter {
            it.sourceId == head.sourceId && kotlin.math.abs(it.page - head.page) <= 4 &&
                (it.searchContext == head.searchContext ||
                    (" > " in parent && it.searchContext.substringBeforeLast(" > ", "") == parent))
        }.take(65).toList()
        if (adjacent.size > 64) return null
        val grid = adjacent.asSequence().mapNotNull(::parse).singleOrNull() ?: return null
        val key = legend(grid, grid.grids.flatMap { it.rows.values.flatten() }, topic) ?: return null
        return Match(grid.source, "", key)
    }
}
