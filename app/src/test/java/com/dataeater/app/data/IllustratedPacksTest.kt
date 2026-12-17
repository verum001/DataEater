package com.dataeater.app.data

import com.dataeater.app.builder.BuilderCrypto
import com.dataeater.app.chat.*
import com.dataeater.app.engine.RagEngine
import com.dataeater.app.model.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class IllustratedPacksTest {
    @get:Rule val temp = TemporaryFolder()
    private val png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+a0VEAAAAASUVORK5CYII=")
    @Test fun highResolutionHeaderStillEnforcesPixelAndEdgeLimits() {
        fun header(w: Int, h: Int) = png.copyOf().also {
            java.nio.ByteBuffer.wrap(it).putInt(16, w).putInt(20, h)
        }
        assertEquals(8192 to 5789, IllustratedPacks.pngDimensions(header(8192, 5789)))
        assertThrows(IllegalArgumentException::class.java) { IllustratedPacks.pngDimensions(header(8192,6000)) }
        assertThrows(IllegalArgumentException::class.java) { IllustratedPacks.pngDimensions(header(8193,10)) }
    }

    private fun figure() = JSONObject().put("id", "diagram1").put("source_id", "s").put("source_sha256", "sha256:" + "a".repeat(64))
        .put("page", 1).put("printed_page", "Section E, 1-1").put("caption", "Invented pump layout").put("applicability", "Invented model PX only")
        .put("asset", "media/diagram.png").put("full_page_asset", "media/diagram.png")
        .put("page_size", JSONArray(listOf(100, 100))).put("crop", JSONArray(listOf(0, 0, 100, 100))).put("rotation", 0)
        .put("section_path", JSONArray(listOf("Electrics", "Pump"))).put("passage_ids", JSONArray(listOf("c")))
    private fun packageFile(name: String = "sample.dataeater", change: (JSONObject, MutableMap<String, ByteArray>) -> Unit = { _, _ -> }): File {
        val source = JSONObject().put("id", "s").put("title", "Invented manual").put("sha256", "sha256:" + "a".repeat(64)).put("pages", 2)
        val chunks = JSONObject().put("id", "c").put("source_id", "s").put("page", 1).put("section", "Pump location").put("text", "The invented pump fuse is in the left console. Stop the machine first.")
        val data = linkedMapOf("sources.json" to JSONArray().put(source).toString().toByteArray(), "chunks.jsonl" to chunks.toString().toByteArray(),
            "figures.json" to JSONObject().put("version", 1).put("figures", JSONArray().put(figure())).toString().toByteArray(), "media/diagram.png" to png.copyOf())
        val manifest = JSONObject().put("format", "dataeater").put("format_version", 2).put("database_id", "invented").put("name", "Invented")
            .put("encryption", "none").put("counts", JSONObject().put("documents", 1).put("chunks", 1))
        change(manifest, data)
        if (!manifest.has("files")) manifest.put("files", JSONObject().apply { data.forEach { (key, bytes) -> put(key, JSONObject().put("sha256", "sha256:" + IllustratedPacks.sha256(bytes)).put("bytes", bytes.size)) } })
        val file = File(temp.newFolder(), name)
        ZipOutputStream(file.outputStream()).use { z -> (linkedMapOf("manifest.json" to manifest.toString().toByteArray()) + data).forEach { (key, bytes) -> z.putNextEntry(ZipEntry(key)); z.write(bytes); z.closeEntry() } }
        return file
    }
    private fun alterFigure(data: MutableMap<String, ByteArray>, edit: (JSONObject) -> Unit) {
        val index = JSONObject(data.getValue("figures.json").toString(Charsets.UTF_8)); edit(index.getJSONArray("figures").getJSONObject(0)); data["figures.json"] = index.toString().toByteArray()
    }
    private fun refused(operation: () -> Unit) { try { operation(); fail("Expected unsafe pack to be rejected") } catch (e: Exception) { assertTrue(e.message.orEmpty().isNotBlank()) } }

    @Test fun v2BindsOriginalSourcePageAndVerifiedImage() {
        val f = packageFile(); val db = DatabaseReader.openFile(f); val ref = db.chunks.single().diagrams.single()
        assertEquals(2, db.manifest.formatVersion); assertEquals(1, ref.page); assertEquals("s", ref.sourceId)
        assertEquals(IllustratedPacks.fileHash(f), ref.packSha256); assertArrayEquals(png, IllustratedPacks.image(f, ref, false)); assertArrayEquals(png, IllustratedPacks.image(f, ref, true))
    }
    @Test fun presentationRoleDoesNotWeakenCanonicalImageVerification() {
        val f=packageFile();val ref=DatabaseReader.openFile(f).chunks.single().diagrams.single().copy(role="support")
        assertArrayEquals(png,IllustratedPacks.image(f,ref,false))
        refused { IllustratedPacks.image(f,ref.copy(caption="Forged title"),false) }
        refused { IllustratedPacks.image(f,ref.copy(figureId="other"),false) }
    }
    @Test fun importStagingFilenameDoesNotPreventValidation() { assertEquals(1, DatabaseReader.openFile(packageFile(".download.part")).chunks.single().diagrams.size) }
    @Test fun oldPlainPacksRemainReadableAndUnsupportedFutureVersionsFail() {
        val f = packageFile { manifest, data -> manifest.put("format_version", 1); data.remove("figures.json"); data.remove("media/diagram.png") }
        assertTrue(DatabaseReader.openFile(f).chunks.single().diagrams.isEmpty())
        refused { DatabaseReader.openFile(packageFile { m, _ -> m.put("format_version", 3) }) }
    }
    @Test fun encryptedIllustratedPacksFailClosed() { refused { DatabaseReader.openFile(packageFile { m, _ -> m.put("encryption", "aes-256-gcm") }) } }
    @Test fun encryptionCannotSilentlyDiscardDiagrams() {
        val f = packageFile(); val target = File(f.parentFile, "locked.dataeater"); val key = BuilderCrypto.createKey()
        refused { BuilderCrypto.encrypt(f, target, "", "", key.getString("public_key")) }; assertFalse(target.exists())
    }
    @Test fun damagedImageHashIsRejectedEvenWithReadableText() {
        refused { DatabaseReader.openFile(packageFile { m, data -> m.put("files", JSONObject().apply { data.forEach { (k, b) -> put(k, JSONObject().put("sha256", "sha256:" + "b".repeat(64)).put("bytes", b.size)) } }) }) }
    }
    @Test fun sourceFingerprintAndPageOwnershipAreStrict() {
        for (field in listOf("source_sha256", "page", "source_id")) refused { DatabaseReader.openFile(packageFile { _, d -> alterFigure(d) { it.put(field, when (field) { "page" -> 2; "source_id" -> "other"; else -> "sha256:" + "b".repeat(64) }) } }) }
    }
    @Test fun passagePagesCannotBeCoercedOrLieOutsideTheOriginalSource() {
        for (page in listOf<Any>("1", 1.5, 0, 3)) refused {
            DatabaseReader.openFile(packageFile { _, data ->
                val chunk = JSONObject(data.getValue("chunks.jsonl").toString(Charsets.UTF_8)).put("page", page)
                data["chunks.jsonl"] = chunk.toString().toByteArray()
            })
        }
    }
    @Test fun missingPassagePageIsNotTreatedAsFirstPhysicalPage() {
        refused { DatabaseReader.openFile(packageFile { _, data ->
            val chunk = JSONObject(data.getValue("chunks.jsonl").toString(Charsets.UTF_8))
            chunk.remove("page")
            data["chunks.jsonl"] = chunk.toString().toByteArray()
        }) }
    }
    @Test fun unknownPassagesAndDuplicateFigureIdsAreRejected() {
        refused { DatabaseReader.openFile(packageFile { _, d -> alterFigure(d) { it.put("passage_ids", JSONArray(listOf("missing"))) } }) }
        refused { DatabaseReader.openFile(packageFile { _, d -> val j = JSONObject(d.getValue("figures.json").toString(Charsets.UTF_8)); j.getJSONArray("figures").put(figure()); d["figures.json"] = j.toString().toByteArray() }) }
    }
    @Test fun pathsOrExternalUrlsNeverBecomeImageSources() {
        for (path in listOf("../diagram.png", "media/../diagram.png", "/sdcard/secret.png", "https://example.com/image.png")) refused { DatabaseReader.openFile(packageFile { _, d -> alterFigure(d) { it.put("asset", path) } }) }
    }
    @Test fun unreferencedOrUnexpectedFilesAreRejected() {
        for (path in listOf("media/unused.png", "payload.enc", "../hidden")) refused { DatabaseReader.openFile(packageFile { _, d -> d[path] = png }) }
    }
    @Test fun imageDimensionBombsAreRejectedBeforeBitmapDecoding() {
        refused { DatabaseReader.openFile(packageFile { _, d -> val b = png.copyOf(); java.nio.ByteBuffer.wrap(b, 16, 8).putInt(8000).putInt(8000); d["media/diagram.png"] = b }) }
    }
    @Test fun invalidGeometryAndTooLargeIndexesAreRejected() {
        refused { DatabaseReader.openFile(packageFile { _, d -> alterFigure(d) { it.put("crop", JSONArray(listOf(0, 0, 101, 100))) } }) }
        refused { DatabaseReader.openFile(packageFile { _, d -> d["figures.json"] = ByteArray(IllustratedPacks.INDEX_LIMIT.toInt() + 1) }) }
    }
    @Test fun changedPackCannotSubstituteImageInSavedChat() {
        val f = packageFile(); val ref = DatabaseReader.openFile(f).chunks.single().diagrams.single()
        f.appendText("changed"); refused { IllustratedPacks.image(f, ref, false) }
    }
    @Test fun collectionReferencesRemainBoundToTheirOwnPack() {
        val a = DatabaseReader.openFile(packageFile("a.dataeater")); val b = DatabaseReader.openFile(packageFile("b.dataeater") { m, _ -> m.put("database_id", "second") })
        val all = DatabaseCollection.combine(listOf(a, b)); val refs = all.chunks.flatMap { it.diagrams }
        assertEquals(2, refs.map { it.identity }.toSet().size); assertEquals(setOf("a.dataeater", "b.dataeater"), refs.map { it.packName }.toSet())
    }
    @Test fun chatRoundTripPreservesReferencesAndOldSessionsRemainReadable() {
        val ref = DatabaseReader.openFile(packageFile()).chunks.single().diagrams.single()
        val message = ChatMessage("m", false, "See the source diagram.", diagrams = listOf(ref))
        assertEquals(listOf(ref), SessionCodec.decodeSession(SessionCodec.encodeSession(Session("s", "Saved", listOf(message))))!!.messages.single().diagrams)
        assertTrue(SessionCodec.decodeSession("""{"version":1,"id":"old","messages":[{"text":"old"}]}""")!!.messages.single().diagrams.isEmpty())
        assertTrue(SourceDiagramCodec.decode(SourceDiagramCodec.encode(listOf(ref.copy(asset = "../secret")))).isEmpty())
    }
    @Test fun responderAttachesOnlyDiagramsFromFittedReferenceText() {
        val db = DatabaseReader.openFile(packageFile()); val engine = RagEngine(db.chunks, db.sources)
        val decision = ChatResponder(engine, "Test").decide("pump fuse", emptyList(), true, true) as ChatResponder.Decision.FromDatabase
        assertEquals(db.chunks.single().diagrams, decision.diagrams)
        assertTrue(ChatResponder(engine, "Test", inputBudget = 80).decide("pump", emptyList(), true, true) is ChatResponder.Decision.NoModel)
        assertTrue(ChatResponder(engine, "Test").decide("pump", emptyList(), false, true) is ChatResponder.Decision.WithoutDatabase)
    }
    private fun addPageIndex(data: MutableMap<String, ByteArray>): JSONObject {
        alterFigure(data) { it.put("description", "Fuse grid: columns P and Q, numbered rows. Cover casing arrangement.") }
        val page = JSONObject().put("source_id", "s").put("source_sha256", "sha256:" + "a".repeat(64)).put("page", 1)
            .put("printed_page", "Section E, 1-1").put("section_path", JSONArray(listOf("Electrics", "Console")))
            .put("description", "Console electrical supply table and fuse diagram.")
            .put("passage_ids", JSONArray(listOf("c"))).put("figure_ids", JSONArray(listOf("diagram1")))
        data["pages.json"] = JSONObject().put("version", 1).put("pages", JSONArray().put(page)).toString().toByteArray()
        return page
    }
    private fun indexedFile(edit: (JSONObject, MutableMap<String, ByteArray>) -> Unit = { _, _ -> }): File = packageFile { _, data ->
        val page = addPageIndex(data); edit(page, data)
        // Tests may replace the whole page index to exercise its byte limit.
        if (data.getValue("pages.json").size <= IllustratedPages.BYTE_LIMIT)
            data["pages.json"] = JSONObject().put("version", 1).put("pages", JSONArray().put(page)).toString().toByteArray()
    }
    @Test fun pageAndFigureDescriptionsHelpSearchWithoutBecomingAnswerEvidence() {
        val db = DatabaseReader.openFile(indexedFile()); val chunk = db.chunks.single()
        assertEquals(listOf("Electrics", "Console"), chunk.sourcePage!!.sectionPath)
        val rag = RagEngine(db.chunks, db.sources); val result = rag.retrieve("casing arrangement")
        assertEquals(listOf("c"), result.map { it.chunk.id })
        assertFalse(rag.buildPrompt("casing arrangement", result).contains("Cover casing arrangement"))
        assertTrue(chunk.diagrams.single().description.contains("columns P and Q"))
    }
    @Test fun pageIndexRejectsWrongOwnershipMissingLinksAndUnknownFigures() {
        for (field in listOf("source_id", "source_sha256", "page", "printed_page", "passage_ids", "figure_ids")) refused {
            DatabaseReader.openFile(indexedFile { page, _ -> page.put(field, when (field) {
                "page" -> 2; "passage_ids" -> JSONArray(listOf("unknown")); "figure_ids" -> JSONArray()
                "source_sha256" -> "sha256:" + "b".repeat(64); else -> "wrong"
            }) })
        }
    }
    @Test fun pageIndexRejectsCoercedPagesOversizedAncestryAndDuplicateLinks() {
        refused { DatabaseReader.openFile(indexedFile { p, _ -> p.put("page", "1") }) }
        refused { DatabaseReader.openFile(indexedFile { p, _ -> p.put("section_path", JSONArray((1..9).map { "Heading" })) }) }
        refused { DatabaseReader.openFile(indexedFile { p, _ -> p.put("passage_ids", JSONArray(listOf("c", "c"))) }) }
        refused { DatabaseReader.openFile(indexedFile { _, d -> d["pages.json"] = ByteArray(IllustratedPages.BYTE_LIMIT.toInt() + 1) }) }
    }
    @Test fun indexedPagesRequireBoundedDescriptionsForEveryFigure() {
        refused { DatabaseReader.openFile(indexedFile { _, d -> alterFigure(d) { it.remove("description") } }) }
        refused { DatabaseReader.openFile(indexedFile { _, d -> alterFigure(d) { it.put("description", "x".repeat(2001)) } }) }
        val ref = DatabaseReader.openFile(indexedFile()).chunks.single().diagrams.single()
        assertEquals(listOf(ref), SourceDiagramCodec.decode(SourceDiagramCodec.encode(listOf(ref))))
        val old = SourceDiagramCodec.encode(listOf(ref.copy(description = ""))); old.getJSONObject(0).remove("description")
        assertEquals("", SourceDiagramCodec.decode(old).single().description)
    }
    @Test fun collectionNamespacesPageOwnershipAndPreservesOriginalFigureIdentity() {
        val a = DatabaseReader.openFile(indexedFile()); val b = DatabaseReader.openFile(indexedFile())
        val combined = DatabaseCollection.combine(listOf(a, b))
        assertEquals(listOf("0:s", "1:s"), combined.chunks.map { it.sourcePage!!.sourceId })
        assertEquals(listOf("s", "s"), combined.chunks.map { it.diagrams.single().sourceId })
    }

}
