package com.dataeater.app.engine

import com.dataeater.app.model.Chunk

/** Navigation hints only. A shared full-page image alone does not identify a figure passage. */
internal class IllustrationRanking(chunks: Sequence<Chunk>, tokenize: (String) -> List<String>) {
    private val byNumber = mutableMapOf<String, MutableSet<Int>>()
    private val byTopic = mutableMapOf<String, MutableSet<Int>>()

    init {
        chunks.forEachIndexed { id, chunk ->
            if (chunk.diagrams.isEmpty()) return@forEachIndexed
            val topics = mutableSetOf<String>()
            var hasCaption = false
            // Inline references ("see Figure 4") and page-wide AI prose are not captions.
            for (match in CAPTION.findAll(chunk.text)) {
                hasCaption = true
                byNumber.getOrPut(match.groupValues[1].lowercase()) { mutableSetOf() }.add(id)
                topics.addAll(tokenize(match.groupValues[2]))
            }
            for (diagram in chunk.diagrams) {
                // A cropped figure is explicitly linked to its passages. For full pages
                // only the passage containing the printed caption gets the heading hint.
                if (diagram.asset != diagram.fullPageAsset || hasCaption) {
                    topics.addAll(tokenize(diagram.caption))
                }
            }
            for (word in topics) byTopic.getOrPut(word) { mutableSetOf() }.add(id)
        }
    }

    /** Exact, standalone lookups preserve single digits and compound figure numbers. */
    fun numbered(query: String): Set<Int>? {
        if (byNumber.isEmpty()) return null
        val number = LOOKUP.matchEntire(query.trim())?.groupValues?.get(1) ?: return null
        return byNumber[number.lowercase()].orEmpty()
    }

    data class Focus(val terms: List<String>, val ids: Set<Int>)

    fun focus(terms: List<String>): Focus? {
        if (byTopic.isEmpty() || terms.none { it in VISUAL }) return null
        val topic = terms.filterNot { it in REQUEST }
        if (topic.isEmpty()) return null
        val sets = topic.map { byTopic[it] ?: return null }
        val candidates = sets.minBy { it.size }.filterTo(mutableSetOf()) { id -> sets.all { id in it } }
        return if (candidates.isEmpty()) null else Focus(topic, candidates)
    }

    private companion object {
        const val LABEL = """(?:figure|fig\.?|рисунок|рис\.?)\h*(?:[#№]\h*)?(\d{1,8}(?:[.-]\d{1,8}){0,6}[a-zа-я]?)"""
        // A label can stand alone at the end of a passage. Keep the title to one line.
        val CAPTION = Regex(
            """^\h*$LABEL(?![.-]\d)(?:\h*[.:–—-]\h*|(?=\h*$))\s*([^\r\n]{0,240})""",
            setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE)
        )
        val LOOKUP = Regex("""(?:(?:show(?: me)?|покажи(?:те)?)\s+)?$LABEL[.?!]?""", RegexOption.IGNORE_CASE)
        val REQUEST = setOf("show", "me", "please", "picture", "illustration", "diagram", "drawing",
            "image", "figure", "покажи", "покажите", "рисунок", "схема", "схему", "чертеж", "чертёж", "изображение")
        val VISUAL = REQUEST - setOf("me", "please", "show", "покажи", "покажите") +
            setOf("pinout", "layout", "schematic", "распиновка", "распиновку")
    }
}
