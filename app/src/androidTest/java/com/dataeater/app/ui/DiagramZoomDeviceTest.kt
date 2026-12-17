package com.dataeater.app.ui

import android.os.ParcelFileDescriptor
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.dataeater.app.chat.*
import com.dataeater.app.data.*
import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Reads a supplied self-contained pack without changing it. Only the test session is disposable. */
class DiagramZoomDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun originalAtFitAndAfterPinch() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.containsKey("zoomPack"))
        val context = instrument.targetContext
        require(context.packageName == "com.dataeater.app")
        val name = requireNotNull(args.getString("zoomPack"))
        require(File(name).name == name && name.endsWith(".dataeater"))
        val file = File(DatabaseFiles.folder(), name)
        val page = requireNotNull(args.getString("zoomPage")).toInt()
        val ref = DatabaseReader.openFile(file).chunks.flatMap { it.diagrams }
            .first { it.page == page && it.asset == it.fullPageAsset }
        val bytes = IllustratedPacks.image(file, ref, true)
        val dimensions = IllustratedPacks.pngDimensions(bytes)
        require(dimensions.first.toLong() * dimensions.second > 12_000_000L)
        val id = "zoom-test-${UUID.randomUUID()}"
        val store = SessionStore(context)
        val old = DatabaseChoice.stored(context)
        val previous = store.all().map { it.id }.toSet()
        require(store.save(Session(id, "Diagram zoom test", messages = listOf(
            ChatMessage("u", true, "Drawing"),
            ChatMessage("a", false, "Source", sources = listOf(ref.citation), diagrams = listOf(ref))),
            databaseName = file.nameWithoutExtension, updatedAt = System.currentTimeMillis() + 60_000)))
        try {
            ParcelFileDescriptor.AutoCloseInputStream(instrument.uiAutomation.executeShellCommand(
                "am start -W -f 0x10008000 -n com.dataeater.app/com.dataeater.app.MainActivity")).use { it.readBytes() }
            val open = "Open diagram: ${ref.caption}"
            compose.waitUntil(45_000) { compose.onAllNodesWithContentDescription(open).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription(open).performScrollTo().performClick()
            val node = "Enlarged source diagram"
            fun status() = compose.onAllNodesWithContentDescription(node).fetchSemanticsNodes()
                .firstOrNull()?.config?.getOrNull(SemanticsProperties.StateDescription).orEmpty()
            compose.waitUntil(30_000) { status() == "Pack image 100%" }
            compose.onNodeWithContentDescription(node).performTouchInput {
                val d = Offset(width * 0.055f, 0f)
                pinch(center - d, center + d, center - d * 7f, center + d * 7f)
            }
            compose.waitUntil(20_000) { status().startsWith("Embedded detail 1/1 ") &&
                (status().substringAfterLast(" ").removeSuffix("%").toIntOrNull() ?: 0) > 400 }
            val zoom = status()
            val shot = compose.onNodeWithContentDescription(node).captureToImage()
            assertTrue(shot.width > 0 && shot.height > 0)
            instrument.sendStatus(2, android.os.Bundle().apply { putString("render", "$dimensions $zoom ${shot.width}x${shot.height}") })
            compose.onNodeWithText("Fit").performClick()
            compose.waitUntil(15_000) { status() == "Pack image 100%" }
            compose.onNodeWithText("Close").performClick()
        } finally {
            instrument.runOnMainSync {
                androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).toList().forEach { it.finish() }
            }
            instrument.waitForIdleSync()
            store.delete(id)
            if (old == null) DatabaseChoice.forget(context) else DatabaseChoice.remember(context, old)
            assertEquals(previous,store.all().map { it.id }.toSet())
        }
    }
}
