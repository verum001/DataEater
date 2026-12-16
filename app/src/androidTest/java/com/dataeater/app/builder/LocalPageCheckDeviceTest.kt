package com.dataeater.app.builder

import android.os.SystemClock
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import org.junit.Rule
import androidx.test.platform.app.InstrumentationRegistry
import com.dataeater.app.ai.*
import com.dataeater.app.data.DatabaseReader
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Synthetic pages only. Completion checks are independent of detection scores. */
class LocalPageCheckDeviceTest {
    @Test fun localReviewAndBuild(): Unit = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("runPageCheck") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        require(context.packageName == "com.dataeater.app")
        val model = LocalPageCheck.Model.valueOf(requireNotNull(args.getString("pageModel")))
        val pages = listOf(
            BuilderCore.Page(1, """Packing guide for blue boxes
1. Place the box on a clean table.
3. Attach the printed label.
The blue carton width is 1O mm.
The blue carton capacity is 12 cards.
The blue carton capacity is 18 cards."""),
            BuilderCore.Page(2, """Packing guide for red boxes
1. Place the box on a clean table.
2. Attach the printed label.
The red carton width is 10 mm.
The small red carton holds 12 cards.
The large red carton holds 18 cards.""")
        )
        val rows = JSONArray()
        val result = JSONObject().put("model", model.name).put("pages", rows)
        val file = File(context.externalCacheDir!!, "check-${model.name}.json")
        require(!file.exists())
        val start = SystemClock.elapsedRealtime()
        val engine = LocalPageCheck.engine(context, model)
        try {
            engine.load()
            result.put("backend", (engine as LiteRtAiEngine).backendInUse).put("loadMs", SystemClock.elapsedRealtime() - start)
            for (page in pages) {
                val section = LocalPageCheck.sections(page).single()
                val begin = SystemClock.elapsedRealtime()
                val reading = LocalPageCheck.read(engine, section)
                val row = reading.metadata().put("page", page.number).put("ms", SystemClock.elapsedRealtime() - begin)
                row.put("patterns", JSONArray(LocalPageCheck.patternFlags(listOf(section)).map { "${it.line} ${it.reason.name}" }))
                rows.put(row)
                file.writeText(result.toString(2))
            }
        } finally { engine.close() }
        val tmp = File.createTempFile("page-check-", ".dataeater", context.cacheDir)
        try {
            val doc = BuilderCore.Document("Cartons", "cartons.txt",
                BuilderCore.sha(BuilderReview.render(pages).toByteArray()), 2, 0, pages)
            BuilderCore.writeDatabase(listOf(doc), BuilderCore.Options("Cartons"), tmp)
            BuilderCore.inspect(tmp)
            val chunks = DatabaseReader.openFile(tmp).chunks
            for (page in pages) {
                val text = chunks.filter { it.page == page.number }.joinToString("\n") { it.text }
                assertTrue(page.text.lines().all { text.contains(it) })
            }
            result.put("sourcePreserved", true)
            file.writeText(result.toString(2))
        } finally { tmp.delete() }
    }
}

class PageCheckControlsTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun checkRequiresOneSource() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        require(instrument.targetContext.packageName == "com.dataeater.app")
        android.os.ParcelFileDescriptor.AutoCloseInputStream(instrument.uiAutomation.executeShellCommand(
            "am start -W -n com.dataeater.app/com.dataeater.app.MainActivity")).use { it.readBytes() }
        compose.onNodeWithContentDescription("Settings", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Pack settings").performScrollTo().performClick()
        compose.onNodeWithText("Create pack").performScrollTo().performClick()
        compose.onNodeWithText("Check a page with local AI").performScrollTo().performClick()
        compose.onNodeWithText("Gemma 4 E2B").performScrollTo().performClick()
        compose.onNodeWithText("Check page offline").performScrollTo().assertIsNotEnabled()
    }
}
