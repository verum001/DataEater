package com.dataeater.app.builder

import android.app.Application
import android.net.Uri
import android.view.accessibility.AccessibilityNodeInfo
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.dataeater.app.data.DatabaseFiles
import com.dataeater.app.data.DatabaseReader
import com.dataeater.app.data.IllustratedPacks
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.Base64
import java.util.UUID

/** Own invented files only; never clear either app or touch publisher keys. */
class IllustratedCreationDeviceTest {
    private val instrument get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrument.targetContext
    // Use platform accessibility actions. Older Espresso input injection fails on API 37.
    private fun await(timeout: Long, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeout
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < deadline) { "Timed out waiting for Android" }
            Thread.sleep(80)
        }
    }

    private fun find(label: String, description: Boolean = false): AccessibilityNodeInfo? {
        val root = instrument.uiAutomation.rootInActiveWindow ?: return null
        if (root.packageName?.toString() != context.packageName) return null
        fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if ((if (description) node.contentDescription else node.text)?.toString() == label) return node
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                visit(child)?.let { return it }
            }
            return null
        }
        return visit(root)
    }

    private fun control(label: String, description: Boolean = false): AccessibilityNodeInfo {
        var node: AccessibilityNodeInfo? = null
        await(15000) {
            node = find(label, description)
            node != null
        }
        var target = requireNotNull(node)
        while (!target.isClickable && target.parent != null) target = target.parent
        target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
        return target
    }

    private fun click(label: String, description: Boolean = false) {
        val target = control(label, description)
        assertTrue(label, target.isEnabled && target.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun launch() {
        require(context.packageName == "com.dataeater.app")
        android.os.ParcelFileDescriptor.AutoCloseInputStream(instrument.uiAutomation.executeShellCommand(
            "am start -W -f 0x10008000 -n ${context.packageName}/com.dataeater.app.MainActivity")).use { it.readBytes() }
    }
    @Test fun backgroundCreatorBuildsPythonPreparationAndUiOffersCreation() {
        launch()
        val token = UUID.randomUUID().toString()
        val root = File(context.cacheDir, "illustrated-create-$token").apply { mkdirs() }
        val workspaces = File(context.filesDir, "builder/workspaces")
        val before = workspaces.listFiles().orEmpty().map { it.name }.toSet()
        val beforeVisible = DatabaseFiles.folder().listFiles().orEmpty().map { it.name }.toSet()
        var created: File? = null
        var exported: File? = null; var succeeded = false
        val owned = mutableListOf<File>()
        var model: BuilderViewModel? = null
        try {
            require(BuilderService.cancelOperation == null) { "Another preparation is running." }
            val vector = JSONObject(instrument.context.assets.open("illustrated-interop.json").bufferedReader().use { it.readText() }).getJSONArray("cases").getJSONObject(0)
            val input = File(root, "checked.zip").apply { writeBytes(Base64.getDecoder().decode(vector.getString("zip"))) }
            instrument.runOnMainSync { model = BuilderViewModel(context.applicationContext as Application); model!!.importReview(Uri.fromFile(input)) }
            await(60_000) { model?.state?.busy == false }
            assertTrue(model!!.state.status, model!!.state.illustratedReturn)
            instrument.runOnMainSync { model!!.createSimple(false, true, true) }
            await(30_000) { model?.state?.busy == false }
            val result = model!!.state.result ?: error(model!!.state.status)
            created = result.file ?: error("No created output")
            assertFalse(created!!.name in beforeVisible)
            owned += workspaces.listFiles().orEmpty().filter { it.name !in before }
            val opened = DatabaseReader.openFile(created!!)
            assertEquals(2, opened.manifest.formatVersion)
            assertEquals(listOf("Testing", "Control"), opened.chunks.single().sourcePage!!.sectionPath)
            val ref = opened.chunks.single().diagrams.single(); val bytes = IllustratedPacks.image(created!!, ref, false)
            val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size); assertNotNull(bitmap); bitmap?.recycle()
            val exportName = ".illustrated-android-export-$token.dataeater"
            val export = File(DatabaseFiles.folder(), exportName); require(!export.exists()); created!!.copyTo(export); exported = export

            click("Settings", description = true)
            click("Pack settings")
            click("Create pack")
            control("Choose files")
            assertNull(find("Create illustrated pack"))
            assertNull(find("Choose optimised ZIP"))
            click("Optimise with LLM", description = true)
            assertFalse(control("Prepare optimisation ZIP").isEnabled)
            click("Choose optimised ZIP")
            await(15_000) {
                var paused = false
                instrument.runOnMainSync { paused = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).isEmpty() }
                paused
            }
            android.os.ParcelFileDescriptor.AutoCloseInputStream(instrument.uiAutomation.executeShellCommand("input keyevent 4")).use { it.readBytes() }
            control("Choose optimised ZIP")
            assertTrue(control("Choose files").isEnabled)
            instrument.sendStatus(0, android.os.Bundle().apply { putString("stream", "ILLUSTRATED_ANDROID_EXPORT: $exportName\n") })
            succeeded = true
        } finally {
            if (!succeeded) exported?.delete()
            created?.delete(); owned.forEach { it.deleteRecursively() }; root.deleteRecursively()
            instrument.runOnMainSync {
                model?.cancel()
                androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).toList().forEach { it.finish() }
            }
        }
    }
    @Test fun zCreateSuppliedPreparation() {
        val args = InstrumentationRegistry.getArguments()
        org.junit.Assume.assumeTrue(args.containsKey("illustratedRealPreparation"))
        val name = requireNotNull(args.getString("illustratedRealPreparation"))
        require(name.endsWith(".zip") && File(name).name == name)
        launch()
        val input = File(DatabaseFiles.folder(), name); require(input.isFile)
        val workspaces = File(context.filesDir, "builder/workspaces")
        val before = workspaces.listFiles().orEmpty().map { it.name }.toSet()
        var model: BuilderViewModel? = null; var created: File? = null
        try {
            require(BuilderService.cancelOperation == null)
            instrument.runOnMainSync { model = BuilderViewModel(context.applicationContext as Application); model!!.importReview(Uri.fromFile(input)) }
            await(60_000) { model?.state?.busy == false }
            assertTrue(model!!.state.status, model!!.state.illustratedReturn)
            instrument.runOnMainSync { model!!.createSimple(false, true, true) }
            await(60_000) { model?.state?.busy == false }
            created = model!!.state.result?.file ?: error(model!!.state.status)
            val opened = DatabaseReader.openFile(created!!)
            assertTrue(opened.chunks.any { it.diagrams.isNotEmpty() && it.sourcePage != null })
            val record = JSONObject().put("file", created!!.name).put("sha256", IllustratedPacks.fileHash(created!!))
                .put("passages", opened.chunks.size).put("sources", opened.sources.size)
            instrument.sendStatus(0, android.os.Bundle().apply { putString("stream", "ILLUSTRATED_CREATED: $record\n") })
        } finally {
            if (args.getString("keepIllustratedCreated") != "true") created?.delete()
            workspaces.listFiles().orEmpty().filter { it.name !in before }.forEach { it.deleteRecursively() }
            instrument.runOnMainSync {
                model?.cancel()
                androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).toList().forEach { it.finish() }
            }
        }
    }

    @Test fun aiReturnUsesExistingContinueFlowAndRefusesIllustratedEncryption() {
        launch()
        val root = File(context.cacheDir, "ai-return-${UUID.randomUUID()}").apply { mkdirs() }
        val workspaces = File(context.filesDir, "builder/workspaces")
        val before = workspaces.listFiles().orEmpty().map { it.name }.toSet()
        var model: BuilderViewModel? = null; var created: File? = null
        try {
            require(BuilderService.cancelOperation == null)
            val vector = JSONObject(instrument.context.assets.open("illustrated-interop.json").bufferedReader().use { it.readText() }).getJSONArray("cases").getJSONObject(0)
            val input = File(root,"ai-result.zip").apply { writeBytes(Base64.getDecoder().decode(vector.getString("zip"))) }
            instrument.runOnMainSync { model = BuilderViewModel(context.applicationContext as Application); model!!.importReview(Uri.fromFile(input)) }
            await(30_000) { model?.state?.busy == false }
            assertTrue(model!!.state.status, model!!.state.illustratedReturn)
            assertNotNull(model!!.state.reviewId)
            instrument.runOnMainSync { model!!.createSimple(true, true, true) }
            await(30_000) { model?.state?.busy == false }
            assertTrue(model!!.state.status,model!!.state.status.contains("Illustrated encryption is not supported"))
            assertNull(model!!.state.result)
            instrument.runOnMainSync { model!!.createSimple(false, true, true) }
            await(30_000) { model?.state?.busy == false }
            created = model!!.state.result?.file ?: error(model!!.state.status)
            val opened = DatabaseReader.openFile(created!!)
            assertEquals(2,opened.manifest.formatVersion)
            assertTrue(opened.chunks.single().diagrams.single().description.contains("Synthetic"))
            val bitmap = android.graphics.BitmapFactory.decodeByteArray(
                IllustratedPacks.image(created!!,opened.chunks.single().diagrams.single(),false),0,
                IllustratedPacks.image(created!!,opened.chunks.single().diagrams.single(),false).size)
            assertNotNull(bitmap);bitmap?.recycle()
            val broken = File(root, "bad.zip").apply { writeText("broken") }
            instrument.runOnMainSync { model!!.importReview(Uri.fromFile(broken)) }
            await(30_000) { model?.state?.busy == false }
            assertNull(model!!.state.imported)
            assertNull(model!!.state.reviewId)
        } finally {
            created?.delete();root.deleteRecursively()
            workspaces.listFiles().orEmpty().filter { it.name !in before }.forEach { it.deleteRecursively() }
            instrument.runOnMainSync {
                model?.cancel()
                androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).toList().forEach { it.finish() }
            }
        }
    }

}
