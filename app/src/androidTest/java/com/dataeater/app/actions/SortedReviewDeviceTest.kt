package com.dataeater.app.actions

import androidx.test.platform.app.InstrumentationRegistry
import com.dataeater.app.ai.*
import com.tom_roush.pdfbox.pdmodel.*
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/** Opt-in, unique synthetic folder only; no owner documents enter reading, inference or execution. */
class SortedReviewDeviceTest {
    private fun foreground() {
        val i=InstrumentationRegistry.getInstrumentation()
        android.os.ParcelFileDescriptor.AutoCloseInputStream(i.uiAutomation.executeShellCommand("am start -W -n com.dataeater.app/com.dataeater.app.MainActivity")).use{it.readBytes()}
    }
    private fun hash(file:File)=MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString(""){"%02x".format(it)}
    @Test fun backgroundAiRenamesOnlyUnclearPdfInExistingFolder()=runBlocking {
        val i=InstrumentationRegistry.getInstrumentation();val context=i.targetContext
        val token=InstrumentationRegistry.getArguments().getString("sortedReviewToken");assumeTrue(token!=null);require(Regex("[a-f0-9]{8}").matches(requireNotNull(token)))
        assertEquals("com.dataeater.app",context.packageName);foreground()
        val outer=File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),"DataEater-sorted-review-test-$token")
        require(!outer.exists() && outer.mkdir());val root=File(outer,"Sorted").apply{require(mkdir())};val folder=File(root,"Manuals").apply{require(mkdir())}
        val source=File(folder,"34545we3.pdf");val good=File(folder,"Isuzu Trooper existing service manual.pdf");val note=File(root,"notes.txt")
        val owned=mutableListOf<File>();val hashes=mutableSetOf<String>();var engine:LiteRtAiEngine?=null
        try {
            com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(context)
            PDDocument().use{doc->val page=PDPage();doc.addPage(page);PDPageContentStream(doc,page).use{out->out.beginText();out.setFont(PDType1Font.HELVETICA,18f);out.newLineAtOffset(40f,720f);out.showText("ISUZU TROOPER 1994 SERVICE MANUAL");out.endText()};doc.save(source)}
            owned+=source;hashes+=hash(source);good.writeBytes(source.readBytes());owned+=good;note.writeText("Synthetic unchanged note");owned+=note;hashes+=hash(note)
            val goodHash=hash(good);val io=LocalSortBackend(root,{require(DownloadsSortAccess.allowed(context))},{},true)
            val base=SortedRenaming.plan(io);assertEquals(listOf(source.path),base.moves.map{it.source.id})
            val result=SorterService.protect(context) {
                // Some GPU drivers pause initialization off screen; load visibly, then verify
                // actual reading and inference in the background with the model ready.
                engine=LiteRtAiEngine(File(ModelFiles.dataEaterDirectory(),"Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm"),context.cacheDir,true);engine!!.load()
                android.os.ParcelFileDescriptor.AutoCloseInputStream(i.uiAutomation.executeShellCommand("input keyevent 3")).use{it.readBytes()}
                delay(1_000)
                @Suppress("DEPRECATION")
                val services=context.getSystemService(android.app.ActivityManager::class.java).getRunningServices(100)
                assertTrue(services.any{it.service.className==SorterService::class.java.name && it.foreground})
                PdfUnderstanding.improve(base,setOf(source.path),true,read={n->assertEquals(source.path,n.id);LocalPdfEvidence.read(context,io,n,true,null).let{it.text to it.sha256}},nameInfer={prompt,emit->engine!!.generate(prompt,AnswerMode.PDF_NAME,onNewText=emit)}){_,_->error("No topic selection in an already Sorted folder")}
            }
            assertEquals(1,result.plan.moves.size);val move=result.plan.moves.single();assertEquals("Manuals",move.folder);assertNotEquals(source.name,move.name)
            val target=File(folder,move.name);require(!target.exists());owned+=target
            foreground()
            val done=SorterService.protect(context) { SortedRenaming.run(result.plan,io) }
            assertNull(done.problem);assertEquals(1,done.moved.size);assertEquals(hash(good),hash(target));assertFalse(source.exists());assertEquals(goodHash,hash(good));assertFalse(File(root,"Sorted").exists());assertEquals("Synthetic unchanged note",note.readText())
            i.sendStatus(0,android.os.Bundle().apply{putString("stream","Background real-model rename passed: unclear PDF renamed in its existing Manuals folder; good name/content and note unchanged; no nested Sorted.\n")})
        } finally {
            engine?.close();foreground()
            for(file in owned.distinct())if(file.isFile){require(hash(file) in hashes);require(file.delete())}
            for(dir in listOf(folder,root,outer))if(dir.isDirectory && dir.list()?.isEmpty()==true)require(dir.delete())
        }
    }
    @Test fun timeLimitStopsProtectedWorkAndAllowsNextRun()=runBlocking {
        val token=InstrumentationRegistry.getArguments().getString("sortedReviewToken");assumeTrue(token!=null)
        val context=InstrumentationRegistry.getInstrumentation().targetContext;foreground()
        try { SorterService.protect(context,500){delay(10_000)};fail("Timeout did not stop work") } catch(stopped:SorterStopped){assertTrue(stopped.message!!.contains("limit"))}
        assertEquals(7,SorterService.protect(context){7})
    }
    @Test fun notificationStopCancelsWorkAndReleasesTheRun()=runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("sortedReviewToken")!=null)
        val context=InstrumentationRegistry.getInstrumentation().targetContext;foreground()
        try {
            SorterService.protect(context) {
                launch { delay(250);context.startService(android.content.Intent(context,SorterService::class.java).setAction("stop")) }
                delay(10_000)
            }
            fail("Notification Stop did not cancel work")
        } catch(stopped:SorterStopped) { assertTrue(stopped.message!!.contains("Stopped")) }
        assertEquals(8,SorterService.protect(context){8})
    }

}
