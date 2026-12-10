package com.dataeater.app.engine

import com.dataeater.app.builder.BuilderHierarchy
import com.dataeater.app.model.Chunk
import com.dataeater.app.model.SourceInfo
import org.json.JSONArray
import org.json.JSONObject

/** Optional source-local navigation; labels are never evidence or executable instructions. */
class HierarchyNavigation(sources: List<SourceInfo>, chunks: List<Chunk>) {
    private data class Node(val parent: String?, val status: String, val passages: List<String>)
    private data class Tree(val nodes: Map<String, Node>, val owners: Map<String, String>, val required: Map<String, List<String>>)
    private val byId = chunks.associateBy { it.id }
    private val trees: Map<String, Tree>
    init {
        val grouped = chunks.groupBy { it.sourceId }
        var bytes = 0L
        trees = buildMap {
            for (source in sources) {
                val text = source.hierarchyJson ?: continue
                bytes += text.toByteArray(Charsets.UTF_8).size
                require(bytes <= 4L * BuilderHierarchy.MAX_BYTES) { "Pack hierarchy metadata is too large." }
                val raw = JSONObject(text)
                val own = JSONArray()
                for (chunk in grouped[source.id].orEmpty()) own.put(JSONObject().put("id", chunk.id)
                    .put("source_id", chunk.sourceId).put("page", chunk.page).put("page_end", chunk.pageEnd))
                BuilderHierarchy.validate(raw, source.id, own)
                val nodes = linkedMapOf<String, Node>(); val owners = mutableMapOf<String, String>()
                val rows = raw.getJSONArray("nodes")
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i); val id = row.getString("id"); val refs = row.getJSONArray("passage_ids")
                    val passages = (0 until refs.length()).map { refs.getString(it) }
                    nodes[id] = Node(if (row.isNull("parent_id")) null else row.getString("parent_id"), row.getString("status"), passages)
                    passages.forEach { owners[it] = id }
                }
                val required = raw.optJSONObject("required_context")
                val dependencies = required?.keys()?.asSequence()?.associateWith { id ->
                    val refs = required.getJSONArray(id);(0 until refs.length()).map { refs.getString(it) }
                }.orEmpty()
                put(source.id, Tree(nodes, owners, dependencies))
            }
        }
    }

    /** Source-local, explicitly reviewed evidence. Never establishes a primary search match. */
    fun required(chunk: Chunk): List<Chunk> = trees[chunk.sourceId]?.required?.get(chunk.id).orEmpty().map(byId::getValue)

    /** Keep primary ordering, add at most two complete parents /2000 extra characters. */
    fun expand(primary: List<SearchEngine.SearchResult>, question: String): List<SearchEngine.SearchResult> {
        val result = primary.toMutableList(); val seen = primary.map { it.chunk.id }.toMutableSet()
        val code = ExplicitCodeQuery.pattern(question); var remaining = 2000; var added = 0
        for (match in primary) {
            val tree = trees[match.chunk.sourceId] ?: continue
            var key = tree.owners[match.chunk.id]
            while (key != null) {
                val child = tree.nodes.getValue(key)
                if (child.status !in TRUSTED_PATH) break
                key = child.parent
                if (key == null) break
                val parent = tree.nodes.getValue(key)
                if (parent.status !in TRUSTED_PATH) break
                for (id in parent.passages) {
                    if (added >= 2) return result
                    val chunk = byId.getValue(id)
                    if (id in seen) continue
                    val cost = chunk.text.length + chunk.section.length + 200
                    if (cost > remaining) continue
                    if (code != null && !code.containsMatchIn(chunk.text) && !code.containsMatchIn(chunk.section)) continue
                    result += SearchEngine.SearchResult(chunk, match.score, emptyList())
                    seen += id; remaining -= cost; added++
                }
            }
        }
        return result
    }

    companion object {
        private val TRUSTED_PATH = setOf("publisher", "reviewed")
        /** Collections namespace passage/source IDs in memory; original archives are untouched. */
        fun namespace(text: String, prefix: String): String {
            val value = JSONObject(text).put("source_id", "$prefix:${JSONObject(text).getString("source_id")}")
            val nodes = value.getJSONArray("nodes")
            for (i in 0 until nodes.length()) {
                val refs = nodes.getJSONObject(i).getJSONArray("passage_ids")
                for (j in 0 until refs.length()) refs.put(j, "$prefix:${refs.getString(j)}")
            }
            value.optJSONObject("required_context")?.let { dependencies ->
                val mapped = JSONObject()
                for (id in dependencies.keys()) {
                    val refs = dependencies.getJSONArray(id)
                    mapped.put("$prefix:$id", JSONArray((0 until refs.length()).map { "$prefix:${refs.getString(it)}" }))
                }
                value.put("required_context", mapped)
            }
            return value.toString()
        }
    }
}
