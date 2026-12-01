package com.dataeater.app.actions

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Synthetic PDFs packaged with this test; no model, picker, real manuals, or shared-file writes. */
class PdfNamingDeviceTest {
    @Test fun firstThreePagesBlankTextConsentBoundsAndCacheCleanup() = runBlocking {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val source = instrument.context.assets.open("pdf-names/34545we3.pdf").use { it.readBytes() }
        val blank = instrument.context.assets.open("pdf-names/887799.pdf").use { it.readBytes() }
        fun cacheNames() = context.cacheDir.listFiles().orEmpty().filter { it.name.startsWith("pdf-name-") }.map { it.name }.toSet()
        val before = cacheNames()
        val entry = ActionPacks.Entry("f1", "34545we3.pdf", false, source.size.toLong(), 1)
        try {
            ScopedPdfExcerpt.read(context,Uri.EMPTY,ScopedMetadata.Snapshot(listOf(entry),emptyMap()),entry,false)
            fail("Content consent must be checked before accessing any provider")
        } catch (_: IllegalArgumentException) {}
        val text = ScopedPdfExcerpt.readBounded(context,source.size.toLong()) { source.inputStream() }
        assertTrue(text.contains("ISUZU TROOPER")); assertTrue(text.contains("1994 SERVICE MANUAL"))
        assertFalse(text.contains("FOURTHPAGE")); assertFalse(text.contains("2099")); assertTrue(text.length <= PdfNames.MAX_TEXT)
        assertTrue(ScopedPdfExcerpt.readBounded(context,blank.size.toLong()) { blank.inputStream() }.isBlank())
        var opened = false
        try { ScopedPdfExcerpt.readBounded(context,PdfNames.MAX_FILE_BYTES + 1) { opened=true; source.inputStream() };fail("Oversized input") }
        catch (_: IllegalArgumentException) {}
        assertFalse(opened)
        try { ScopedPdfExcerpt.readBounded(context,source.size.toLong()-1) { source.inputStream() };fail("Changed size") }
        catch (_: IllegalArgumentException) {}
        assertEquals(before,cacheNames())
    }
}
