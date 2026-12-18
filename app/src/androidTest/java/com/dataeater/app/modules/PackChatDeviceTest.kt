package com.dataeater.app.modules

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class PackChatDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun launch() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        android.os.ParcelFileDescriptor.AutoCloseInputStream(instrument.uiAutomation.executeShellCommand(
            "am start -W -f 0x10008000 -n ${context.packageName}/com.dataeater.app.MainActivity")).use { it.readBytes() }
        compose.waitUntil(30_000) { compose.onAllNodesWithContentDescription("Choose pack").fetchSemanticsNodes().isNotEmpty() }
    }
    private fun choose(name: String) {
        compose.onNodeWithContentDescription("Choose pack").performClick()
        compose.onNode(hasText(name) and hasAnyAncestor(isPopup())).performClick()
    }
    @Test fun catalogueInstallsContainerAndSelectingAgainRestartsCard() {
        launch()
        compose.onNodeWithContentDescription("Choose pack").performClick()
        compose.onNodeWithText("Manage packs").performClick()
        compose.onNodeWithText("Download packs").performClick()
        compose.onNodeWithText("Browse online catalogue").assertDoesNotExist()
        compose.onNodeWithText("Done").performClick()
        compose.onNodeWithText("Install File sorter offline").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("File sorter installed.", substring = true).fetchSemanticsNodes().isNotEmpty() }
        val store = ModuleStore(File(context.filesDir, "modules"))
        val installed = store.all().first { it.name == "File sorter" && it.ui != null }
        assertTrue(File(context.filesDir, "modules/${installed.fingerprint}.dataeater").isFile)
        compose.onNodeWithText("Back").performClick()
        choose("File sorter")
        compose.onNodeWithText("Start").assertIsDisplayed()
        compose.onNodeWithContentDescription("Choose model").assertExists()
        compose.onNodeWithText("Scan files").assertDoesNotExist()
        compose.onNodeWithText("Generate proposal").assertDoesNotExist()
        compose.onNodeWithText("PDF names").assertDoesNotExist()
        choose("File sorter")
        compose.onNodeWithText("Start").assertIsDisplayed()
        compose.onNodeWithText("Choose source folder").assertExists()
        choose("None")
        compose.onNodeWithText("None").assertExists()
        compose.onNodeWithText("Start").assertDoesNotExist()
    }
    @Test fun anotherContainerUsesItsOwnCardWithoutAppSpecificUi() {
        val store = ModuleStore(File(context.filesDir, "modules"))
        val definition = ZipInputStream(context.assets.open("packs/downld_sorter.dataeater")).use { zip ->
            var entry = zip.nextEntry
            while (entry != null && entry.name != "pack.json") entry = zip.nextEntry
            require(entry != null); JSONObject(zip.bufferedReader().readText())
        }
        definition.put("id", "example.device-test-pack").put("name", "Synthetic pack UI test")
        definition.getJSONObject("chat_ui").remove("workflow")
        val start = definition.getJSONObject("chat_ui").getJSONObject("start")
        start.put("title", "Synthetic start page").put("text", "A different card supplied by a separate pack.")
        start.getJSONArray("buttons").getJSONObject(0).put("label", "Inspect local folder")
        val raw = definition.toString()
        val manifest = JSONObject().put("format", "dataeater").put("format_version", 1).put("pack_type", "action")
            .put("pack_id", definition.getString("id")).put("name", definition.getString("name")).put("encryption", "none")
            .put("files", JSONObject().put("pack.json", JSONObject().put("sha256", "sha256:" + Modules.digest(raw))))
        val fixture = File.createTempFile("synthetic-pack-ui-", ".dataeater", context.cacheDir)
        var fingerprint: String? = null
        try {
            ZipOutputStream(fixture.outputStream()).use { zip ->
                listOf("manifest.json" to manifest.toString(), "pack.json" to raw).forEach { (name, text) ->
                    zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry()
                }
            }
            fingerprint = fixture.inputStream().use(store::install).fingerprint
            launch(); choose("Synthetic pack UI test")
            compose.onNodeWithText("Synthetic start page").assertIsDisplayed()
            compose.onNodeWithText("Inspect local folder").assertIsDisplayed()
            compose.onNodeWithText("Start").assertDoesNotExist()
            choose("None")
        } finally { fingerprint?.let(store::remove); fixture.delete() }
    }
}
