package com.dataeater.app.builder

import com.dataeater.app.data.DatabaseIntegrity
import com.dataeater.app.data.DatabaseLimits
import com.dataeater.app.data.DatabaseReader
import com.dataeater.app.data.IllustratedPacks
import com.dataeater.app.data.JsonSafety
import com.dataeater.app.model.SourceDiagram
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipFile

/** Compiles checked data, never pack code or AI instructions. The v2 reader validates the result. */
object IllustratedPreparation {
    const val RECIPE_LIMIT = 16L * 1024 * 1024
    fun build(input: File, output: File): String {
        require(input.isFile && input.length() <= IllustratedPacks.ARCHIVE_LIMIT) { "Preparation ZIP is missing or too large." }
        require(output.extension == "dataeater" && !output.exists() && input.canonicalFile != output.canonicalFile) { "Choose a new .dataeater output." }
        return ZipFile(input).use { zip ->
            require(zip.size() in 3..DatabaseLimits.MAX_ENTRIES) { "Invalid preparation entry count." }
            val names = linkedSetOf<String>()
            val entries = zip.entries()
            var expanded = 0L
            while (entries.hasMoreElements()) {
                BuilderCore.checkpoint()
                val entry = entries.nextElement()
                require(names.add(entry.name) && !entry.isDirectory && entry.method in listOf(0, 8)) { "Invalid preparation ZIP entries." }
                require(if (names.size == 1) entry.name == "preparation.json" else entry.name == "recipe.json" || SourceDiagram.ASSET.matches(entry.name)) { "Unexpected preparation entry." }
                val limit = when (entry.name) {
                    "preparation.json" -> IllustratedPacks.INDEX_LIMIT
                    "recipe.json" -> RECIPE_LIMIT
                    else -> IllustratedPacks.IMAGE_LIMIT
                }
                require(entry.size in 1..limit) { "Invalid preparation member size." }
                expanded += entry.size
                require(expanded <= IllustratedPacks.scanBudget(input.length())) { "Excessive ZIP expansion." }
            }
            fun read(name: String): ByteArray {
                val entry = requireNotNull(zip.getEntry(name))
                return zip.getInputStream(entry).use { BuilderCore.bounded(it, entry.size) }
            }
            fun json(bytes: ByteArray): JSONObject {
                val text = DatabaseReader.decodeText(bytes)
                JsonSafety.check(text, JsonSafety.ILLUSTRATED_STRUCTURE)
                return JSONObject(text)
            }
            val header = json(read("preparation.json"))
            require(header.opt("format") == "dataeater-illustrated-preparation" && header.opt("version") == 1) { "Choose a checked illustrated preparation ZIP." }
            val fingerprints = header.getJSONObject("files")
            names.remove("preparation.json")
            require(fingerprints.keys().asSequence().toSet() == names && names.remove("recipe.json")) { "Incomplete preparation ZIP." }
            val recipe = json(read("recipe.json").also { DatabaseIntegrity.verifyMember(fingerprints, "recipe.json", it) })
            compile(recipe, output, names, fingerprints, ::read)
        }
    }

    private fun compile(recipe: JSONObject, output: File, images: Set<String>,
                        fingerprints: JSONObject, read: (String) -> ByteArray): String {
        require(recipe.opt("format") == "dataeater-illustrated-recipe" && recipe.opt("version") == 1) { "Unsupported illustrated recipe." }
        fun fields(obj: JSONObject, allowed: Set<String>) {
            require(obj.keys().asSequence().all { it in allowed }) { "Unsupported recipe fields. Do not include key records or local paths." }
        }
        fields(recipe, setOf("format", "version", "manifest", "sources", "chunks", "figures", "pages", "assets"))
        fields(recipe.getJSONObject("manifest"), setOf("database_id", "name", "description", "language", "license", "creator", "contact", "publisher", "preparation", "created_utc", "builder_version", "encryption"))
        val recordFields = mapOf(
            "sources" to setOf("id", "title", "publisher", "year", "sha256", "pages", "language", "license", "hierarchy"),
            "chunks" to setOf("id", "source_id", "page", "page_end", "section", "text", "search_context"),
            "figures" to setOf("id", "source_id", "source_sha256", "page", "printed_page", "caption", "description", "applicability", "section_path", "page_size", "crop", "rotation", "asset", "full_page_asset", "passage_ids"),
            "pages" to setOf("source_id", "source_sha256", "page", "printed_page", "section_path", "description", "passage_ids", "figure_ids"),
        )
        recordFields.forEach { (name, allowed) -> if (recipe.has(name)) {
            val records = recipe.getJSONArray(name)
            for (i in 0 until records.length()) fields(records.getJSONObject(i), allowed)
        } }
        val assets = recipe.getJSONObject("assets")
        require(assets.keys().asSequence().toSet() == images && images.all { assets.opt(it) == it }) { "Use safe relative media paths." }
        val manifest = JSONObject(recipe.getJSONObject("manifest").toString())
        require(manifest.optString("encryption", "none") == "none") { "Illustrated encryption is not supported. No database was created." }
        val sources = recipe.getJSONArray("sources"); val chunks = recipe.getJSONArray("chunks")
        val compiled = linkedMapOf(
            "sources.json" to sources.toString().toByteArray(),
            "chunks.jsonl" to (0 until chunks.length()).joinToString("\n", postfix = "\n") { chunks.getJSONObject(it).toString() }.toByteArray(),
            "figures.json" to JSONObject().put("version", 1).put("figures", recipe.getJSONArray("figures")).toString().toByteArray(),
        )
        if (recipe.has("pages")) compiled["pages.json"] = JSONObject().put("version", 1).put("pages", recipe.getJSONArray("pages")).toString().toByteArray()
        val files = JSONObject()
        compiled.forEach { (name, bytes) -> files.put(name, JSONObject().put("bytes", bytes.size).put("sha256", "sha256:" + BuilderCore.sha(bytes))) }
        for (name in images) {
            val item = fingerprints.getJSONObject(name)
            files.put(name, JSONObject().put("bytes", item.get("bytes")).put("sha256", item.get("sha256")))
        }
        manifest.put("format", "dataeater").put("format_version", 2).put("encryption", "none")
            .put("counts", JSONObject().put("documents", sources.length()).put("chunks", chunks.length())).put("files", files)
        val stage = File.createTempFile(".illustrated-", ".dataeater", output.parentFile)
        try {
            MediaArchive.write(stage, linkedMapOf("manifest.json" to manifest.toString().toByteArray()).apply { putAll(compiled) }, images, files, read)
            val checked = DatabaseReader.openFile(stage); BuilderCore.checkpoint()
            require(!output.exists()) { "The destination already exists." }
            Files.move(stage.toPath(), output.toPath(), StandardCopyOption.ATOMIC_MOVE)
            val figures = checked.chunks.flatMap { it.diagrams }.map { it.figureId }.distinct().size
            return "Created illustrated pack: ${checked.sources.size} documents, ${checked.chunks.size} passages, $figures diagrams. File integrity checked; source accuracy requires review."
        } finally { stage.delete() }
    }
}
