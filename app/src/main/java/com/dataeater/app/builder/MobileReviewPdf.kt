package com.dataeater.app.builder

import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.dataeater.app.data.IllustratedPacks
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import kotlin.math.roundToInt

internal object MobileReviewPdf {
    fun prepare(workspace: File, title: String, prompt: String, doc: BuilderCore.Document, allPages: Boolean, progress: (String) -> Unit): List<BuilderCore.Page> {
        val source = File(workspace, "review/sources/source-1.pdf")
        ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { pdf ->
                require(pdf.pageCount == doc.totalPages)
                val selected = mutableListOf<BuilderCore.Page>()
                MobileReview.preparePages(workspace, title, { sourcePage ->
                    selected.add(sourcePage)
                    val n = sourcePage.number
                    progress("Preparing page image $n of ${pdf.pageCount}")
                    pdf.openPage(n - 1).use { page ->
                        render(page, IllustratedPacks.IMAGE_LIMIT, sourcePage.text)
                    }
                }, prompt, allPages = allPages)
                return selected
            }
        }
    }

    private val drawing = Regex("""(?i)schematic|diagram|wiring|exploded view|interconnection|схем|черт[её]ж""")

    internal fun targetEdge(width: Int, height: Int, text: String): Int {
        val dense = text.lineSequence().filter { row -> row.any(Char::isDigit) }.take(12).count() == 12
        return when {
            width > height || drawing.containsMatchIn(text) -> 4096
            dense -> 3200
            else -> 2400
        }
    }

    // Stop retaining compressed output as soon as it cannot fit this page.
    private class LimitedPng(private val max: Long) : OutputStream() {
        private val buffer = ByteArrayOutputStream()
        private var size = 0L
        override fun write(b: Int) { if (++size <= max) buffer.write(b) }
        override fun write(b: ByteArray, off: Int, len: Int) {
            size += len
            if (size <= max) buffer.write(b, off, len)
        }
        fun complete() = if (size <= max) buffer.toByteArray() else null
    }

    private fun render(page: PdfRenderer.Page, limit: Long, text: String): ByteArray {
        require(page.width > 0 && page.height > 0) { "Invalid PDF page size." }
        val target = targetEdge(page.width, page.height, text)
        for (edge in listOf(4096, 3200, 2400, 1600, 1200, 960, 720)) {
            if (edge > target) continue
            BuilderCore.checkpoint()
            val scale = edge.toDouble() / maxOf(page.width, page.height)
            val w = (page.width * scale).roundToInt().coerceAtLeast(1)
            val h = (page.height * scale).roundToInt().coerceAtLeast(1)
            if (w.toLong() * h > 12_000_000L) continue
            val bitmap = try { createBitmap(w, h, Bitmap.Config.ARGB_8888) }
                catch (oom: OutOfMemoryError) { if (edge > 720) continue else throw oom }
            try {
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                val stream = LimitedPng(limit)
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) { "Could not save page image." }
                stream.complete()?.let { return it }
            } finally { bitmap.recycle() }
        }
        error("Page image too large. Split this PDF into smaller files.")
    }
}
