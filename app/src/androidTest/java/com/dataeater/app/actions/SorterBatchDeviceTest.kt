package com.dataeater.app.actions

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.dataeater.app.chat.SessionStore
import com.tom_roush.pdfbox.pdmodel.*
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.dataeater.app.ocr.OcrLanguage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/** Explicit synthetic token/scope only. Owner sessions and documents are never scanned. */
class SorterBatchDeviceTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val instrument get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrument.targetContext
    private fun token():String {
        val token=InstrumentationRegistry.getArguments().getString("batchToken");assumeTrue(token!=null)
        return requireNotNull(token).also{require(it.matches(Regex("[a-f0-9]{8}")))}
    }
    private fun hash(file:File)=MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString(""){"%02x".format(it)}
    private fun launch() {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(instrument.uiAutomation.executeShellCommand("am start -W -f 0x10008000 -n com.dataeater.app/com.dataeater.app.MainActivity")).use{it.readBytes()}
        compose.waitUntil(30_000){compose.onAllNodesWithText("Start").fetchSemanticsNodes().isNotEmpty()}
    }
    @Test fun fifteenChoicesApplyOnlyCheckedFilesAndNextBatchRemembersProgress() {
        val token=token();assertEquals("com.dataeater.app",context.packageName)
        val root=File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),"DataEater-repeat-sorter-test-$token")
        val expected=android.provider.DocumentsContract.buildTreeDocumentUri("com.android.externalstorage.documents","primary:Download/${root.name}")
        assertEquals(expected,SorterFolderStore(context,"dataeater.download-folder-sorter.file-sorter").restore())
        val store=SessionStore(context);val session=requireNotNull(store.find("repeat-sorter-test-$token"));assertEquals("Repeat sorter test",session.title)
        val names=(1..16).map{"batch-%02d.txt".format(it)};assertEquals(names.toSet(),root.list()!!.toSet())
        val hashes=names.associateWith{hash(File(root,it))}
        launch()
        compose.onNodeWithText("Start").performScrollTo().performClick()
        compose.waitUntil(180_000){compose.onAllNodesWithContentDescription("Select all suggestions").fetchSemanticsNodes().isNotEmpty()}
        compose.onAllNodes(hasContentDescription("Apply change for ",substring=true)).assertCountEquals(15)
        compose.onNodeWithText("Online help for uncertain names").assertDoesNotExist()
        compose.onNodeWithText("Retry previously uncertain files").assertDoesNotExist()
        compose.onNodeWithText("Use offline OCR").assertDoesNotExist()
        val all=compose.onNodeWithContentDescription("Select all suggestions")
        all.performScrollTo().assertIsOn().performClick();all.assertIsOff()
        all.performScrollTo().performClick();all.assertIsOn()
        compose.onNodeWithContentDescription("Apply change for ${names.first()}").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Apply change for ${names.first()}").assertIsOff()
        compose.onNodeWithText("Confirm").performScrollTo().performClick()
        compose.waitUntil(30_000){File(root,"Sorted/Documents/${names[1]}").isFile && compose.onAllNodesWithText("Scan next").fetchSemanticsNodes().isNotEmpty()}
        assertTrue(File(root,names.first()).isFile);assertTrue(File(root,names.last()).isFile)
        assertEquals(14,File(root,"Sorted/Documents").list()!!.size)
        val ledger=SorterBatchMemory(File(context.filesDir,"sorter-progress"),expected.toString())
        assertEquals(SorterBatchMemory.Stats(15,16,14),ledger.stats())
        compose.onNodeWithText("Done").assertExists()
        compose.onNodeWithText("Scan next").performScrollTo().performClick()
        compose.waitUntil(30_000){compose.onAllNodesWithContentDescription("Select all suggestions").fetchSemanticsNodes().isNotEmpty()}
        compose.onAllNodes(hasContentDescription("Apply change for ",substring=true)).assertCountEquals(1)
        compose.onNodeWithContentDescription("Apply change for ${names.last()}").assertIsOn()
        compose.onNodeWithText("Confirm").performScrollTo().performClick()
        compose.waitUntil(30_000){File(root,"Sorted/Documents/${names.last()}").isFile && compose.onAllNodesWithText("Scan next").fetchSemanticsNodes().isNotEmpty()}
        assertEquals(SorterBatchMemory.Stats(16,16,15),SorterBatchMemory(File(context.filesDir,"sorter-progress"),expected.toString()).stats())
        assertTrue(File(root,names.first()).isFile)
        for(name in names){val f=if(name==names.first())File(root,name)else File(root,"Sorted/Documents/$name");assertEquals(hashes[name],hash(f))}
        launch()
        compose.onNode(hasText("Overall: 16 of 16 reviewed",substring=true)).assertExists()
        compose.onNodeWithText("Start").performScrollTo().performClick()
        compose.waitUntil(30_000){compose.onAllNodesWithText("Review complete. No more changes suggested.").fetchSemanticsNodes().isNotEmpty()}
        compose.onAllNodes(hasContentDescription("Apply change for ",substring=true)).assertCountEquals(0)
        instrument.sendStatus(0,android.os.Bundle().apply{putString("stream","Real app: model auto-loaded; 15 selectable suggestions, Select all, unchecked file preserved, Confirm moved14; Scan next moved remaining1; all16 byte hashes unchanged; reopened progress16/16 and no repeat.\n")})
    }
    @Test fun startAutomaticallyNamesNativeAndScannedPdfsWithRealLocalModel() {
        val token=token();val root=File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),"DataEater-repeat-sorter-test-$token")
        val uri=android.provider.DocumentsContract.buildTreeDocumentUri("com.android.externalstorage.documents","primary:Download/${root.name}")
        assertEquals(uri,SorterFolderStore(context,"dataeater.download-folder-sorter.file-sorter").restore())
        require(File(context.cacheDir,"repeat-sorter-owner-state-$token.json").isFile)
        require(root.isDirectory);com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(context)
        val a=File(root,"34545we3.pdf");val b=File(root,"93498we3.pdf");require(!a.exists() && !b.exists())
        val hashes=mutableSetOf<String>()
        try {
            PDDocument().use{doc->val page=PDPage();doc.addPage(page);PDPageContentStream(doc,page).use{out->
                fun line(t:String,size:Float,y:Float){out.beginText();out.setFont(com.tom_roush.pdfbox.pdmodel.font.PDType1Font.HELVETICA_BOLD,size);out.newLineAtOffset(100f,y);out.showText(t);out.endText()}
                line("ISUZU TROOPER 1994",28f,600f);line("SERVICE MANUAL",28f,540f)
            };doc.save(a)}
            val bitmap=android.graphics.Bitmap.createBitmap(1200,1600,android.graphics.Bitmap.Config.ARGB_8888)
            try {
                val canvas=android.graphics.Canvas(bitmap);canvas.drawColor(android.graphics.Color.WHITE)
                val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{color=android.graphics.Color.BLACK;textSize=65f;typeface=android.graphics.Typeface.create("sans-serif",android.graphics.Typeface.BOLD)}
                canvas.drawText("ACME INVOICE 2026",150f,300f,paint);canvas.drawText("INVOICE NUMBER 12345",150f,410f,paint)
                PDDocument().use{doc->val page=PDPage(PDRectangle(600f,800f));doc.addPage(page);PDPageContentStream(doc,page).use{it.drawImage(LosslessFactory.createFromImage(doc,bitmap),0f,0f,600f,800f)};doc.save(b)}
            }finally{bitmap.recycle()}
            hashes+=hash(a);hashes+=hash(b)
            launch();compose.onNodeWithText("Start").performScrollTo().performClick()
            compose.waitUntil(240_000){compose.onAllNodesWithContentDescription("Select all suggestions").fetchSemanticsNodes().isNotEmpty()}
            compose.onAllNodes(hasContentDescription("Apply change for ",substring=true)).assertCountEquals(2)
            compose.onNodeWithText("${a.name} → Sorted/Documents/${a.name}").assertDoesNotExist()
            compose.onNodeWithText("${b.name} → Sorted/Documents/${b.name}").assertDoesNotExist()
            compose.onNodeWithText("Confirm").performScrollTo().performClick()
            compose.waitUntil(30_000){!a.exists() && !b.exists() && compose.onAllNodesWithText("Scan next").fetchSemanticsNodes().isNotEmpty()}
            val actual=File(root,"Sorted").walkTopDown().filter{it.isFile && it.extension=="pdf"}.toList()
            assertEquals(2,actual.size);assertEquals(hashes,actual.map(::hash).toSet());assertTrue(actual.none{it.name in setOf(a.name,b.name)})
            val stats=SorterBatchMemory(File(context.filesDir,"sorter-progress"),uri.toString()).stats();assertEquals(18,stats.reviewed);assertEquals(17,stats.changed)
            instrument.sendStatus(0,android.os.Bundle().apply{putString("stream","Start automatically ran real Qwen naming and offline OCR; selectable native manual/scanned invoice suggestions renamed/moved both with unchanged hashes: "+actual.joinToString{it.name}+"; progress18 reviewed/17 changed.\n")})
        } finally {
            // Exact synthetic hashes only; retain anything unexpected for investigation.
            for(file in root.walkTopDown().filter{it.isFile && it.extension=="pdf"}.toList()) {require(hash(file) in hashes);require(file.delete())}
        }
    }
    @Test fun cleanupOwnedProgressOnly() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("batchCleanup")=="true")
        val token=token();require(File(context.cacheDir,"repeat-sorter-owner-state-$token.json").isFile)
        val uri=android.provider.DocumentsContract.buildTreeDocumentUri("com.android.externalstorage.documents","primary:Download/DataEater-repeat-sorter-test-$token").toString()
        val key=MessageDigest.getInstance("SHA-256").digest(uri.toByteArray()).joinToString(""){"%02x".format(it)}
        val file=File(context.filesDir,"sorter-progress/$key.json")
        if(file.exists()){require(file.isFile);require(file.delete())}
        assertFalse(file.exists())
        val root=File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),"DataEater-repeat-sorter-test-$token").canonicalPath
        val pdfKey=MessageDigest.getInstance("SHA-256").digest(root.toByteArray()).joinToString(""){"%02x".format(it)}
        val checkpoint=File(context.filesDir,"pdf-review/$pdfKey.json");if(checkpoint.exists()){require(checkpoint.isFile);require(checkpoint.delete())}
    }
    @Test fun scannedPdfActivatesOfflineOcrWithoutASeparateSwitch()=runBlocking {
        val token=token();com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(context)
        val root=File(context.cacheDir,"auto-ocr-$token");require(!root.exists() && root.mkdir())
        val file=File(root,"34545we3.pdf");val bitmap=android.graphics.Bitmap.createBitmap(1200,1600,android.graphics.Bitmap.Config.ARGB_8888)
        try {
            val canvas=android.graphics.Canvas(bitmap);canvas.drawColor(android.graphics.Color.WHITE)
            val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{color=android.graphics.Color.BLACK;textSize=65f;typeface=android.graphics.Typeface.create("sans-serif",android.graphics.Typeface.BOLD)}
            canvas.drawText("ISUZU TROOPER 1994",150f,300f,paint);canvas.drawText("SERVICE MANUAL",220f,410f,paint)
            PDDocument().use{doc->val page=PDPage(PDRectangle(600f,800f));doc.addPage(page);PDPageContentStream(doc,page).use{it.drawImage(LosslessFactory.createFromImage(doc,bitmap),0f,0f,600f,800f)};doc.save(file)}
            val io=LocalSortBackend(root,{},{});val source=io.children(io.root).single();var ocrPages=0
            val text=LocalPdfEvidence.read(context,io,source,true,OcrLanguage.BOTH){ocrPages++}
            assertEquals(1,ocrPages);assertTrue(text.text.contains("TROOPER"));assertTrue(text.text.contains("1994"));assertEquals(hash(file),text.sha256)
            instrument.sendStatus(0,android.os.Bundle().apply{putString("stream","Image-only synthetic PDF automatically produced offline English/Russian OCR evidence and matching full hash.\n")})
        }finally{bitmap.recycle();require(file.delete());require(root.delete())}
    }
}
