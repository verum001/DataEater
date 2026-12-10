package com.dataeater.app.builder

import org.json.JSONArray
import org.json.JSONObject

/** Optional source-local navigation. Titles are metadata, never added to source facts. */
object BuilderHierarchy {
    class CapacityException(message: String) : IllegalArgumentException(message)
    const val MAX_NODES = 8192
    const val MAX_BYTES = 1024 * 1024
    private val kinds = setOf("document", "chapter", "section", "subsection", "paragraph", "table", "figure", "procedure")
    private val origins = setOf("bookmark", "manual", "heading", "numbering", "typography", "ocr", "legacy")
    private val statuses = setOf("publisher", "reviewed", "candidate")
    private val identifier = Regex("[A-Za-z0-9._:-]{1,128}")

    fun fromPassages(sourceId: String, title: String, totalPages: Int, chunks: JSONArray, origin: String): JSONObject {
        fun titleLimit(text: String): String { val points = text.codePoints().limit(240).toArray();return String(points, 0, points.size) }
        fun node(id: String, parent: String?, kind: String, heading: String, start: Int, end: Int, publisher: Boolean) =
            JSONObject().put("id", id).put("parent_id", parent ?: JSONObject.NULL).put("kind", kind).put("title", titleLimit(heading))
                .put("page_start", start).put("page_end", end).put("status", if (publisher) "publisher" else "candidate")
                .put("origin", if (publisher) "bookmark" else if (kind == "document") "legacy" else "heading").put("passage_ids", JSONArray())
        val rows = JSONArray().put(node("n0", null, "document", title.ifBlank { sourceId }, 1, totalPages, false))
        var previous = emptyList<String>(); var active = mutableListOf<JSONObject>()
        for (i in 0 until chunks.length()) {
            BuilderCore.checkpoint()
            val c = chunks.getJSONObject(i)
            if (c.getString("source_id") != sourceId) continue
            val context = c.optString("search_context", "")
            val path = context.split(" > ").map(String::trim).filter(String::isNotEmpty).ifEmpty { listOf(c.optString("section", "")).filter(String::isNotEmpty) }
            if (path.size >= 12) throw CapacityException("Source ancestry is too deep.")
            var common = 0
            while (common < minOf(path.size, previous.size) && path[common] == previous[common]) common++
            active = active.take(common).toMutableList()
            if (rows.length() + path.size - common > MAX_NODES) throw CapacityException("Too many hierarchy nodes.")
            for (level in common until path.size) {
                val n = node("n${rows.length()}", active.lastOrNull()?.getString("id") ?: "n0", if (level == 0) "chapter" else if (level == 1) "section" else "subsection", path[level], c.getInt("page"), c.optInt("page_end", c.getInt("page")), origin == "bookmark" && context.isNotEmpty())
                rows.put(n);active.add(n)
            }
            for (n in active) n.put("page_end", maxOf(n.getInt("page_end"), c.optInt("page_end", c.getInt("page"))))
            (active.lastOrNull() ?: rows.getJSONObject(0)).getJSONArray("passage_ids").put(c.getString("id"));previous = path
        }
        return JSONObject().put("version", 1).put("source_id", sourceId).put("total_pages", totalPages).put("nodes", rows).also {
            if (it.toString().toByteArray().size > MAX_BYTES) throw CapacityException("Hierarchy metadata is too large.")
            validate(it, sourceId, chunks)
        }
    }

    fun validate(value: JSONObject, sourceId: String, chunks: JSONArray) {
        fun need(ok: Boolean) = require(ok) { "Invalid hierarchy metadata." }
        fun keys(o: JSONObject) = o.keys().asSequence().toSet()
        fun integer(o: JSONObject, name: String): Int { val n = o.opt(name);need(n is Int);return n as Int }
        val version = integer(value, "version")
        need(version in 1..2)
        need(keys(value) == setOf("version", "source_id", "total_pages", "nodes") + if (version == 2) setOf("required_context") else emptySet())
        need(value.opt("source_id") == sourceId)
        val total = integer(value, "total_pages");need(total in 1..100000 && value.toString().toByteArray().size <= MAX_BYTES)
        val rows = value.getJSONArray("nodes");need(rows.length() in 1..MAX_NODES)
        val own = (0 until chunks.length()).map { chunks.getJSONObject(it) }.filter { it.getString("source_id") == sourceId }.associateBy { it.getString("id") }
        val nodes = linkedMapOf<String, JSONObject>();val owners = mutableMapOf<String, JSONObject>();val depths = mutableMapOf<String, Int>();var links = 0
        val required = setOf("id", "parent_id", "kind", "title", "page_start", "page_end", "status", "origin", "passage_ids")
        for (i in 0 until rows.length()) {
            val n = rows.getJSONObject(i);need(keys(n).containsAll(required) && keys(n).all { it in required || it == "related_ids" })
            val id = n.getString("id");need(identifier.matches(id) && id !in nodes)
            need(n.opt("kind") in kinds && n.opt("status") in statuses && n.opt("origin") in origins)
            need(n.opt("status") != "publisher" || n.opt("origin") == "bookmark")
            need(n.opt("title") is String && n.getString("title").let { it.codePointCount(0, it.length) } in 1..240)
            val start = integer(n, "page_start");val end = integer(n, "page_end");need(start in 1..end && end <= total)
            if (i == 0) { need(n.isNull("parent_id") && n.getString("kind") == "document" && start == 1 && end == total);depths[id] = 1 }
            else {
                val parent = n.getString("parent_id");need(parent in nodes && n.getString("kind") != "document")
                val p = nodes.getValue(parent);need(p.getInt("page_start") <= start && end <= p.getInt("page_end"))
                depths[id] = depths.getValue(parent) + 1;need(depths.getValue(id) <= 12)
            }
            val refs = n.getJSONArray("passage_ids");val related = if (n.has("related_ids")) n.getJSONArray("related_ids") else JSONArray()
            links += refs.length() + related.length();need(links <= 100000 && related.length() <= 8)
            fun strings(a: JSONArray): List<String> { val list = (0 until a.length()).map { a.get(it) };need(list.all { it is String } && list.toSet().size == list.size);return list.map { it as String } }
            for (cid in strings(refs)) {
                need(cid in own && cid !in owners);owners[cid] = n;val c = own.getValue(cid);val page = integer(c, "page");val last = if (c.has("page_end")) integer(c, "page_end") else page
                need(start <= page && page <= last && last <= end)
            }
            strings(related);nodes[id] = n
        }
        for ((id,n) in nodes) {
            val related = n.optJSONArray("related_ids") ?: continue
            for (i in 0 until related.length()) need(related.getString(i) in nodes && related.getString(i) != id)
        }
        if (version == 2) {
            val dependencies = value.getJSONObject("required_context")
            val heads = keys(dependencies);need(heads.size in 1..100000)
            for (id in heads) {
                need(id in owners)
                val refs = dependencies.getJSONArray(id);need(refs.length() in 1..8)
                val targets = (0 until refs.length()).map { refs.get(it) }
                need(targets.all { it is String && it in owners } && targets.toSet().size == targets.size)
                need(targets.none { it == id || it in heads })
                need((targets + id).all { owners.getValue(it as String).getString("status") in setOf("reviewed", "publisher") })
                links += targets.size;need(links <= 100000)
            }
        }
    }
}
