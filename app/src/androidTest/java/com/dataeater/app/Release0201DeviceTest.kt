package com.dataeater.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.dataeater.app.actions.*
import com.dataeater.app.ai.*
import com.dataeater.app.chat.*
import com.dataeater.app.data.DatabaseChoice
import com.dataeater.app.ocr.OcrLanguage
import com.tom_roush.pdfbox.pdmodel.*
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/** Own cache fixtures only. Does not read, infer on or move owner documents. */
class Release0201DeviceTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val instrument get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrument.targetContext
    private fun launch() {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(instrument.uiAutomation.executeShellCommand("am start -W -f 0x10008000 -n ${context.packageName}/com.dataeater.app.MainActivity")).use{it.readBytes()}
        compose.waitUntil(30_000){compose.onAllNodesWithContentDescription("Settings").fetchSemanticsNodes().isNotEmpty()}
    }
    private fun report(text:String)=instrument.sendStatus(0,android.os.Bundle().apply{putString("stream",text+"\n")})
    @Test fun all160ReadableAndUnclearNamesAreQueuedAndSessionsAreIndependent() {
        val root=java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(),"release160-").toFile()
        try {
            for(i in 1..160)File(root,if(i<=39)"34545$i.pdf" else "Readable manual chapter $i.pdf").writeText("Synthetic metadata-only fixture")
            val io=LocalSortBackend(root,{}, {},true);val plan=SortedRenaming.plan(io)
            assertEquals(160,plan.moves.size)
            val first=FileReviewSession(root,"session-a");val m=SorterBatchMemory(first.progress,io.root);m.observe(plan.moves)
            m.record(m.batch(plan).moves.map{it.source},"kept")
            assertEquals(15,SorterBatchMemory(first.progress,io.root).stats().reviewed)
            val fresh=SorterBatchMemory(FileReviewSession(root,"session-b").progress,io.root);fresh.observe(plan.moves)
            assertEquals(SorterBatchMemory.Stats(0,160,0),fresh.stats())
            report("160 PDFs eligible regardless of filename; 15 remembered in first chat, fresh chat starts0/160.")
        }finally{root.deleteRecursively()}
    }
    @Test fun settingsHaveUnifiedModelsPacksThreeSizesAndHelpVersion() {
        val store=SessionStore(context);val id="release-ui-"+java.util.UUID.randomUUID();val old=DatabaseChoice.stored(context)
        try {
            assertTrue(store.save(Session(id,"Release UI check",useDatabase=false,updatedAt=System.currentTimeMillis()+60_000)))
            launch();compose.onNodeWithContentDescription("Sessions").performClick()
            compose.onNodeWithText("Help").assertDoesNotExist();androidx.test.espresso.Espresso.pressBack()
            compose.onNodeWithContentDescription("Settings").performClick()
            compose.onNodeWithText("Largest",substring=false).assertDoesNotExist()
            compose.onNodeWithText("Large",substring=false).assertExists()
            compose.onNodeWithText("Model settings").performScrollTo().performClick()
            compose.onNodeWithText("Manage models").assertDoesNotExist()
            compose.onNodeWithText("Available models",substring=true).assertExists()
            compose.onNodeWithText("Download models").assertExists()
            androidx.test.espresso.Espresso.pressBack()
            compose.onNodeWithText("Pack settings").performScrollTo().performClick()
            compose.waitUntil(10_000){compose.onAllNodesWithText("Available packs",substring=true).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText("Manage packs").assertDoesNotExist()
            androidx.test.espresso.Espresso.pressBack()
            compose.onNodeWithText("Help").performScrollTo().performClick()
            compose.onNodeWithText("Version",substring=false).performScrollTo().performClick()
            compose.onNodeWithText("DataEater 0.2.0.1",substring=true).assertExists()
            compose.onNodeWithText("UQAqSy48X0txj_-5qCU0HLP_N-hail6_bLUfgSbt44xWElr8",substring=true).assertExists()
            report("Stable navigation: unified model/pack management, no Largest, Help only in Settings, version/support address present.")
        }finally{assertTrue(store.delete(id));if(old==null)DatabaseChoice.forget(context) else DatabaseChoice.remember(context,old)}
    }
    @Test fun realLocalModelAndAutomaticOcrRenameOnlySyntheticPdfs()=runBlocking {
        launch();com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(context)
        val root=java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(),"release-pdf-").toFile()
        var engine:LiteRtAiEngine?=null
        fun hash(f:File)=MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString(""){"%02x".format(it)}
        try {
            val a=File(root,"Workshop document.pdf")
            PDDocument().use{doc->val page=PDPage();doc.addPage(page);PDPageContentStream(doc,page).use{out->
                out.beginText();out.setFont(PDType1Font.HELVETICA_BOLD,26f);out.newLineAtOffset(70f,600f);out.showText("ISUZU TROOPER 1994");out.newLineAtOffset(0f,-50f);out.showText("SERVICE MANUAL");out.endText()
            };doc.save(a)}
            val b=File(root,"93498we3.pdf");val bitmap=android.graphics.Bitmap.createBitmap(1200,1600,android.graphics.Bitmap.Config.ARGB_8888)
            try {
                val canvas=android.graphics.Canvas(bitmap);canvas.drawColor(android.graphics.Color.WHITE)
                val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{color=android.graphics.Color.BLACK;textSize=65f;typeface=android.graphics.Typeface.create("sans-serif",android.graphics.Typeface.BOLD)}
                canvas.drawText("ACME INVOICE 2026",150f,300f,paint);canvas.drawText("INVOICE NUMBER 12345",150f,410f,paint)
                PDDocument().use{doc->val page=PDPage(com.tom_roush.pdfbox.pdmodel.common.PDRectangle(600f,800f));doc.addPage(page);PDPageContentStream(doc,page).use{it.drawImage(com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory.createFromImage(doc,bitmap),0f,0f,600f,800f)};doc.save(b)}
            }finally{bitmap.recycle()}
            val hashes=listOf(a,b).map(::hash).toSet();val io=LocalSortBackend(root,{}, {},true);val base=SortedRenaming.plan(io);assertEquals(2,base.moves.size)
            engine=LiteRtAiEngine(File(ModelFiles.dataEaterDirectory(),"Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm"),context.cacheDir,true)
            val active=requireNotNull(engine);active.load();var ocr=0;val moves=mutableListOf<SortedExecution.Move>()
            for(move in base.moves){
                val evidence=LocalPdfEvidence.read(context,io,move.source,true,OcrLanguage.BOTH){ocr++}
                val result=PdfUnderstanding.improve(base.copy(moves=listOf(move)),setOf(move.source.id),true,{evidence.text to evidence.sha256},renameSelected=true,
                    nameInfer={prompt,emit->active.generate(prompt,AnswerMode.PDF_NAME,onNewText=emit)}){_,_->error("Sorted must not reclassify")}
                moves+=result.plan.moves
            }
            assertTrue(ocr>0);report("Synthetic suggestions: "+moves.joinToString{it.source.name+" -> "+it.name})
            assertEquals(2,moves.size);assertTrue(moves.all{it.name!=it.source.name})
            val result=SortedRenaming.run(base.copy(moves=moves),io);assertNull(result.problem)
            assertEquals(hashes,root.listFiles()!!.filter{it.extension=="pdf"}.map(::hash).toSet())
            val ledger=SorterBatchMemory(FileReviewSession(root,"model-test").progress,io.root);ledger.observe(base.moves)
            ledger.recordChanged(moves.map{move->move.source to io.child(io.root,File(io.root,move.name).path)})
            val rescanned=SortedRenaming.plan(io);ledger.observe(rescanned.moves)
            assertTrue(ledger.batch(rescanned).moves.isEmpty())
            report("Real Qwen + automatic OCR renamed2 synthetic PDFs, preserved byte hashes and did not requeue results in the same session.")
        }finally{engine?.close();root.deleteRecursively()}
    }
}
