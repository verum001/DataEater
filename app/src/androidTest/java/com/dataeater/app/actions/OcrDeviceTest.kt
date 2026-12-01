package com.dataeater.app.actions

import android.graphics.BitmapFactory
import androidx.test.platform.app.InstrumentationRegistry
import com.googlecode.tesseract.android.TessBaseAPI
import com.dataeater.app.ocr.OfflineOcr
import com.dataeater.app.ocr.OcrLanguage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

/** Synthetic scanned pages only; no LLM or shared files. */
class OcrDeviceTest {
    @Test fun scannedFirstThreePagesAreReadOnlyWithOptInAndFourthIsExcluded() = runBlocking {
        val instrument=InstrumentationRegistry.getInstrumentation();val context=instrument.targetContext
        val bytes=instrument.context.assets.open("pdf-names/scanned-title.pdf").use { it.readBytes() }
        val before=context.cacheDir.listFiles().orEmpty().filter {it.name.startsWith("pdf-name-")}.map{it.name}.toSet()
        var unexpectedOcr=0
        val textOnly=ScopedPdfExcerpt.readBounded(context,bytes.size.toLong(),null,{unexpectedOcr++}) { bytes.inputStream() }
        assertTrue(textOnly.isBlank());assertEquals(0,unexpectedOcr)
        val pages=mutableListOf<Int>()
        val recognised=ScopedPdfExcerpt.readBounded(context,bytes.size.toLong(),OcrLanguage.ENGLISH,{pages+=it}) {bytes.inputStream()}
        val upper=recognised.uppercase(Locale.ROOT)
        for(word in listOf("ISUZU","TROOPER","1994","SERVICE","MANUAL")) assertTrue("Missing expected synthetic word: $word",upper.contains(word))
        assertEquals(listOf(1,2,3),pages);assertFalse(upper.contains("FORBIDDEN"));assertFalse(upper.contains("2099"))
        assertTrue(recognised.length<=PdfNames.MAX_TEXT)
        val after=context.cacheDir.listFiles().orEmpty().filter {it.name.startsWith("pdf-name-")}.map{it.name}.toSet()
        assertEquals(before,after)
    }
    @Test fun russianLanguageRecognisesCyrillic() {
        val instrument=InstrumentationRegistry.getInstrumentation()
        val native=TessBaseAPI()
        try { assertTrue(native.getVersion().startsWith("5.5.3")) } finally { native.recycle() }
        val bitmap=instrument.context.assets.open("pdf-names/russian-title.png").use {BitmapFactory.decodeStream(it)}!!
        try {
            OfflineOcr.open(instrument.targetContext,OcrLanguage.RUSSIAN).use {ocr ->
                val text=ocr.recognise(bitmap).uppercase(Locale.ROOT)
                assertTrue(text.contains("РУКОВОДСТВО"));assertTrue(text.contains("РЕМОНТУ"))
            }
        } finally {bitmap.recycle()}
    }
}
