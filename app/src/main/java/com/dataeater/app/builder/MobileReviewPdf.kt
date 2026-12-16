package com.dataeater.app.builder

import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.dataeater.app.data.IllustratedPacks
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.roundToInt

internal object MobileReviewPdf {
    fun prepare(workspace: File, title: String, prompt: String, progress: (String) -> Unit): List<File> {
        val source = File(workspace, "review/sources/source-1.pdf")
        ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { pdf ->
                require(pdf.pageCount in 1..MobileReview.MAX_PAGES)
                val limit = minOf(IllustratedPacks.IMAGE_LIMIT, IllustratedPacks.TOTAL_IMAGE_LIMIT / pdf.pageCount)
                return MobileReview.prepare(workspace, title, { n ->
                    progress("Preparing page image $n of ${pdf.pageCount}")
                    pdf.openPage(n - 1).use { page -> render(page, limit) }
                }, prompt)
            }
        }
    }

    private fun render(page: PdfRenderer.Page, limit: Long): ByteArray {
        require(page.width > 0 && page.height > 0) { "Invalid PDF page size." }
        for (edge in listOf(1600, 1200, 960, 720)) {
            BuilderCore.checkpoint()
            val scale = edge.toDouble() / maxOf(page.width, page.height)
            val bitmap = createBitmap((page.width * scale).roundToInt().coerceAtLeast(1),
                (page.height * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                val stream = ByteArrayOutputStream()
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) { "Could not save page image." }
                if (stream.size() <= limit) return stream.toByteArray()
            } finally { bitmap.recycle() }
        }
        error("Page image too large. Split this PDF into smaller files.")
    }
}
