package com.dataeater.app.data

import com.dataeater.app.model.DatabaseManifest
import com.dataeater.app.model.SourceDiagram
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.zip.ZipFile

/** Experimental plain format v2. Original figures are data, never executable pack content. */
object IllustratedPacks {
    const val INDEX_LIMIT = 6L * 1024 * 1024
    const val IMAGE_LIMIT = 4L * 1024 * 1024
    // The existing ZIP directory and per-entry budgets bound maximum useful file size.
    const val ARCHIVE_LIMIT = DatabaseLimits.MAX_ENTRIES * IMAGE_LIMIT + DatabaseLimits.MAX_SCAN_BYTES
    fun scanBudget(length: Long) = minOf(ARCHIVE_LIMIT, DatabaseLimits.MAX_SCAN_BYTES + 2 * length)
    const val MAX_PIXELS = 48_000_000L
    private val requiredTexts = setOf("sources.json", "chunks.jsonl", "figures.json")
    private val texts = requiredTexts + "pages.json"

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it.toInt() and 255) }

    fun fileHash(file: File): String {
        require(file.isFile && file.length() in 1..ARCHIVE_LIMIT) { "Pack is missing or too large." }
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val n = input.read(buffer); if (n < 0) break
                total += n; require(total <= ARCHIVE_LIMIT) { "Pack grew beyond its size limit." }
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    /** Read dimensions before Android allocates a bitmap; no decoder is needed on the JVM. */
    fun pngDimensions(bytes: ByteArray): Pair<Int, Int> {
        require(bytes.size in 33..IMAGE_LIMIT.toInt()) { "Invalid PNG size." }
        require(bytes.copyOfRange(0, 8).contentEquals(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)) &&
            ByteBuffer.wrap(bytes, 8, 4).int == 13 && bytes.copyOfRange(12, 16).contentEquals("IHDR".toByteArray())) { "Only PNG source diagrams are supported." }
        val width = ByteBuffer.wrap(bytes, 16, 4).int; val height = ByteBuffer.wrap(bytes, 20, 4).int
        require(width in 1..8192 && height in 1..8192 && width.toLong() * height <= MAX_PIXELS) { "Source diagram dimensions are too large." }
        return width to height
    }

    internal fun open(file: File, manifestText: String, manifest: DatabaseManifest): DatabaseReader.OpenedDatabase {
        require(manifest.formatVersion == 2 && manifest.encryption == "none") { "Unsupported illustrated pack." }
        // Import/download validation runs on a private .part file before atomic publication.
        val referenceName = file.name.takeIf(SourceDiagram::validPackName) ?: "staged.dataeater"
        require(manifestText.toByteArray().size <= INDEX_LIMIT) { "Illustrated pack manifest is too large." }
        val before = stamp(file)
        val identity = fileHash(file)
        val json = JSONObject(manifestText)
        val fingerprints = json.getJSONObject("files")
        val names = fingerprints.keys().asSequence().toSet()
        require(names.containsAll(requiredTexts) && names.size <= DatabaseLimits.MAX_ENTRIES - 1 &&
            names.all { it in texts || SourceDiagram.ASSET.matches(it) }) { "Unexpected illustrated pack files." }
        val retained = mutableMapOf<String, ByteArray>()
        var total = 0L; var metadata = 0L
        val scan = scanBudget(file.length())
        ZipFile(file).use { zip ->
            require(zip.size() <= DatabaseLimits.MAX_ENTRIES)
            val members = mutableListOf<java.util.zip.ZipEntry>()
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                require(members.size < DatabaseLimits.MAX_ENTRIES) { "Too many illustrated pack entries." }
                members += entries.nextElement()
            }
            require(members.size <= DatabaseLimits.MAX_ENTRIES && members.firstOrNull()?.name == "manifest.json" &&
                members.none { it.isDirectory } && members.map { it.name }.toSet().size == members.size &&
                members.map { it.name }.toSet() == names + "manifest.json") { "Duplicate, missing or unexpected illustrated pack entry." }
            for (entry in members) {
                require(entry.method == 0 || entry.method == 8) { "Unsupported pack compression." }
                val limit = when (entry.name) {
                    "manifest.json", "figures.json" -> INDEX_LIMIT
                    "pages.json" -> IllustratedPages.BYTE_LIMIT
                    in texts -> DatabaseLimits.MAX_ENTRY_BYTES
                    else -> IMAGE_LIMIT
                }
                val isImage = entry.name !in texts && entry.name != "manifest.json"
                val remaining = if (isImage) scan - total else minOf(scan - total, DatabaseLimits.MAX_SCAN_BYTES - metadata)
                require(entry.size in 0..minOf(limit, remaining)) { "Invalid or oversized pack member." }
                val bytes = zip.getInputStream(entry).use {
                    DatabaseReader.readEntryWithLimit(it, entry.name, entry.size, remaining, scan)
                }
                if (!isImage) metadata += bytes.size
                total += bytes.size
                if (entry.name == "manifest.json") {
                    require(DatabaseReader.decodeText(bytes) == manifestText) { "Pack changed while opening." }
                } else {
                    DatabaseIntegrity.verifyMember(fingerprints, entry.name, bytes)
                    if (isImage) pngDimensions(bytes) else retained[entry.name] = bytes
                }
            }
        }
        val sourcesText = DatabaseReader.decodeText(retained.getValue("sources.json"))
        val sources = DatabaseReader.parseSources(sourcesText, illustrated = true)
        val sourceRecords = JSONArray(sourcesText)
        val chunks = DatabaseReader.parseChunks(retained.remove("chunks.jsonl")!!)
        val base = DatabaseReader.validated(DatabaseReader.OpenedDatabase(manifest, chunks, sources, file.name, identity))
        val bySource = sources.associateBy { it.id }; val byChunk = chunks.associateBy { it.id }
        val sourceHashes = mutableMapOf<String, String>(); val sourcePages = mutableMapOf<String, Int>()
        for (i in 0 until sourceRecords.length()) {
            val source = sourceRecords.getJSONObject(i); val id = source.getString("id")
            sourceHashes[id] = (source.opt("sha256") as? String)?.takeIf { SourceDiagram.SHA.matches(it) }
                ?: error("An illustrated source needs its original document SHA-256.")
            sourcePages[id] = (source.opt("pages") as? Int)?.takeIf { it in 1..100_000 } ?: error("Invalid source page count.")
            if (source.has("hierarchy")) require(source.getJSONObject("hierarchy").opt("total_pages") == sourcePages[id]) { "Hierarchy source page count mismatch." }
        }
        // Illustrated source links preserve exact physical page bounds.
        // The shared parser already rejects explicit non-integer page values; a missing
        // page defaults to 0 and fails this illustrated-only positive bounds check.
        for (passage in chunks) {
            require(passage.page in 1..sourcePages.getValue(passage.sourceId) &&
                passage.pageEnd in passage.page..sourcePages.getValue(passage.sourceId)) { "Invalid illustrated passage page." }
        }
        val indexText = DatabaseReader.decodeText(retained.getValue("figures.json")); JsonSafety.check(indexText, JsonSafety.ILLUSTRATED_STRUCTURE)
        val index = JSONObject(indexText); require(index.opt("version") == 1) { "Unsupported figure index." }
        val figures = index.getJSONArray("figures"); require(figures.length() in 1..DatabaseLimits.MAX_PASSAGES) { "Invalid figure count." }
        val ids = mutableSetOf<String>(); val usedAssets = mutableSetOf<String>()
        val links = mutableMapOf<String, MutableList<SourceDiagram>>()
        fun field(j: JSONObject, name: String, min: Int, max: Int): String = (j.opt(name) as? String)
            ?.takeIf { it.length in min..max } ?: error("Invalid figure $name.")
        for (i in 0 until figures.length()) {
            val j = figures.getJSONObject(i)
            val id = field(j, "id", 1, 96); require(SourceDiagram.ID.matches(id) && ids.add(id)) { "Duplicate or invalid figure ID." }
            val sourceId = field(j, "source_id", 1, 256); val source = bySource[sourceId] ?: error("Unknown figure source.")
            val page = j.opt("page") as? Int ?: error("Invalid figure page.")
            require(page in 1..sourcePages.getValue(sourceId) && j.opt("source_sha256") == sourceHashes[sourceId]) { "Figure source fingerprint/page mismatch." }
            val sectionPath = j.getJSONArray("section_path"); require(sectionPath.length() in 1..8)
            for (n in 0 until sectionPath.length()) require(((sectionPath.opt(n) as? String)?.length ?: 0) in 1..160)
            val size = j.getJSONArray("page_size"); val crop = j.getJSONArray("crop")
            require(size.length() == 2 && crop.length() == 4 && j.opt("rotation") in listOf(0, 90, 180, 270)) { "Invalid source geometry." }
            fun number(a: JSONArray, n: Int): Double = (a.opt(n) as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: error("Invalid source coordinate.")
            val w = number(size, 0); val h = number(size, 1); require(w > 0 && h > 0 && w <= 20_000 && h <= 20_000)
            val x0 = number(crop, 0); val y0 = number(crop, 1); val x1 = number(crop, 2); val y1 = number(crop, 3)
            require(x0 >= 0 && y0 >= 0 && x1 > x0 && y1 > y0 && x1 <= w && y1 <= h) { "Figure crop lies outside its source page." }
            val asset = field(j, "asset", 1, 110); val full = field(j, "full_page_asset", 1, 110)
            require(SourceDiagram.ASSET.matches(asset) && SourceDiagram.ASSET.matches(full) && asset in names && full in names) { "Invalid figure asset." }
            usedAssets += asset; usedAssets += full
            val reference = SourceDiagram(referenceName, identity, id, sourceId, sourceHashes.getValue(sourceId), page,
                field(j, "printed_page", 1, 160), field(j, "caption", 1, 500), field(j, "applicability", 0, 1000), source.title,
                asset, fingerprints.getJSONObject(asset).getString("sha256"), full, fingerprints.getJSONObject(full).getString("sha256"),
                if (j.has("description")) field(j, "description", 0, 2000) else "")
            require(reference.valid()) { "Invalid source diagram reference." }
            val passages = j.getJSONArray("passage_ids"); require(passages.length() in 1..64)
            val seen = mutableSetOf<String>()
            for (n in 0 until passages.length()) {
                val passageId = passages.opt(n) as? String ?: error("Invalid figure passage ID.")
                val passage = byChunk[passageId] ?: error("Figure refers to an unknown passage.")
                require(seen.add(passageId) && passage.sourceId == sourceId && passage.page == page) { "Figure/passage source or page mismatch." }
                val refs = links.getOrPut(passageId) { mutableListOf() }; require(refs.size < 4) { "Too many figures for one passage." }; refs += reference
            }
        }
        require(usedAssets == names - texts) { "Unreferenced diagram files." }
        val pageMetadata = retained["pages.json"]?.let { IllustratedPages.read(DatabaseReader.decodeText(it), chunks, sourceHashes, sourcePages, links.values.flatten().distinctBy { d -> d.figureId }) }.orEmpty()
        require(fileHash(file) == identity) { "Pack changed while opening." }
        if (before != null && before == stamp(file) && file.name == referenceName) {
            verified = Verified(before, links.values.asSequence().flatten().toSet())
        }
        return base.copy(chunks = chunks.map { it.copy(diagrams = links[it.id].orEmpty(), sourcePage = pageMetadata[it.id]) })
    }

    // One immutable map of approved references. Never cache pixels or untrusted chat data.
    // Revalidate after a rename, overwrite, metadata change or missing filesystem identity.
    private data class Stamp(val path: String, val attributes: Map<String, Any>)
    private data class Verified(val stamp: Stamp, val references: Set<SourceDiagram>)
    @Volatile private var verified: Verified? = null

    private fun stamp(file: File): Stamp? = try {
        val attributes = java.nio.file.Files.readAttributes(file.toPath(), "unix:dev,ino,size,lastModifiedTime,ctime")
        if (attributes.size == 5) Stamp(file.canonicalPath, attributes) else null
    } catch (_: Exception) { null }

    internal fun hasVerifiedIndex(file: File, reference: SourceDiagram): Boolean {
        val cached = verified ?: return false
        return cached.stamp == stamp(file) && reference in cached.references
    }

    @Synchronized
    private fun approved(file: File, reference: SourceDiagram): Boolean {
        if (hasVerifiedIndex(file, reference)) return true
        val opened = DatabaseReader.openFile(file)
        return opened.contentSha256 == reference.packSha256 && opened.chunks.any { reference in it.diagrams }
    }

    /** Resolve saved references only against the same pack bytes and validated metadata. */
    fun image(file: File, reference: SourceDiagram, fullPage: Boolean): ByteArray {
        require(reference.valid() && file.name == reference.packName) { "Invalid diagram reference." }
        val before = stamp(file)
        require(approved(file, reference.copy(role = "primary"))) { "The source pack has changed. Import the original pack to view this diagram." }
        val name = if (fullPage) reference.fullPageAsset else reference.asset
        val hash = if (fullPage) reference.fullPageSha256 else reference.assetSha256
        val bytes = ZipFile(file).use { zip -> zip.getInputStream(zip.getEntry(name) ?: error("Missing diagram.")).use {
            DatabaseReader.readEntryWithLimit(it, name, IMAGE_LIMIT)
        } }
        require("sha256:" + sha256(bytes) == hash) { "Source diagram fingerprint mismatch." }; pngDimensions(bytes)
        require(before == null || before == stamp(file)) { "Pack changed while reading a diagram." }
        return bytes
    }
}
