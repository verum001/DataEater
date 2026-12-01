package com.dataeater.app.modules

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.dataeater.app.chat.*
import com.dataeater.app.data.DatabaseChoice
import com.dataeater.app.data.DatabaseFiles
import com.dataeater.app.builder.BuilderCore
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class SharedPackChatDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun launch() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        android.os.ParcelFileDescriptor.AutoCloseInputStream(instrument.uiAutomation.executeShellCommand(
            "am start -W -f 0x10008000 -n ${context.packageName}/com.dataeater.app.MainActivity")).use { it.readBytes() }
        compose.waitUntil(30_000) { compose.onAllNodesWithContentDescription("Choose pack").fetchSemanticsNodes().isNotEmpty() }
    }
    private fun choose(name: String) {
        compose.waitUntil(15_000) { compose.onAllNodes(hasContentDescription("Choose pack") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Choose pack").performClick()
        compose.waitUntil(15_000) { compose.onAllNodes(hasText(name) and hasAnyAncestor(isPopup())).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText(name) and hasAnyAncestor(isPopup())).performClick()
    }
    @Test fun knowledgeAndActionPacksUseOneSavedConversationAndMainChat() {
        val token = java.util.UUID.randomUUID().toString()
        val id = "shared-pack-test-$token"
        val file = File(DatabaseFiles.folder(), "shared-pack-$token.dataeater")
        val store = SessionStore(context)
        val oldChoice = DatabaseChoice.stored(context)
        val beforeIds = store.all().map { it.id }.toSet()
        val selected = ModuleStore(File(context.filesDir, "modules"))
        context.assets.open("packs/downld_sorter.dataeater").use { selected.install(it) }
        try {
            BuilderCore.writeDatabase(listOf(BuilderCore.Document("Synthetic", "source.txt", "", 1, 0,
                listOf(BuilderCore.Page(1, "Synthetic warning: do not open a hot coolant cap.")))), BuilderCore.Options("Shared pack fixture"), file)
            assertTrue(store.save(Session(id, "Shared pack UI test", messages = listOf(ChatMessage("earlier", true, "Earlier document question")),
                updatedAt = System.currentTimeMillis() + 60_000)))
            launch()
            choose(Modules.knowledge(file.name).name)
            compose.waitUntil(10_000) { store.find(id)?.messages?.size == 2 }
            choose("File sorter")
            compose.onNodeWithContentDescription("Sessions").assertExists()
            compose.onNode(hasText("Shared pack UI test") and !hasClickAction()).assertIsDisplayed()
            compose.onNodeWithContentDescription("Sessions").performClick()
            compose.onNodeWithText("New session").assertExists()
            androidx.test.espresso.Espresso.pressBack()
            compose.onNodeWithText("Start").assertIsDisplayed()
            compose.onAllNodes(hasSetTextAction()).assertCountEquals(1)
            compose.onAllNodesWithContentDescription("Send").assertCountEquals(1)
            assertEquals("earlier", store.find(id)!!.messages.first().id)
            assertEquals(beforeIds + id, store.all().map { it.id }.toSet())
            val firstCount = store.find(id)!!.messages.size
            choose("File sorter")
            assertEquals(firstCount + 1, store.find(id)!!.messages.size)
            compose.onNodeWithText("Start").assertIsDisplayed()
            // Recreate the activity: messages/pack selection restore; grants and live panels do not.
            launch()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("Start").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("Sessions").assertExists()
            compose.onNodeWithText("Choose source folder").assertExists()
            choose("None")
            compose.onNodeWithText("Start").assertDoesNotExist()
            choose(Modules.knowledge(file.name).name)
            compose.onNodeWithContentDescription("Sessions").assertExists()
            assertEquals("earlier", store.find(id)!!.messages.first().id)
            assertEquals(beforeIds + id, store.all().map { it.id }.toSet())
        } finally {
            store.delete(id); file.delete()
            if (oldChoice == null) DatabaseChoice.forget(context) else DatabaseChoice.remember(context, oldChoice)
        }
    }
}
