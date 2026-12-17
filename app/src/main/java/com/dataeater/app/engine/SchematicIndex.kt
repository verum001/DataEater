package com.dataeater.app.engine

import com.dataeater.app.model.Chunk

/** Navigation for illustrated electrical sheets. A shared title is never a wiring fact. */
internal class SchematicIndex(chunks: List<Chunk>, private val words: (String) -> List<String>) {
    private val label = Regex("""(?i)^(?:\d{1,4}|[a-z]{1,3}\d{1,4})[.):–-]?\s+\p{L}""")
    private val heading = Regex("""(?i)\b(?:(?:wiring|electrical|circuit)\s+(?:diagrams?|schematics?)|электросхема)\b""")
    private val continuation = Regex("""(?i)\s*\(?(?:cont[’']?d|continued|продолжение)\)?\.?$""")
    private data class Sheet(val chunk: Chunk, val title: String, val continued: Boolean,
                             val terms: Set<String>, val keys: List<Chunk>)
    private val sheets: List<Sheet>

    init {
        val illustrated = chunks.filter { it.diagrams.isNotEmpty() && it.page > 0 && it.page == it.pageEnd }
        val nearby = illustrated.flatMap { listOf(it.sourceId to (it.page - 1), it.sourceId to (it.page + 1)) }.toSet()
        val pages = chunks.filter { it.page > 0 && it.page == it.pageEnd && (it.sourceId to it.page) in nearby }
            .groupBy { it.sourceId to it.page }
        fun title(c: Chunk) = c.text.lineSequence().take(6).map { it.trim() }
            .firstOrNull { it.length in 4..140 && heading.containsMatchIn(it) }
            ?.lowercase()?.replace('’', '\'')?.replace(Regex("""\s+"""), " ")
        val titles = illustrated.associate { it.id to title(it) }
        val candidates = illustrated.mapNotNull { c ->
            val caption = c.diagrams.joinToString(" ") { it.caption }
            val printed = titles[c.id]
            if (!heading.containsMatchIn(caption) &&
                !(printed != null && words(caption + " " + c.section).any { it in DRAWING })) return@mapNotNull null
            val line = printed ?: caption.lowercase()
            Sheet(c, line.replace(continuation, ""), continuation.containsMatchIn(line),
                words("$caption ${c.section} $line").toSet(), emptyList())
        }
        sheets = candidates.map { sheet ->
            val c = sheet.chunk
            val exact = titles[c.id] ?: return@map sheet
            // Keep the continuation marker for sheet-to-key matching. Only a
            // unique adjacent sheet in the same document may claim the key.
            val keys = listOf(c.page-1,c.page+1).mapNotNull { p ->
                val adjacent = pages[c.sourceId to p] ?: return@mapNotNull null
                if (adjacent.none { title(it) == exact }) return@mapNotNull null
                if (candidates.count { it.chunk.sourceId == c.sourceId &&
                        kotlin.math.abs(it.chunk.page-p) == 1 && titles[it.chunk.id] == exact } != 1) return@mapNotNull null
                adjacent.filter { row -> row.text.lineSequence().count { label.containsMatchIn(it.trim()) } >= 2 }.ifEmpty { null }
            }
            sheet.copy(keys = keys.singleOrNull().orEmpty())
        }
    }

    private fun close(a: String, b: String) = a.length >= 6 && a.length == b.length &&
        a.all(Char::isLetter) && b.all(Char::isLetter) && a.indices.count { a[it] != b[it] } == 1

    fun drawingFor(key: Chunk, topic: List<String>): Chunk? {
        if (topic.isEmpty() || key.text.lineSequence().none { row ->
                label.containsMatchIn(row.trim()) && words(row).containsAll(topic)
            }) return null
        return sheets.singleOrNull { sheet -> sheet.keys.any { it.id == key.id && it.sourceId == key.sourceId } }?.chunk
    }

    fun find(terms: List<String>): List<Chunk> {
        val overview = terms.any { it in SCOPE }
        val topic = subject(terms)
        val matches = sheets.mapNotNull { sheet ->
            val missing = topic.filterNot { t -> t in sheet.terms || (overview && sheet.terms.any { close(t,it) }) }
            val key = if (missing.isEmpty()) null else sheet.keys.firstOrNull { k ->
                k.text.lineSequence().any { row -> label.containsMatchIn(row.trim()) && words(row).containsAll(missing) }
            } ?: return@mapNotNull null
            val general = sheet.terms.any { it in GENERAL } && sheet.terms.none { t -> t.any(Char::isDigit) }
            val score = (if (general) 4 else 0) + (if (!sheet.continued) 1 else 0) +
                (if (topic.isNotEmpty() && missing.isEmpty()) 8 else 0)
            Triple(sheet, key, score)
        }.sortedByDescending { it.third }
        val (best, key, score) = matches.firstOrNull() ?: return emptyList()
        // Equally strong candidates from different sources or models remain
        // visible as separate results. Never attach a key to another sheet.
        if (matches.count { it.third == score } > 1) {
            return matches.takeWhile { it.third == score }.flatMap { listOfNotNull(it.first.chunk, it.second) }
        }
        val related = sheets.singleOrNull { it.chunk.sourceId == best.chunk.sourceId &&
            it.title == best.title && it.continued != best.continued &&
            kotlin.math.abs(it.chunk.page-best.chunk.page) in 1..4 }
        return listOfNotNull(best.chunk, key, related?.chunk)
    }

    companion object {
        private val DRAWING = setOf("schematic","diagram","drawing","электросхема")
        private val REQUEST = DRAWING + setOf("wiring","electrical","circuit","show","me","please","покажи")
        private val SCOPE = setOf("whole","complete","overall","entire","overview","full")
        private val GENERAL = SCOPE + setOf("basic","main","general","standard")
        fun subject(terms: List<String>) = terms.filterNot { it in REQUEST || it in SCOPE }
        fun requested(terms: List<String>) = "электросхема" in terms ||
            (terms.any { it in DRAWING } && terms.any { it in setOf("wiring","electrical","circuit") })
    }
}
