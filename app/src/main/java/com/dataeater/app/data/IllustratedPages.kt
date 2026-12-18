package com.dataeater.app.data

import com.dataeater.app.model.Chunk
import com.dataeater.app.model.SourceDiagram
import com.dataeater.app.model.SourcePage
import org.json.JSONObject

/** Optional page index, bound to existing source passages and figures rather than new answer facts. */
internal object IllustratedPages {
    const val BYTE_LIMIT = IllustratedPacks.INDEX_LIMIT
    fun read(text: String, chunks: List<Chunk>, sourceHashes: Map<String, String>, sourcePages: Map<String, Int>,
             diagrams: List<SourceDiagram>): Map<String, SourcePage> {
        JsonSafety.check(text, JsonSafety.ILLUSTRATED_STRUCTURE)
        val index = JSONObject(text); require(index.opt("version") == 1) { "Unsupported page index." }
        val pages = index.getJSONArray("pages"); require(pages.length() in 1..DatabaseLimits.MAX_PASSAGES) { "Invalid page index size." }
        require(diagrams.all { it.description.isNotBlank() }) { "Indexed illustrated pages need a description for every figure." }
        val passages = chunks.associateBy { it.id }; val figures = diagrams.associateBy { it.figureId }
        val seenPages = mutableSetOf<Pair<String, Int>>(); val linked = mutableMapOf<String, SourcePage>()
        val linkedFigures = mutableSetOf<String>()
        fun string(j: JSONObject, field: String, max: Int): String = (j.opt(field) as? String)
            ?.takeIf { it.isNotBlank() && it.length <= max } ?: error("Invalid page $field.")
        for (i in 0 until pages.length()) {
            val p = pages.getJSONObject(i); val source = string(p, "source_id", 256)
            val page = p.opt("page") as? Int ?: error("Invalid page number.")
            require(source in sourceHashes && p.opt("source_sha256") == sourceHashes[source] &&
                page in 1..sourcePages.getValue(source) && seenPages.add(source to page)) { "Invalid or duplicate page ownership." }
            val path = p.getJSONArray("section_path"); require(path.length() in 1..8) { "Invalid section ancestry." }
            val ancestry = (0 until path.length()).map { n -> (path.opt(n) as? String)?.takeIf { it.isNotBlank() && it.length <= 160 }
                ?: error("Invalid section heading.") }
            val metadata = SourcePage(source, page, string(p, "printed_page", 160), ancestry, string(p, "description", 2000))
            val ids = p.getJSONArray("passage_ids"); require(ids.length() in 1..512) { "Invalid page passage count." }
            for (n in 0 until ids.length()) {
                val id = ids.opt(n) as? String ?: error("Invalid page passage identifier.")
                val chunk = passages[id] ?: error("Unknown page passage.")
                require(chunk.sourceId == source && chunk.page == page && linked.put(id, metadata) == null) { "Page/passage mismatch or duplicate." }
            }
            val figureIds = p.getJSONArray("figure_ids"); require(figureIds.length() <= DatabaseLimits.MAX_ENTRIES)
            for (n in 0 until figureIds.length()) {
                val id = figureIds.opt(n) as? String ?: error("Invalid page figure identifier.")
                val figure = figures[id] ?: error("Unknown page figure.")
                require(figure.sourceId == source && figure.page == page && figure.printedPage == metadata.printedPage && linkedFigures.add(id)) { "Page/figure mismatch or duplicate." }
            }
        }
        require(linked.keys == passages.keys && linkedFigures == figures.keys) { "Incomplete page index." }
        return linked
    }
}
