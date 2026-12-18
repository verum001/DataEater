package com.dataeater.app.builder

import org.json.JSONArray
import org.json.JSONObject

/** Candidate navigation only. Never transfer text or an image to another physical page. */
internal object DiagramLinks {
    private const val FIG = """(?:fig(?:ure)?\.?|рис(?:унок)?\.?|abb\.?|figura|図)\s*[#№]?\s*(\d{1,6}(?:[.-]\d{1,6}){0,3}[a-zа-я]?)"""
    private val caption = Regex("""^$FIG(?:\s*[:.—–-]\s*|\s+)(.{2,160})$""", RegexOption.IGNORE_CASE)
    private val keyHeading = Regex("""^(?:key|legend|parts list|обозначения|экспликация|légende|legende)(?:\s+(?:to|for|к|de|zu))?\s*[:—–-]?\s*$FIG[.:]?$""", RegexOption.IGNORE_CASE)
    private val bareKey = Regex("""(?:key|legend|parts list|component identification|обозначения|экспликация|légende|legende):?""", RegexOption.IGNORE_CASE)
    private const val MARK = """(?:\p{L}{1,3}\d{0,4}|\d{1,4}\p{L}?)"""
    private val marker = Regex(MARK)
    private val separated = Regex("""^\(?$MARK\)?\s*[-–—:]\s*\p{L}""")
    private val splitGroup = Regex("[ ,/]+")
    private val entry = Regex("""^\(?($MARK)\)?(?:\s*[.:—–-]\s*|\s+)(\p{L}.{1,94})$""")
    private val spaces = Regex("""\s+""")
    private fun clean(s: String) = s.trim().replace(spaces, " ")
    data class Hints(val labels: List<String>, val rows: List<String>)
    fun hints(record: JSONObject): Hints {
        fun items(name: String): List<String> {
            if (!record.has(name)) return emptyList()
            val a = record.getJSONArray(name)
            require(a.length() <= 32) { "Keep at most 32 entries in $name." }
            return (0 until a.length()).map { i ->
                val v = a.get(i)
                require(v is String && v.length in 1..110 && v.none(Char::isISOControl)) { "Check $name in the reply." }
                clean(v)
            }
        }
        val labels = items("drawing_labels")
        require(labels.all(marker::matches) && labels.distinct().size == labels.size) { "Use distinct short callouts in drawing_labels." }
        return Hints(labels, items("legend_rows"))
    }

    private data class Line(val id: String, val text: String)
    private data class Part(val label: String, val name: String, val id: String)
    private data class Sheet(val number: Int, val scope: List<String>, val caption: Line?, val figure: String?,
                             val labels: Set<String>, val key: String?, val parts: List<Part>, val ambiguous: Boolean)
    private fun read(number: Int, lines: List<Line>, record: JSONObject): Sheet {
        val hints = hints(record)
        val titles = lines.mapNotNull { line -> caption.matchEntire(line.text)?.let { line to it.groupValues[1].lowercase() } }
        val keys = lines.mapNotNull { keyHeading.matchEntire(it.text)?.groupValues?.get(1)?.lowercase() }
        val paths = record.getJSONArray("section_path")
        val scope = (0 until maxOf(1, paths.length()-1)).map { clean(paths.getString(it)).lowercase() }
        // A PDF may expose the leader labels as a row or one isolated glyph per line.
        val runs = mutableListOf<Pair<Line, Set<String>>>()
        var start: Line? = null
        val current = linkedSetOf<String>()
        fun finish() {
            if (current.size in 2..32) runs.add(requireNotNull(start) to current.toSet())
            start = null
            current.clear()
        }
        for (line in lines) {
            val words = line.text.split(splitGroup)
            if (words.size <= 32 && words.all { marker.matches(it) &&
                    (it.length == 1 || it.any(Char::isDigit) || it.all(Char::isUpperCase)) }) {
                if (start == null) start = line
                current.addAll(words)
            } else finish()
        }
        finish()
        val printed = runs.singleOrNull()
        val labels = hints.labels.toSet().ifEmpty { printed?.second.orEmpty() }
        val parts = mutableListOf<Part>()
        var inKey = false
        for ((id, line) in lines) {
            if (bareKey.matches(line) || keyHeading.matches(line)) { inKey = true; continue }
            val row = entry.matchEntire(line)
            if (row == null) { inKey = false; continue }
            if (!inKey && line !in hints.rows && !separated.containsMatchIn(line)) continue
            val (label, name) = row.destructured
            if (name.endsWith('.') || name.contains(" > ")) continue
            if (line !in hints.rows && label.length > 1 && label.all(Char::isLetter) && !label.all(Char::isUpperCase)) continue
            parts.add(Part(label, name, id))
        }
        val title = titles.singleOrNull()
        val ambiguous = runs.size > 1 && hints.labels.isEmpty() || titles.size > 1 || keys.size > 1 || parts.size > 32 ||
            parts.distinctBy { it.label }.size != parts.size || (hints.rows.isNotEmpty() && !lines.map { it.text }.containsAll(hints.rows))
        return Sheet(number, scope, title?.first ?: (printed?.first ?: lines.firstOrNull()).takeIf { labels.isNotEmpty() },
            title?.second, labels, keys.singleOrNull(), parts, ambiguous)
    }

    /** Resolve after all ZIPs arrive, so a later duplicate can veto an earlier candidate. */
    fun apply(records: JSONArray, chunks: JSONArray, hierarchy: JSONObject): Int {
        val byPage = (0 until records.length()).map { records.getJSONObject(it) }.associateBy { it.getInt("page") }
        val byId = (0 until chunks.length()).map { chunks.getJSONObject(it) }.associateBy { it.getString("id") }
        val sheets = byId.values.groupBy { it.getInt("page") }.map { (n, rows) ->
            BuilderCore.checkpoint()
            val lines = rows.flatMap { row -> row.getString("text").lineSequence().map {
                Line(row.getString("id"), clean(it))
            }.filter { it.text.isNotEmpty() }.toList() }
            read(n, lines, byPage[n] ?: JSONObject().put("section_path", JSONArray().put("PDF $n")))
        }
        val targets = mutableMapOf<String, String>()
        val topics = mutableMapOf<String, String>()
        val names = mutableMapOf<String, MutableList<String>>()
        var count = 0
        for (key in sheets) {
            if (key.ambiguous || key.parts.isEmpty()) continue
            val drawing = if (key.key != null) {
                if (sheets.count { it.key == key.key } != 1) continue
                sheets.singleOrNull { it.figure == key.key }
            } else {
                // A lone item number is not an identity. Unnumbered neighbouring sheets
                // need the same branch and multiple independently observed callouts.
                val marks = key.parts.map { it.label }.toSet()
                sheets.singleOrNull { s ->
                    s.scope == key.scope && kotlin.math.abs(s.number - key.number) <= 1 &&
                        (s.number == key.number || s.parts.isEmpty()) &&
                        s.labels.intersect(marks).size >= 2 && (s.number == key.number || marks.any { it in s.labels && it.any(Char::isLetter) })
                }
            } ?: continue
            val anchor = drawing.caption ?: continue
            if (drawing.number !in byPage || drawing.ambiguous || drawing.figure != null && sheets.count { it.figure == drawing.figure } != 1) continue
            val matched = key.parts.filter { drawing.labels.isEmpty() || it.label in drawing.labels }
            if (key.key == null && drawing.number != key.number && sheets.any { other ->
                other != key && other.scope == drawing.scope && kotlin.math.abs(other.number - drawing.number) <= 1 &&
                    other.parts.any { it.label in drawing.labels }
            }) continue
            if (matched.isEmpty()) continue
            val title = if (drawing.figure != null) anchor.text else
                byPage.getValue(drawing.number).getJSONArray("section_path").let { it.getString(it.length()-1) }
            for (part in matched) {
                if (key.number != drawing.number) targets[part.id] = anchor.id
                topics[part.id] = title
                names.getOrPut(part.id) { mutableListOf() }.add(part.name)
                count++
            }
        }
        if (count == 0) return 0
        val nodes = JSONArray(hierarchy.getJSONArray("nodes").toString())
        val anchors = targets.values.toSet()
        if (targets.keys.any { it in anchors } || nodes.length()+targets.size+anchors.size > BuilderHierarchy.MAX_NODES) return 0
        // Split only participating passages into leaf nodes. Preserve candidate status.
        val additions = JSONArray()
        for (i in 0 until nodes.length()) {
            val parent = nodes.getJSONObject(i)
            val ids = parent.getJSONArray("passage_ids")
            val keep = JSONArray()
            for (j in 0 until ids.length()) {
                val id = ids.getString(j)
                if (id !in targets && id !in anchors) { keep.put(id); continue }
                val n = byId.getValue(id).getInt("page")
                val title = names[id]?.joinToString(" · ")?.let { it.substring(0, it.offsetByCodePoints(0, minOf(240, it.codePointCount(0, it.length)))) } ?: "PDF $n"
                val node = JSONObject().put("id","link-$id").put("parent_id",parent.getString("id"))
                    .put("kind", if (id in anchors) "figure" else "table")
                    .put("title", title).put("page_start",n).put("page_end",n)
                    .put("origin","numbering").put("status","candidate").put("passage_ids",JSONArray().put(id))
                targets[id]?.let { node.put("related_ids", JSONArray().put("link-$it")) }
                additions.put(node)
            }
            parent.put("passage_ids",keep)
        }
        for (i in 0 until additions.length()) nodes.put(additions.get(i))
        if (nodes.toString().toByteArray().size + 256 > BuilderHierarchy.MAX_BYTES) return 0
        hierarchy.put("nodes", nodes)
        for ((id, title) in topics) {
            val row = byId.getValue(id)
            val context = row.getString("search_context") + " · " + title
            val enriched = StringBuilder(context)
            for (name in names.getValue(id)) {
                if (enriched.length + name.length + 3 > 2000) break
                enriched.append(" · ").append(name)
            }
            row.put("search_context", enriched.toString())
        }
        return count
    }
}
