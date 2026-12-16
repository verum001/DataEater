package com.dataeater.app.builder

import android.app.Application
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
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
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile

class MobileReviewDeviceTest {
    @Test fun pdfToReplyToSearchablePage() = exercise(2)
    @Test fun splitManual() = exercise(31)

    private fun exercise(count: Int) {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val app = instrument.targetContext.applicationContext as Application
        require(app.packageName == "com.dataeater.app")
        require(BuilderService.cancelOperation == null)
        ParcelFileDescriptor.AutoCloseInputStream(instrument.uiAutomation.executeShellCommand(
            "am start -W -n ${app.packageName}/com.dataeater.app.MainActivity")).use { it.readBytes() }
        val name = "page-test-${UUID.randomUUID()}"
        val root = File(app.cacheDir, name).apply { mkdirs() }
        val owned = mutableListOf<File>()
        val jobs = File(app.filesDir, "builder/workspaces")
        lateinit var model: BuilderViewModel
        fun run(action: () -> Unit) {
            instrument.runOnMainSync(action)
            val deadline = SystemClock.elapsedRealtime() + 150000
            while (true) {
                var busy = true
                instrument.runOnMainSync { busy = model.state.busy }
                if (!busy) break
                check(SystemClock.elapsedRealtime() < deadline) { "Timed out" }
                Thread.sleep(40)
            }
        }
        try {
            val source = File(root, "boxes.pdf")
            val manual = InstrumentationRegistry.getArguments().getString("picoFixture")
            if (count == 31 && manual != null) {
                require(manual.matches(Regex("pico-[a-f0-9]{12}.pdf")))
                File("/sdcard/Download", manual).copyTo(source)
                require(BuilderReview.fingerprint(source) == "bc6c12c43cba947c61e76331fc6c0a9f979545ff50699b8934adcbc39d4410eb")
            } else {
            val pdf = PdfDocument()
            try {
                for (n in 1..count) {
                    val page = pdf.startPage(PdfDocument.PageInfo.Builder(400, 600, n).create())
                    val ink = Paint().apply { color = Color.BLACK; textSize = 14f }
                    page.canvas.drawText("Packing guide for carton number $n.", 20f, 60f, ink)
                    if (n == 12) {
                        page.canvas.drawText("Figure 8. Label printer", 20f, 105f, ink)
                        page.canvas.drawCircle(100f, 150f, 16f, ink)
                        page.canvas.drawText("A", 125f, 150f, ink)
                        page.canvas.drawRect(45f, 200f, 165f, 210f, ink)
                        page.canvas.drawText("B", 175f, 210f, ink)
                    }
                    if (n == 13) {
                        page.canvas.drawText("Key to Figure 8", 20f, 105f, ink)
                        page.canvas.drawText("A Ink roller", 20f, 130f, ink)
                        page.canvas.drawText("B Feed tray", 20f, 155f, ink)
                    }
                    if (n == 2) {
                        ink.color = Color.BLUE
                        page.canvas.drawCircle(100f, 100f, 24f, ink)
                    }
                    pdf.finishPage(page)
                }
                source.outputStream().use { pdf.writeTo(it) }
            } finally { pdf.close() }
            }
            run { model = BuilderViewModel(app); model.documents(listOf(Uri.fromFile(source))) }
            run { model.field("name", name); model.createSimple(false, true) }
            if (count == 31) {
                val parts = model.state.result?.parts ?: error(model.state.status)
                val job = model.state.reviewId!!
                owned.add(File(jobs, job))
                owned.addAll(parts)
                model.state.result?.file?.let { owned.add(it) }
                assertEquals(model.state.result?.text, 3, parts.size)
                try {
                    for (i in parts.indices.reversed()) {
                        val response = File(root, "response-$i.zip")
                        ZipFile(parts[i]).use { zip ->
                            assertNull(zip.getEntry("sources/source-1.pdf"))
                            val reply = JSONObject(zip.getInputStream(zip.getEntry("template.json")).bufferedReader().use { it.readText() })
                            val rows = reply.getJSONArray("pages")
                            for (j in 0 until rows.length()) {
                                val n = 12 * i + j + 1
                                assertNotNull(zip.getEntry("media/page-$n.png"))
                                rows.getJSONObject(j).put("inspected", true).put("section_path", JSONArray(listOf("Guide", "Sheet $n")))
                                    .put("description", if (n == 13) "Cobaltwheel" else "Manual sheet $n")
                            }
                            BuilderCore.writeZip(response, mapOf("reply.json" to reply.toString().toByteArray()))
                        }
                        run { model = BuilderViewModel(app); model.importReview(Uri.fromFile(response)) }
                        assertEquals(model.state.status, i == 0, model.state.canContinue(false))
                        if (i > 0) assertTrue(model.state.status, model.state.reviews.single { it.id == job }.pending!!.startsWith("${3-i} of 3"))
                    }
                    owned.add(File(jobs, model.state.reviewId!!))
                    run { model.createSimple(false, true, true) }
                    val result = model.state.result?.file ?: error(model.state.status)
                    owned.add(result)
                    val db = DatabaseReader.openFile(result)
                    assertEquals((1..31).toSet(), db.chunks.map { it.page }.toSet())
                    val hit = SearchEngine(db.chunks).search("cobaltwheel").first().chunk
                    assertEquals(13, hit.page)
                    ZipFile(parts[1]).use { zip ->
                        assertArrayEquals(zip.getInputStream(zip.getEntry("media/page-13.png")).use { it.readBytes() },
                            IllustratedPacks.image(result, hit.diagrams.single(), true))
                    }
                    if (manual == null) {
                        val rag = com.dataeater.app.engine.RagEngine(db.chunks, db.sources)
                        val kept = rag.fitContext(rag.retrieve("ink roller location", 1), 3000)
                        assertEquals(listOf(13, 12), kept.map { it.chunk.page })
                        assertEquals(12, rag.diagrams(kept).first().page)
                        assertTrue(kept.first().chunk.text.contains("Ink roller"))
                    }
                    instrument.sendStatus(2, android.os.Bundle().apply {
                        putString("report", "pico=${manual != null} parts=${parts.map { it.length() }} pages=31 pack=${result.length()} hit=${hit.page}")
                    })
                } finally {
                    parts.forEach { it.delete() }
                    parts.first().parentFile?.takeIf { it.name.endsWith(job.take(8)) }?.delete()
                }
                return
            }
            val request = model.state.result?.file ?: error(model.state.status)
            owned.add(request)
            owned.add(File(jobs, model.state.reviewId!!))
            val response = File(root, "response.zip")
            val image = ZipFile(request).use { zip ->
                fun bytes(path: String) = zip.getInputStream(requireNotNull(zip.getEntry(path)) { path }).use { it.readBytes() }
                assertTrue(bytes("LLM_PROMPT.txt").decodeToString().contains("reply.json"))
                assertArrayEquals(source.readBytes(), bytes("sources/source-1.pdf"))
                val reply = JSONObject(bytes("template.json").decodeToString())
                for (i in 0..1) reply.getJSONArray("pages").getJSONObject(i)
                    .put("inspected", true).put("section_path", JSONArray(listOf("Guide", "Box ${i+1}")))
                    .put("description", if (i == 1) "Cobalt circle" else "First carton")
                BuilderCore.writeZip(response, mapOf("reply.json" to reply.toString().toByteArray()))
                bytes("media/page-2.png")
            }
            assertTrue(response.length() < request.length())
            run { model = BuilderViewModel(app); model.importReview(Uri.fromFile(response)) }
            assertTrue(model.state.status, model.state.illustratedReturn)
            owned.add(File(jobs, model.state.reviewId!!))
            assertTrue(model.state.canContinue(false))
            assertFalse(model.state.canContinue(true))
            run { model.createSimple(false, true, true) }
            val pack = model.state.result?.file ?: error(model.state.status)
            owned.add(pack)
            val opened = DatabaseReader.openFile(pack)
            val hit = SearchEngine(opened.chunks).search("cobalt").single().chunk
            assertEquals(2, hit.page)
            assertFalse(hit.text.contains("Cobalt"))
            val png = IllustratedPacks.image(pack, hit.diagrams.single(), true)
            assertArrayEquals(image, png)
            val bitmap = android.graphics.BitmapFactory.decodeByteArray(png, 0, png.size)
            try { assertEquals(Color.BLUE, bitmap.getPixel(bitmap.width / 4, bitmap.height / 6)) }
            finally { bitmap.recycle() }
            instrument.sendStatus(2, android.os.Bundle().apply {
                putString("report", "request=${request.length()} reply=${response.length()} pack=${pack.length()} page=${hit.page}")
            })
        } finally {
            owned.forEach { it.deleteRecursively() }
            root.deleteRecursively()
        }
    }
}
