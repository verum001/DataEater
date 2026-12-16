package com.dataeater.app.builder

import android.app.Application
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.dataeater.app.data.DatabaseReader
import com.dataeater.app.data.IllustratedPacks
import com.dataeater.app.engine.SearchEngine
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

/** Two opt-in runs around a real external review. Inputs live in a fresh test directory. */
class ManualExchangeDeviceTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()
    private val app = instrument.targetContext.applicationContext as Application
    private lateinit var model: BuilderViewModel

    private fun run(action: () -> Unit) {
        instrument.runOnMainSync(action)
        val deadline = SystemClock.elapsedRealtime() + 120000
        while (true) {
            var busy = true
            instrument.runOnMainSync { busy = model.state.busy }
            if (!busy) break
            check(SystemClock.elapsedRealtime() < deadline) { "Timed out" }
            Thread.sleep(100)
        }
    }

    @Test fun exchange() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.containsKey("manualJob"))
        val job = requireNotNull(args.getString("manualJob"))
        require(Regex("manual-[a-f0-9]{12}").matches(job))
        require(app.packageName == "com.dataeater.app" && BuilderService.cancelOperation == null)
        val root = File("/sdcard/Download", job)
        require(root.isDirectory)
        val source = File(root, "manual.pdf")
        require(BuilderReview.fingerprint(source) == args.getString("sourceHash"))
        val request = File(root, "request.zip")
        val plain = File(root, "plain.dataeater")
        val answer = File(root, "reply.zip")
        val result = File(root, "reviewed.dataeater")
        ParcelFileDescriptor.AutoCloseInputStream(instrument.uiAutomation.executeShellCommand(
            "am start -W -n ${app.packageName}/com.dataeater.app.MainActivity")).use { it.readBytes() }
        run { model = BuilderViewModel(app) }
        fun collect(target: File) {
            val file = model.state.result?.file ?: error(model.state.status)
            require(file.name.startsWith(job) && !target.exists())
            file.copyTo(target)
            check(file.delete())
        }
        when (args.getString("phase")) {
            "export" -> {
                require(!request.exists() && !plain.exists())
                run { model.documents(listOf(Uri.fromFile(source))) }
                run { model.field("name", job); model.createSimple(false, false) }
                collect(plain)
                run { model.createSimple(false, true) }
                collect(request)
                ZipFile(request).use { zip ->
                    assertNotNull(zip.getEntry("template.json"))
                    assertNotNull(zip.getEntry("LLM_PROMPT.txt"))
                }
            }
            "import" -> {
                require(answer.isFile && !result.exists())
                run { model.importReview(Uri.fromFile(answer)) }
                assertTrue(model.state.status, model.state.illustratedReturn)
                assertEquals(job, model.state.imported?.name)
                run { model.createSimple(false, true, true) }
                collect(result)
                val before = DatabaseReader.openFile(plain)
                val after = DatabaseReader.openFile(result)
                assertEquals(before.chunks.map { it.page to it.text }, after.chunks.map { it.page to it.text })
                val figures = after.chunks.flatMap { it.diagrams }.distinctBy { it.figureId }
                ZipFile(request).use { zip ->
                    assertEquals(zip.entries().asSequence().count { it.name.startsWith("media/") }, figures.size)
                    for (ref in figures) {
                        val original = zip.getInputStream(zip.getEntry("media/page-${ref.page}.png")).use { it.readBytes() }
                        assertArrayEquals(original, IllustratedPacks.image(result, ref, true))
                    }
                }
                val engines = listOf(SearchEngine(before.chunks), SearchEngine(after.chunks))
                val scores = JSONArray()
                File(root,"queries.txt").readLines().filter { it.isNotBlank() }.forEach { q ->
                    val record = JSONObject().put("query", q)
                    engines.forEachIndexed { index, engine ->
                        record.put(if (index == 0) "plain" else "reviewed",
                            JSONArray(engine.search(q, 100).map { it.chunk.page }.distinct()))
                    }
                    scores.put(record)
                }
                File(root,"scores.json").writeText(JSONObject().put("figures", figures.size)
                    .put("chunks", after.chunks.size).put("results", scores).toString(2))
            }
            else -> error("Choose export or import.")
        }
    }
}
