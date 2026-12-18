package com.dataeater.app.builder

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** A part is identified by the private export record, never by its returned filename. */
internal object MobileBatches {
    const val SIZE = 12
    const val LEGACY_PAGES = 64

    data class Part(val index: Int, val token: String, val pages: IntRange) {
        val number get() = index + 1
        val label get() = "Part $number (pages ${pages.first}–${pages.last})"
        fun receipt(workspace: File) = File(workspace, "accepted-$number.json")
    }

    fun plan(total: Int): JSONArray {
        require(total in 1..LEGACY_PAGES)
        return JSONArray((1..total step SIZE).map { UUID.randomUUID().toString() })
    }

    private fun parts(local: JSONObject): List<Part> {
        val total = local.getJSONArray("images").length()
        val tokens = local.getJSONArray("batches")
        require(total in SIZE+1..LEGACY_PAGES && tokens.length() == (total + SIZE - 1) / SIZE)
        return (0 until tokens.length()).map { i ->
            Part(i, tokens.getString(i), (i * SIZE + 1)..minOf(total, (i + 1) * SIZE))
        }
    }

    fun export(workspace: File, doc: BuilderCore.Document, template: JSONObject, local: JSONObject,
               prompt: String): List<File> {
        val parts = parts(local)
        val rows = template.getJSONArray("pages")
        val dir = File(workspace, "requests")
        require(dir.mkdir())
        return parts.map { part ->
            BuilderCore.checkpoint()
            val range = part.pages
            val subset = JSONArray(range.map { rows.getJSONObject(it - 1) })
            val request = JSONObject().put("format", template.getString("format")).put("version", 1)
                .put("job", workspace.name).put("batch", part.token).put("pages", subset)
            val text = BuilderReview.render(doc.pages.slice(range.first-1 until range.last))
            val prefix = "${part.label} of ${parts.size} parts. Keep the original PDF page numbers. Return part-${part.number}-reply.zip.\n\n"
            val entries = linkedMapOf(
                "LLM_PROMPT.txt" to (prefix + prompt).toByteArray(),
                "template.json" to request.toString(2).toByteArray(),
                "original/pages.txt" to text.toByteArray()
            )
            for (n in range) {
                val path = "media/page-$n.png"
                entries[path] = File(workspace, "review/$path").readBytes()
            }
            val file = File(dir, "part-${part.number}-of-${parts.size}-pages-${range.first}-${range.last}.zip")
            BuilderCore.writeZip(file, entries)
            file
        }
    }

    private fun missing(workspace: File, parts: List<Part>) = parts.filterNot { it.receipt(workspace).isFile }

    fun pending(workspace: File): String? {
        val local = File(workspace, "mobile-job.json")
        if (!local.isFile || !File(workspace, "requests").isDirectory) return null
        val parts = parts(JSONObject(local.readText()))
        val missing = missing(workspace, parts)
        if (missing.isEmpty() || missing.size == parts.size) return null
        return "${parts.size - missing.size} of ${parts.size} replies saved. Still needed · " +
            missing.joinToString { it.number.toString() }
    }

    /** Validate before publishing. Retrying the same reply is safe, a different reply cannot overwrite it. */
    @Synchronized
    fun accept(workspace: File, local: JSONObject, reply: JSONObject,
               validate: (JSONObject, Int) -> Unit): JSONArray? {
        val parts = parts(local)
        val part = parts.singleOrNull { it.token == reply.opt("batch") }
            ?: error("This part belongs to a different export.")
        val rows = reply.getJSONArray("pages")
        require(rows.length() == part.pages.count()) { "Return every page of ${part.label} exactly once." }
        for ((i, n) in part.pages.withIndex()) {
            BuilderCore.checkpoint()
            validate(rows.getJSONObject(i), n)
        }
        val destination = part.receipt(workspace)
        val data = rows.toString()
        BuilderCore.checkpoint()
        if (destination.exists()) {
            require(destination.readText() == data) {
                "${part.label} already has a different reply. The earlier reply was kept."
            }
        } else {
            val stage = File.createTempFile("part-", ".tmp", workspace)
            try {
                stage.outputStream().use { it.write(data.toByteArray()); it.fd.sync() }
                BuilderCore.checkpoint()
                Files.move(stage.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } finally { stage.delete() }
        }
        if (missing(workspace, parts).isNotEmpty()) return null
        val combined = JSONArray()
        for (saved in parts) {
            BuilderCore.checkpoint()
            val records = JSONArray(saved.receipt(workspace).readText())
            require(records.length() == saved.pages.count()) { "Incomplete saved part. Prepare a new export." }
            for (i in 0 until records.length()) combined.put(records.getJSONObject(i))
        }
        return combined
    }
}
