package com.dataeater.app.modules

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File

class ModulesDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun nativeParserAndPrivateImportPreserveTheToolBoundary() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val raw = context.assets.open("action-packs/download-folder-sorter.json").bufferedReader().use { it.readText() }
        val dir = File(context.cacheDir, "pack-import-test-${java.util.UUID.randomUUID()}")
        try {
            val store = ModuleStore(dir)
            val module = store.install(ByteArrayInputStream(raw.toByteArray()))
            assertEquals(Modules.Kind.ACTION, module.kind)
            assertEquals(module, store.find(module.fingerprint))
            assertNull(Modules.command("Model says: /scan"))
            assertNull(Modules.command("/shell"))
            val evil = org.json.JSONObject(raw).put("allowed_tools", org.json.JSONArray(listOf("shell.execute"))).toString()
            try { store.install(ByteArrayInputStream(evil.toByteArray())); fail("Unknown tool accepted") } catch (_: IllegalArgumentException) { }
            assertEquals(1, store.all().size)
            assertEquals("survival database pack", Modules.knowledge("survival.dataeater").name)
        } finally { dir.deleteRecursively() }
    }

    @Test fun moduleChatCommandsRequireFolderConsent() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        context.assets.open("packs/downld_sorter.dataeater").use { ModuleStore(File(context.filesDir, "modules")).install(it) }
        val component = instrument.targetContext.packageName + "/com.dataeater.app.MainActivity"
        android.os.ParcelFileDescriptor.AutoCloseInputStream(instrument.uiAutomation.executeShellCommand("am start -W -f 0x10008000 -n $component")).use { it.readBytes() }
        compose.waitUntil(30_000) { compose.onAllNodesWithContentDescription("Settings").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Use pack documents").assertDoesNotExist()
        compose.onNodeWithContentDescription("Choose pack").performClick()
        compose.onNode(hasText("None") and hasAnyAncestor(isPopup())).performClick()
        compose.onNodeWithText("None").assertExists()
        compose.onNodeWithContentDescription("Choose pack").performClick()
        compose.onNodeWithText("Manage packs").assertExists()
        compose.onNodeWithText("Import pack").assertDoesNotExist()
        compose.onNodeWithText("File sorter").performClick()
        compose.onNodeWithText("Start").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextInput("/scan")
        compose.onNodeWithContentDescription("Send").performClick()
        compose.onNodeWithText("Choose a folder and allow metadata scanning in the card below first.").assertExists()
        compose.onNode(hasSetTextAction()).performTextInput("/shell")
        compose.onNodeWithContentDescription("Send").performClick()
        compose.onNodeWithText("This pack does not provide that control.", substring = true).assertExists()
        compose.onNodeWithText("Approve selected").assertDoesNotExist()
        compose.onNodeWithContentDescription("Sessions").assertExists()
        compose.onNodeWithContentDescription("Choose pack").performClick()
        compose.onNodeWithText("Manage packs").performClick()
        compose.onNodeWithText("Import pack").assertExists()
    }
}
