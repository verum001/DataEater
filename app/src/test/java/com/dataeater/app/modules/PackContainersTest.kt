package com.dataeater.app.modules

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PackContainersTest {
    private val sample = File("src/main/assets/packs/downld_sorter.dataeater")
    private fun definition() = JSONObject(File("../examples/packs/downld_sorter/pack.json").readText())
    private fun rejects(block: () -> Unit) {
        try { block(); fail("Unsafe pack accepted") }
        catch (_: IllegalArgumentException) { } catch (_: IllegalStateException) { }
        catch (_: com.dataeater.app.data.DatabaseReader.DataEaterException) { }
    }
    private fun archive(raw: ByteArray, change: (JSONObject) -> Unit = {}, extra: Boolean = false): File {
        val manifest = JSONObject().put("format", "dataeater").put("format_version", 1).put("pack_type", "action")
            .put("pack_id", "dataeater.download-folder-sorter").put("name", "Downloads Sorter").put("encryption", "none")
            .put("files", JSONObject().put("pack.json", JSONObject().put("sha256", "sha256:" + Modules.digest(String(raw, Charsets.UTF_8)))))
        change(manifest)
        return Files.createTempFile("pack-container-test", ".dataeater").toFile().also { file ->
            ZipOutputStream(file.outputStream()).use { zip ->
                listOf("manifest.json" to manifest.toString().toByteArray(), "pack.json" to raw).forEach { (name, bytes) ->
                    zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry()
                }
                if (extra) { zip.putNextEntry(ZipEntry("evil.json")); zip.write("{}".toByteArray()); zip.closeEntry() }
            }
        }
    }
    @Test fun pythonBuiltPackOpensWithMappedStartCardAndTools() {
        assertTrue(PackContainers.isAction(sample))
        val m = PackContainers.read(sample)
        assertEquals("File sorter", m.name); assertEquals(Modules.Kind.ACTION, m.kind)
        assertTrue(m.canRead && m.canName && m.canPlan)
        assertEquals("Start", m.ui!!.start.buttons.first().label)
        assertEquals("/folder", m.ui.start.buttons.first().command)
    }
    @Test fun sameEnvelopeSupportsCombinedAndDocumentReferenceDefinitionsWithoutUiTypeSections() {
        val combined=definition().put("database","synthetic.dataeater")
        val documents=JSONObject(combined.toString()).apply{remove("action_pack");remove("chat_ui")}
        for((raw,kind) in listOf(combined to Modules.Kind.HYBRID,documents to Modules.Kind.KNOWLEDGE)) {
            val file=archive(raw.toString().toByteArray(),{it.put("name","File sorter")})
            try{val pack=PackContainers.read(file);assertEquals(kind,pack.kind);assertEquals("synthetic.dataeater",pack.database)}finally{file.delete()}
        }
    }
    @Test fun privateImportRetainsContainerAndContentFingerprint() {
        val dir = Files.createTempDirectory("pack-store-test").toFile()
        try {
            val store = ModuleStore(dir); val m = sample.inputStream().use(store::install)
            assertEquals(m, store.find(m.fingerprint)); assertEquals(listOf(m), store.all())
            assertArrayEquals(sample.readBytes(), dir.listFiles()!!.single().readBytes())
            store.remove(m.fingerprint); assertTrue(store.all().isEmpty())
        } finally { dir.deleteRecursively() }
    }
    @Test fun corruptHashAndMismatchedIdentityAreRejected() {
        val raw = definition().toString().toByteArray()
        listOf<(JSONObject) -> Unit>({ it.getJSONObject("files").getJSONObject("pack.json").put("sha256", "sha256:" + "0".repeat(64)) },
            { it.put("pack_id", "other.pack") }, { it.put("name", "Other pack") }, { it.put("encryption", "aes-256-gcm") }).forEach { change ->
            val file = archive(raw, change); try { rejects { PackContainers.read(file) } } finally { file.delete() }
        }
    }
    @Test fun unknownAndDuplicateZipEntriesAreRejected() {
        val file = archive(definition().toString().toByteArray(), extra = true)
        try {
            rejects { PackContainers.read(file) }
            val duplicate = String(file.readBytes(), Charsets.ISO_8859_1).replace("evil.json", "pack.json").toByteArray(Charsets.ISO_8859_1)
            file.writeBytes(duplicate); rejects { PackContainers.read(file) }
        } finally { file.delete() }
    }
    @Test fun compressedOversizedPayloadIsRejectedDuringReading() {
        val file = archive(ByteArray(32769) { ' '.code.toByte() })
        try { assertTrue(file.length() < 32768); rejects { PackContainers.read(file) } } finally { file.delete() }
    }
    @Test fun unsupportedWidgetsVersionsScriptsAndCommandsAreRejected() {
        listOf<(JSONObject) -> Unit>(
            { it.getJSONObject("chat_ui").put("version", 2) },
            { it.getJSONObject("chat_ui").put("script", "anything()") },
            { it.getJSONObject("chat_ui").getJSONArray("panels").put("webview") },
            { it.getJSONObject("chat_ui").getJSONObject("start").getJSONArray("buttons").getJSONObject(0).put("command", "/shell") },
            { it.getJSONObject("chat_ui").getJSONObject("start").getJSONArray("buttons").getJSONObject(0).put("command", "https://example.org") },
            { it.getJSONObject("chat_ui").getJSONObject("start").getJSONArray("buttons").getJSONObject(0).put("grant", "folder.organise") }
        ).forEach { change -> val o = definition(); change(o); rejects { Modules.parse(o.toString()) } }
    }
    @Test fun uiCannotRequestCapabilitiesAbsentFromItsPack() {
        val o = definition()
        o.getJSONObject("action_pack").put("allowed_tools", org.json.JSONArray(listOf("files.list", "files.read_metadata")))
            .put("requested_permissions", org.json.JSONArray(listOf("folder.read_metadata")))
        rejects { Modules.parse(o.toString()) }
    }
    @Test fun sameRendererAcceptsAnotherPacksLabelsWithoutNewAppCode() {
        val o = definition().put("id", "example.another-pack").put("name", "Another pack")
        val start = o.getJSONObject("chat_ui").getJSONObject("start")
        start.put("title", "My own start page").put("text", "Pack-supplied guidance")
        start.getJSONArray("buttons").getJSONObject(0).put("label", "Inspect folder")
        val m = Modules.parse(o.toString())
        assertEquals("My own start page", m.ui!!.start.title)
        assertEquals("Inspect folder", m.ui.start.buttons.first().label)
        assertTrue(PackUi.allows(m.ui, "/scan")); assertFalse(PackUi.allows(m.ui, "/shell"))
    }
    @Test fun omittedPanelsCannotBeOpenedByTypedCommands() {
        val page = PackUi.Page(PackUi.Card("Read", "Only read metadata", emptyList()), setOf("folder_scope"))
        assertTrue(PackUi.allows(page, "/folder")); assertFalse(PackUi.allows(page, "/names")); assertFalse(PackUi.allows(page, "/plan"))
    }
    @Test fun knowledgeContainersKeepTheirExistingReaderAndClassification() {
        val file = Files.createTempFile("knowledge-pack-test", ".dataeater").toFile()
        try {
            com.dataeater.app.builder.BuilderCore.writeDatabase(listOf(com.dataeater.app.builder.BuilderCore.Document(
                "Synthetic", "source.txt", "", 1, 0, listOf(com.dataeater.app.builder.BuilderCore.Page(1, "Keep this warning complete.")))),
                com.dataeater.app.builder.BuilderCore.Options("Synthetic"), file)
            assertFalse(PackContainers.isAction(file))
            assertEquals(1, com.dataeater.app.data.DatabaseReader.openFile(file).sources.size)
        } finally { file.delete() }
    }
    @Test fun sharedDownloadInstallerValidatesAnActionBeforePublishing() {
        val dir = Files.createTempDirectory("pack-installer-test").toFile()
        try {
            val download = File(dir, "download").apply { writeBytes(sample.readBytes()) }
            val entry = com.dataeater.app.data.DatabaseCatalog.Entry("42", "Downloads Sorter", "", "v1", "downld_sorter.dataeater",
                "https://github.com/verum001/DataEater-Databases/releases/download/v1/downld_sorter.dataeater", download.length(),
                com.dataeater.app.builder.BuilderCore.sha(download.readBytes()))
            val installed = File(dir, "installed")
            com.dataeater.app.data.DatabaseInstaller.install(download, installed, entry)
            assertEquals("File sorter", PackContainers.read(File(installed, entry.fileName)).name)
        } finally { dir.deleteRecursively() }
    }
    @Test fun noContainerCanHideAnActionInsideKnowledgeType() {
        val file = archive(definition().put("type", "knowledge").toString().toByteArray())
        try { rejects { PackContainers.read(file) } } finally { file.delete() }
    }
}
