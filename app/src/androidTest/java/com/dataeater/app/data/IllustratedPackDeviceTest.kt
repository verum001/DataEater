package com.dataeater.app.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.dataeater.app.chat.*
import com.dataeater.app.engine.RagEngine
import com.dataeater.app.ai.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking

/** Own fixtures/sessions only; an explicitly supplied local sample is read without modification. */
@org.junit.FixMethodOrder(org.junit.runners.MethodSorters.NAME_ASCENDING)
class IllustratedPackDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrument get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrument.targetContext
    private fun launch() {
        require(context.packageName in setOf("com.dataeater.app", "com.dataeater.app.beta"))
        android.os.ParcelFileDescriptor.AutoCloseInputStream(instrument.uiAutomation.executeShellCommand(
            "am start -W -f 0x10008000 -n ${context.packageName}/com.dataeater.app.MainActivity")).use { it.readBytes() }
    }
    private fun finishActivities() {
        instrument.runOnMainSync {
            androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).toList().forEach { it.finish() }
        }
        instrument.waitForIdleSync()
    }
    private fun fixture(file: File) {
        val bitmap = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(Color.WHITE)
            val p = Paint().apply { color = Color.BLACK; textSize = 32f }
            drawText("Invented PX pump layout", 20f, 60f, p); p.style = Paint.Style.STROKE; p.strokeWidth = 3f
            drawRect(150f, 120f, 450f, 350f, p); p.style = Paint.Style.FILL; drawText("F1", 250f, 240f, p)
        }
        val png = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray(); bitmap.recycle()
        val source = JSONObject().put("id", "s").put("title", "Invented PX manual").put("sha256", "sha256:" + "a".repeat(64)).put("pages", 1)
        val chunk = JSONObject().put("id", "c").put("source_id", "s").put("section", "Pump layout").put("page", 1).put("text", "The invented PX pump fuse is F1 in the left console.")
        val figure = JSONObject().put("id", "f").put("source_id", "s").put("source_sha256", "sha256:" + "a".repeat(64)).put("page", 1)
            .put("printed_page", "E1-1").put("caption", "Invented PX pump layout").put("applicability", "Invented PX model only")
            .put("asset", "media/diagram.png").put("full_page_asset", "media/diagram.png").put("page_size", JSONArray(listOf(640, 480)))
            .put("crop", JSONArray(listOf(0, 0, 640, 480))).put("rotation", 0).put("section_path", JSONArray(listOf("Electrics", "Pump"))).put("passage_ids", JSONArray(listOf("c")))
        val data = linkedMapOf("sources.json" to JSONArray().put(source).toString().toByteArray(), "chunks.jsonl" to chunk.toString().toByteArray(),
            "figures.json" to JSONObject().put("version", 1).put("figures", JSONArray().put(figure)).toString().toByteArray(), "media/diagram.png" to png)
        val manifest = JSONObject().put("format", "dataeater").put("format_version", 2).put("database_id", "synthetic-${file.name}").put("name", "Illustrated fixture")
            .put("encryption", "none").put("counts", JSONObject().put("documents", 1).put("chunks", 1)).put("files", JSONObject().apply {
                data.forEach { (name, bytes) -> put(name, JSONObject().put("sha256", "sha256:" + IllustratedPacks.sha256(bytes)).put("bytes", bytes.size)) }
            })
        require(!file.exists())
        ZipOutputStream(file.outputStream()).use { z -> (linkedMapOf("manifest.json" to manifest.toString().toByteArray()) + data).forEach { (name, bytes) -> z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() } }
    }
    @Test fun savedChatShowsVerifiedDiagramAndCompletePageAndRejectsReplacement() {
        require(context.packageName in setOf("com.dataeater.app", "com.dataeater.app.beta"))
        val token = java.util.UUID.randomUUID().toString(); val id = "illustrated-test-$token"
        val file = File(DatabaseFiles.folder(), "illustrated-test-$token.dataeater")
        val store = SessionStore(context); val before = store.all().map { it.id }.toSet(); val oldChoice = DatabaseChoice.stored(context)
        try {
            fixture(file)
            val opened = DatabaseReader.openFile(file)
            val decision = ChatResponder(RagEngine(opened.chunks, opened.sources), "Fixture").decide("Where is the pump fuse?", emptyList(), true, true) as ChatResponder.Decision.FromDatabase
            val ref = decision.diagrams.single()
            val imageBytes = IllustratedPacks.image(file, ref, false)
            val decoded = android.graphics.BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)
            assertNotNull(decoded); decoded?.recycle()
            val session = Session(id, "Illustrated fixture", messages = listOf(ChatMessage("u", true, "Where is the pump fuse?"),
                ChatMessage("a", false, "The invented fuse F1 is in the left console.", sources = decision.sources, diagrams = decision.diagrams)),
                databaseName = file.nameWithoutExtension, updatedAt = System.currentTimeMillis() + 60_000)
            assertTrue(store.save(session)); assertEquals(decision.diagrams, store.find(id)!!.messages.last().diagrams)
            launch()
            compose.waitUntil(30_000) { compose.onAllNodesWithContentDescription("Open diagram: Invented PX pump layout").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("Open diagram: Invented PX pump layout").performScrollTo().performClick()
            compose.waitUntil(15_000) { compose.onAllNodesWithContentDescription("Enlarged source diagram").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Full page").performClick()
            compose.waitUntil(15_000) { compose.onAllNodesWithContentDescription("Complete source page").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Fit").performClick(); compose.onNodeWithText("Close").performClick()
            launch()
            compose.waitUntil(30_000) { compose.onAllNodesWithContentDescription("Open diagram: Invented PX pump layout").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(decision.diagrams, store.find(id)!!.messages.last().diagrams)
            file.appendText("changed")
            try { IllustratedPacks.image(file, ref, false); fail("Changed pack accepted") } catch (_: IllegalArgumentException) {}
            assertEquals(before + id, store.all().map { it.id }.toSet())
        } finally {
            finishActivities()
            store.delete(id); file.delete()
            if (oldChoice == null) DatabaseChoice.forget(context) else DatabaseChoice.remember(context, oldChoice)
        }
    }
    @Test fun zPreparedSampleHasSourceBoundImagesAndOptionalLocalModelAnswer() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        org.junit.Assume.assumeTrue("Supply a local sample for this optional check", args.containsKey("illustratedSample"))
        val name = requireNotNull(args.getString("illustratedSample"))
        require(context.packageName in setOf("com.dataeater.app", "com.dataeater.app.beta") && com.dataeater.app.model.SourceDiagram.validPackName(name))
        val file = File(DatabaseFiles.folder(), name); val opened = DatabaseReader.openFile(file)
        val question = String(android.util.Base64.decode(requireNotNull(args.getString("illustratedQuestionBase64")), android.util.Base64.NO_WRAP), Charsets.UTF_8)
        require(question.isNotBlank() && question.length <= 2000)
        val decision = ChatResponder(RagEngine(opened.chunks, opened.sources), opened.manifest.name).decide(question, emptyList(), true, true) as ChatResponder.Decision.FromDatabase
        assertTrue(decision.diagrams.isNotEmpty()); assertTrue(decision.diagrams.all { it.packSha256 == IllustratedPacks.fileHash(file) })
        for (reference in decision.diagrams) {
            val bytes = IllustratedPacks.image(file, reference, true); val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            assertNotNull(bitmap); bitmap?.recycle()
        }
        org.junit.Assume.assumeTrue("Supply a local model for the end-to-end check", args.containsKey("illustratedModel"))
        val modelName = requireNotNull(args.getString("illustratedModel"))
        require(modelName.endsWith(".litertlm") && File(modelName).name == modelName)
        val token = java.util.UUID.randomUUID().toString(); val id = "illustrated-test-model-$token"
        val store = SessionStore(context); val oldChoice = DatabaseChoice.stored(context)
        val keepPreview = args.getString("keepIllustratedPreview") == "true"
        var succeeded = false
        try {
            val title = args.getString("illustratedTitle") ?: "Illustrated pack preview"
            require(title.isNotBlank() && title.length <= 80)
            assertTrue(store.save(Session(id, title, databaseName = name.removeSuffix(".dataeater"), updatedAt = System.currentTimeMillis() + 60_000)))
            DatabaseChoice.remember(context, name.removeSuffix(".dataeater"))
            launch()
            compose.waitUntil(30_000) { compose.onAllNodes(hasContentDescription("Choose model") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("Choose model").performClick()
            val displayName = modelName.removeSuffix(".litertlm")
            compose.waitUntil(10_000) { compose.onAllNodes(hasText(displayName) and hasAnyAncestor(isPopup())).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasText(displayName) and hasAnyAncestor(isPopup())).performClick()
            compose.waitUntil(180_000) { store.find(id)?.modelName == displayName }
            compose.onAllNodes(hasSetTextAction()).onFirst().performTextInput(question)
            compose.waitUntil(15_000) { compose.onAllNodes(hasContentDescription("Send") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("Send").performClick()
            compose.waitUntil(180_000) { store.find(id)?.messages?.lastOrNull()?.let { !it.fromUser && !it.incomplete && it.text.isNotBlank() } == true }
            val answer = store.find(id)!!.messages.last()
            assertTrue(answer.diagrams.isNotEmpty()); assertTrue(answer.diagrams.all { it.packSha256 == IllustratedPacks.fileHash(file) })
            val first = answer.diagrams.first()
            if (first.description.isNotBlank()) {
                compose.waitUntil(20_000) { compose.onAllNodesWithText("Details").fetchSemanticsNodes().isNotEmpty() }
                compose.onAllNodesWithText("Details").onFirst().performScrollTo().performClick()
                compose.onNodeWithText(first.description).assertExists()
                compose.onNodeWithText("Hide details").performScrollTo().performClick()
            }
            compose.waitUntil(20_000) { compose.onAllNodesWithContentDescription("Open diagram: ${first.caption}").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("Open diagram: ${first.caption}").performScrollTo().performClick()
            compose.waitUntil(15_000) { compose.onAllNodesWithContentDescription("Enlarged source diagram").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Full page").performClick()
            compose.waitUntil(15_000) { compose.onAllNodesWithContentDescription("Complete source page").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Close").performClick()
            val result = JSONObject().put("question", question).put("answer", answer.text).put("model", modelName)
                .put("pack_sha256", IllustratedPacks.fileHash(file)).put("figure_ids", JSONArray(answer.diagrams.map { it.figureId }))
                .put("pages", JSONArray(answer.diagrams.map { it.page })).put("session_id", id).put("preview_retained", keepPreview)
            instrument.sendStatus(0, android.os.Bundle().apply { putString("stream", "ILLUSTRATED_LOCAL_RESULT: $result\n") })
            succeeded = true
        } finally {
            if (!keepPreview || !succeeded) {
                finishActivities(); store.delete(id)
                if (oldChoice == null) DatabaseChoice.forget(context) else DatabaseChoice.remember(context, oldChoice)
            }
        }
    }
}
