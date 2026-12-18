package com.dataeater.app.builder

import com.dataeater.app.data.DatabaseReader
import com.dataeater.app.data.IllustratedPacks
import com.dataeater.app.data.JsonSafety
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile

/** The external AI supplies navigation only. All evidence, media and links come from a private export. */
internal object MobileReview {
    private const val FORMAT = "dataeater-page-review"
    internal const val MAX_REPLY = 8L * 1024 * 1024
    private const val LOCAL = "mobile-job.json"
    private const val TEMPLATE = "template.json"
    private const val REPLY = "reply.json"
    private val jobId = Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")

    fun eligible(docs: List<BuilderCore.Document>, encrypted: Boolean): Boolean {
        val doc = docs.singleOrNull() ?: return false
        return !encrypted && doc.filename.endsWith(".pdf", true) && doc.totalPages in 1..10000 &&
            doc.pages.isNotEmpty() && doc.pages.all { it.number in 1..doc.totalPages } &&
            doc.pages.zipWithNext().all { (a,b) -> a.number < b.number } &&
            (doc.pages.size + doc.omitted == doc.totalPages) &&
            doc.pages.any { it.text.isNotBlank() && it.text.length <= 32000 && BuilderCore.passages(listOf(it)).size in 1..64 }
    }

    private fun imageName(number: Int) = "media/page-$number.png"
    private fun textHash(doc: BuilderCore.Document): String {
        val hash = java.security.MessageDigest.getInstance("SHA-256")
        for (page in doc.pages) hash.update(BuilderReview.render(listOf(page)).toByteArray())
        return hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    fun prepare(workspace: File, title: String, render: (Int) -> ByteArray, prompt: String = ""): List<File> =
        preparePages(workspace, title, { render(it.number) }, prompt, split = true)

    fun preparePages(workspace: File, title: String, render: (BuilderCore.Page) -> ByteArray, prompt: String, split: Boolean = false, allPages: Boolean = false): List<File> {
        val review = File(workspace, "review")
        val docs = BuilderReview.read(review, privateManual = true).documents
        require(jobId.matches(workspace.name) && eligible(docs, false))
        val doc = docs.single()
        val rows = JSONArray()
        val hashes = JSONArray()
        val batch = UUID.randomUUID().toString()
        var bytes = 0L
        val available = review.usableSpace
        File(review, "media").mkdir()
        val selected = if (split && doc.totalPages <= MobileBatches.LEGACY_PAGES) doc.pages else ManualSheets.choose(doc, allPages)
        require(selected.size + 5 <= com.dataeater.app.data.DatabaseLimits.MAX_ENTRIES) { "Too many ZIP members for safe import." }
        for (page in selected) {
            BuilderCore.checkpoint()
            val png = render(page)
            IllustratedPacks.pngDimensions(png)
            bytes += png.size
            require(bytes * 3 + 16L * 1024 * 1024 < available) {
                "Insufficient free space for page images, review ZIP and saved copy. Free storage and try again."
            }
            val hash = BuilderCore.sha(png)
            hashes.put(hash)
            val path = imageName(page.number)
            File(review, path).writeBytes(png)
            rows.put(JSONObject().put("page", page.number).put("image", path).put("image_id", hash.take(16))
                .put("inspected", false).put("section_path", JSONArray()).put("description", "")
                .put("search_terms", JSONArray()).put("uncertainty", "")
                .put("drawing_labels", JSONArray()).put("legend_rows", JSONArray()))
        }
        val template = JSONObject().put("format", FORMAT).put("version", 1)
            .put("job", workspace.name).put("batch", batch).put("pages", rows)

        // Kept outside the ZIP. A returned template cannot create its own trusted workspace.
        val local = JSONObject().put("title", title).put("batch", batch).put("images", hashes)
            .put("source", doc.fingerprint).put("text", textHash(doc))
            .put("manifest", BuilderReview.fingerprint(File(review, "review.json")))
        local.put("selected", JSONArray(selected.map { it.number }))
        val parts = if (split && selected.size == doc.totalPages && doc.totalPages in (MobileBatches.SIZE+1)..MobileBatches.LEGACY_PAGES) {
            require(prompt.isNotBlank())
            local.remove("batch")
            local.put("batches", MobileBatches.plan(doc.totalPages))
            MobileBatches.export(workspace, doc, template, local, prompt)
        } else {
            File(review, TEMPLATE).writeText(template.toString(2))
            emptyList()
        }
        File(workspace, LOCAL).writeText(local.toString())
        return parts
    }

    fun readReply(archive: File): JSONObject? = ZipFile(archive).use { zip ->
        require(zip.getEntry(TEMPLATE) == null) { "This is the outgoing ZIP. Choose the AI's ZIP containing only reply.json." }
        val entry = zip.getEntry(REPLY) ?: return null
        require(zip.size() == 1 && entry.name == REPLY && entry.method in listOf(0, 8) &&
            archive.length() <= MAX_REPLY + 8192 && entry.size in 1..MAX_REPLY) {
            "The reply ZIP must contain only reply.json (up to 8 MiB)."
        }
        val raw = zip.getInputStream(entry).use { BuilderCore.bounded(it, MAX_REPLY) }
        val text = DatabaseReader.decodeText(raw).trim()
        JsonSafety.check(text, JsonSafety.ILLUSTRATED_STRUCTURE)
        require(text.startsWith("{") && text.endsWith("}")) { "Invalid reply JSON." }
        JSONObject(text)
    }

    private fun JSONObject.exact(vararg names: String) {
        require(keys().asSequence().toSet() == names.toSet()) { "Unexpected or missing fields in the AI reply." }
    }

    private fun label(value: Any?, max: Int, optional: Boolean = false): String {
        require(value is String && value.length <= max && (optional || value.isNotBlank()) &&
            value.none { it.isISOControl() }) { "Invalid or missing text in the AI reply." }
        return value.trim()
    }

    private fun strings(array: JSONArray, count: IntRange, limit: Int): List<String> {
        require(array.length() in count) { "Check the number of headings or search terms." }
        return (0 until array.length()).map { label(array.opt(it), limit) }
    }

    data class Outcome(val count: Int, val notes: List<String> = emptyList(), val waiting: String? = null, val components: Int = 0)
    private data class Annotation(val headings: List<String>, val terms: List<String>, val description: String, val note: String)

    private fun annotation(row: JSONObject, n: Int, hash: String): Annotation {
        row.exact("page", "image", "image_id", "inspected", "section_path", "description", "search_terms", "uncertainty",
            *listOf("drawing_labels", "legend_rows").filter(row::has).toTypedArray())
        DiagramLinks.hints(row)
        require(row.opt("page") == n && row.opt("image") == imageName(n) && row.opt("image_id") == hash.take(16)) {
            "Wrong page or image at page $n. Keep the template order and identifiers."
        }
        require(row.opt("inspected") == true) { "Page $n was not inspected." }
        return Annotation(strings(row.getJSONArray("section_path"), 1..8, 160),
            strings(row.getJSONArray("search_terms"), 0..10, 64),
            label(row.opt("description"), 1200), label(row.opt("uncertainty"), 300, true))
    }

    /** Make the existing illustrated preparation locally, then use its normal validator and compiler. */
    fun assemble(reply: JSONObject, workspaces: File, output: File): Outcome {
        BuilderCore.checkpoint()
        reply.exact("format", "version", "job", "batch", "pages")
        val job = reply.opt("job") as? String ?: error("Missing review ID.")
        require(reply.opt("format") == FORMAT && reply.opt("version") == 1 && jobId.matches(job)) { "Invalid review ID or format." }
        val workspace = BuilderReview.safe(workspaces, job)
        val local = File(workspace, LOCAL)
        require(local.isFile) { "Original review missing. Import on the phone that prepared this ZIP." }
        val saved = JSONObject(local.readText())

        val review = File(workspace, "review")
        require(BuilderReview.fingerprint(File(review, "review.json")) == saved.getString("manifest")) { "Local review changed. Export again." }
        val doc = BuilderReview.read(review, privateManual = true).documents.single()
        require(doc.fingerprint == saved.getString("source") && textHash(doc) == saved.getString("text")) { "Local text changed. Export again." }
        val hashes = saved.getJSONArray("images")
        val records = if (saved.has("batches")) {
            MobileBatches.accept(workspace, saved, reply) { row, n ->
                val hash = hashes.getString(n - 1)
                val entry = annotation(row, n, hash)
                // Reserve space for coordinates, source metadata and up to 64 passage IDs.
                val figureFields = JSONObject(row.toString()).apply { remove("drawing_labels"); remove("legend_rows") }
                val bytes = figureFields.toString().toByteArray().size + JSONObject.quote(entry.headings.last()).toByteArray().size
                require(bytes + 1100 <= (IllustratedPacks.INDEX_LIMIT - 128) / doc.totalPages) {
                    "Shorten the headings, description or search terms for page $n and return this part again."
                }
                require(BuilderReview.fingerprint(File(review, imageName(n))) == hash) {
                    "Local image changed on page $n. Export again."
                }
            } ?: return Outcome(doc.totalPages, waiting = "${saved.getString("title")} · ${MobileBatches.pending(workspace)}")
        } else {
            require(reply.opt("batch") == saved.getString("batch")) { "This reply belongs to a different export." }
            reply.getJSONArray("pages")
        }
        val selection = saved.optJSONArray("selected")
        val numbers = (0 until hashes.length()).map { selection?.getInt(it) ?: (it + 1) }
        require(numbers.size in 1..com.dataeater.app.data.DatabaseLimits.MAX_ENTRIES && numbers == numbers.distinct().sorted() &&
            doc.pages.mapTo(hashSetOf()) { it.number }.containsAll(numbers))
        val indices = numbers.withIndex().associate { it.value to it.index }
        require(records.length() == numbers.size) { "Return every page exactly once." }
        val sourceHash = "sha256:" + doc.fingerprint
        val figures = JSONArray()
        val pages = JSONArray()
        val chunks = JSONArray()
        val assets = JSONObject()
        val index = JSONObject()
        val issues = mutableListOf<String>()
        val passages = BuilderCore.passages(doc.pages).groupBy { it.page }
        for (page in doc.pages) {
            BuilderCore.checkpoint()
            val n = page.number
            val i = indices[n]
            val row = i?.let { records.getJSONObject(it) }
            val annotation = i?.let { annotation(requireNotNull(row), n, hashes.getString(it)) }
            val ids = JSONArray()
            for (passage in passages.getValue(n)) {
                val id = "c${chunks.length() + 1}"
                ids.put(id)
                chunks.put(JSONObject().put("id", id).put("source_id", "s1").put("page", n)
                    .put("section", passage.section).put("search_context", annotation?.headings?.joinToString(" > ") ?: passage.context)
                    .put("text", passage.text))
            }
            if (i == null || annotation == null) {
                val heading = page.context.substringAfterLast(" > ").take(80).ifBlank { "PDF $n" }
                val excerpt = page.text.trim().lineSequence().first().take(100)
                pages.put(JSONObject().put("source_id", "s1").put("source_sha256", sourceHash)
                    .put("page", n).put("printed_page", "PDF $n").put("section_path", JSONArray().put(heading))
                    .put("description", excerpt).put("passage_ids", ids).put("figure_ids", JSONArray()))
                continue
            }
            val (headings, terms, description, note) = annotation
            val path = imageName(n)
            val png = File(review, path).inputStream().use { BuilderCore.bounded(it, IllustratedPacks.IMAGE_LIMIT) }
            require(BuilderCore.sha(png) == hashes.getString(i)) { "Local image changed on page $n. Export again." }
            val (w, h) = IllustratedPacks.pngDimensions(png)
            if (note.isNotEmpty()) issues.add("Page $n · $note")
            val figure = "page-$n"
            fun linked() = JSONObject().put("source_id", "s1").put("source_sha256", sourceHash)
                .put("page", n).put("printed_page", "PDF $n").put("section_path", JSONArray(headings)).put("passage_ids", ids)
            pages.put(linked().put("description", description).put("figure_ids", JSONArray().put(figure)))
            figures.put(linked().put("id", figure).put("caption", headings.last()).put("applicability", "")
                .put("description", (listOf(description) + terms).joinToString(" · "))
                .put("asset", path).put("full_page_asset", path).put("rotation", 0)
                .put("page_size", JSONArray(listOf(w, h))).put("crop", JSONArray(listOf(0, 0, w, h))))
            assets.put(path, path)
            index.put(path, JSONObject().put("bytes", png.size).put("sha256", "sha256:" + hashes.getString(i)))
        }
        val title = saved.getString("title")
        val hierarchy = try {
            BuilderHierarchy.fromPassages("s1", doc.title, doc.totalPages, chunks, "heading")
        } catch (_: BuilderHierarchy.CapacityException) {
            issues.add("Detailed navigation was too large. Page text, headings and images are still searchable.")
            null
        }
        val components = if (hierarchy != null) DiagramLinks.apply(records, chunks, hierarchy) else 0
        val source = JSONObject().put("id", "s1").put("title", doc.title.take(500).ifBlank { title.take(500) })
            .put("pages", doc.totalPages).put("sha256", sourceHash).put("year", 0).put("publisher", "")
        if (hierarchy != null) source.put("hierarchy", hierarchy)
        val manifest = JSONObject().put("name", title).put("database_id", BuilderCore.id(title))
            .put("license", "unknown").put("encryption", "none")
        val recipe = JSONObject().put("format", "dataeater-illustrated-recipe").put("version", 1)
            .put("manifest", manifest).put("sources", JSONArray().put(source)).put("chunks", chunks)
            .put("pages", pages).put("figures", figures).put("assets", assets)
        val recipeBytes = recipe.toString().toByteArray()
        require(recipeBytes.size <= IllustratedPreparation.RECIPE_LIMIT) { "The searchable index is too large. Shorten descriptions or split the text." }
        index.put("recipe.json", JSONObject().put("bytes", recipeBytes.size).put("sha256", "sha256:" + BuilderCore.sha(recipeBytes)))
        val header = JSONObject().put("format", "dataeater-illustrated-preparation").put("version", 1).put("files", index)
        require(!output.exists()) { "Choose a new preparation file." }
        MediaArchive.write(output, linkedMapOf("preparation.json" to header.toString().toByteArray(), "recipe.json" to recipeBytes),
            assets.keys().asSequence().toSet(), index) { name ->
            File(review, name).inputStream().use { BuilderCore.bounded(it, IllustratedPacks.IMAGE_LIMIT) }
        }
        return Outcome(numbers.size, issues, components = components)
    }
}
