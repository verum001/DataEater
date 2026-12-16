package com.dataeater.app.builder

import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.UUID

/** Explicit opt-in. Synthetic short PDF pages and a blank page, no shared documents. */
class PageBatchDeviceTest {
    @Test fun offlineBatch() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("runPageBatch") == "true")
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        require(context.packageName == "com.dataeater.app")
        android.os.ParcelFileDescriptor.AutoCloseInputStream(instrument.uiAutomation.executeShellCommand(
            "am start -W -n com.dataeater.app/com.dataeater.app.MainActivity")).use { it.readBytes() }
        val root = File(context.cacheDir, "batch-${UUID.randomUUID()}").apply { mkdirs() }
        val lines = listOf(
            listOf("Blue boxes", "1. Open the box.", "3. Add a label.", "Width is 1O mm.",
                "The blue box holds 12 cards.", "The blue box holds 18 cards."),
            listOf("Red boxes", "1. Open the box.", "2. Add a label.", "Width is 10 mm.",
                "The small box holds 12 cards.", "The large box holds 18 cards."),
            emptyList()
        )
        try {
            val source = File(root, "boxes.pdf")
            val pdf = PdfDocument()
            try {
                val paint = Paint().apply { textSize = 16f }
                lines.forEachIndexed { index, text ->
                    val page = pdf.startPage(PdfDocument.PageInfo.Builder(600, 800, index + 1).create())
                    text.forEachIndexed { i, line -> page.canvas.drawText(line, 30f, 60f + 32*i, paint) }
                    pdf.finishPage(page)
                }
                source.outputStream().use { pdf.writeTo(it) }
            } finally { pdf.close() }
            val files = BuilderFiles(context)
            val input = BuilderFiles.Input(Uri.fromFile(source), source.name)
            val doc = files.extract(input, root)
            assertEquals(lines.take(2), doc.pages.map { it.text.lines().filter(String::isNotBlank) })
            val rows = PageSummary.from(listOf(doc)).rows
            assertEquals(3, rows.size)
            val db = File(root, "boxes.dataeater")
            BuilderCore.writeDatabase(listOf(doc), BuilderCore.Options("Boxes"), db)
            BuilderCore.inspect(db)
            val before = BuilderReview.fingerprint(db)
            val statuses = mutableMapOf<Int, PageBatch.Status>()
            var loads = 0
            val start = SystemClock.elapsedRealtime()
            fun report(value: String) {
                instrument.sendStatus(2, Bundle().apply {
                    putString("batch", "${SystemClock.elapsedRealtime() - start}ms $value")
                })
            }
            runBlocking {
                PageBatch.run(rows, { _, numbers ->
                    files.extract(input, root, reviewPages = numbers)
                }, {
                    loads++
                    LocalPageCheck.engine(context, LocalPageCheck.Model.GEMMA)
                }, {}, ::report) { row, status, _, metadata ->
                    statuses[row.page] = status
                    report(metadata.toString())
                }
            }
            assertEquals(1, loads)
            assertEquals(3, statuses.size)
            assertEquals(PageBatch.Status.EMPTY, statuses[3])
            assertEquals(before, BuilderReview.fingerprint(db))
            report("Database unchanged")
        } finally { root.deleteRecursively() }
    }
}
