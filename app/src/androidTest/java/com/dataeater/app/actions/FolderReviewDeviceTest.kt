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

/** Opt-in test: only unique synthetic manuals; no owner file, network or preference changes. */
class FolderReviewDeviceTest {
    private fun hash(f:File)=MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString(""){"%02x".format(it)}
    @Test fun offlineOcrSuppliesTitleLineGeometry() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("folderReviewToken")!=null)
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap=android.graphics.Bitmap.createBitmap(1200,1600,android.graphics.Bitmap.Config.ARGB_8888)
        try {
            val canvas=android.graphics.Canvas(bitmap);canvas.drawColor(android.graphics.Color.WHITE)
            val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{color=android.graphics.Color.BLACK;textSize=60f;typeface=android.graphics.Typeface.create("sans-serif",android.graphics.Typeface.BOLD)}
            canvas.drawText("ISUZU TROOPER 1994",180f,300f,paint);canvas.drawText("SERVICE MANUAL",230f,400f,paint)
            paint.textSize=25f;paint.typeface=android.graphics.Typeface.DEFAULT
            for(index in 0..15)canvas.drawText("Maintenance information and inspection procedures",70f,700f+index*35,paint)
            com.dataeater.app.ocr.OfflineOcr.open(context,com.dataeater.app.ocr.OcrLanguage.ENGLISH).use{ocr->
                val result=ocr.recognisePage(bitmap,true)
                assertTrue(result.text.contains("TROOPER"));assertTrue(result.lines.any{it.text.contains("TROOPER") && it.height>0 && it.width>0})
                val headings=PdfHeadingLayout.candidates(result.lines.map{PdfHeadingLayout.Line(it.text,1,it.height.toFloat(),false,it.x.toFloat(),it.y.toFloat(),it.width.toFloat(),1200f,1600f)})
                assertTrue(headings.any{it.contains("TROOPER")})
            }
        }finally{bitmap.recycle()}
    }
    @Test fun wholeFolderLayoutModelCheckpointAndRename()=runBlocking {
        val i=InstrumentationRegistry.getInstrumentation();val context=i.targetContext
        val token=InstrumentationRegistry.getArguments().getString("folderReviewToken");assumeTrue(token!=null);require(Regex("[a-f0-9]{8}").matches(requireNotNull(token)))
        assertEquals("com.dataeater.app",context.packageName)
        android.os.ParcelFileDescriptor.AutoCloseInputStream(i.uiAutomation.executeShellCommand("am start -W -n com.dataeater.app/com.dataeater.app.MainActivity")).use{it.readBytes()}
        val outer=File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),"DataEater-folder-review-test-$token")
        require(!outer.exists() && outer.mkdir());val root=File(outer,"Sorted").apply{require(mkdir())};val folder=File(root,"Manuals").apply{require(mkdir())}
        val cache=File(context.cacheDir,"folder-review-test-$token");require(!cache.exists() && cache.mkdir())
        val hashes=mutableSetOf<String>();val owned=mutableSetOf<File>();var engine:LiteRtAiEngine?=null
        try {
            com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(context)
            for(index in 1..7) {
                val file=File(folder,"34545$index.pdf");owned+=file
                PDDocument().use{doc->val page=PDPage();doc.addPage(page);PDPageContentStream(doc,page).use{out->
                    fun line(text:String,size:Float,x:Float,y:Float,bold:Boolean=false){out.beginText();out.setFont(if(bold)PDType1Font.HELVETICA_BOLD else PDType1Font.HELVETICA,size);out.newLineAtOffset(x,y);out.showText(text);out.endText()}
                    line("Unrelated copyright address and safety notice",9f,40f,760f)
                    line("ISUZU TROOPER ${1993+index}",25f,110f,620f,true);line("SERVICE MANUAL",28f,160f,560f,true)
                    for(j in 0..12)line("Body maintenance instructions $j",10f,40f,420f-j*16f)
                };doc.save(file)}
                hashes+=hash(file)
            }
            val good=File(folder,"Isuzu Trooper readable service manual.pdf");good.writeBytes(File(folder,"345451.pdf").readBytes());owned+=good
            val io=LocalSortBackend(root,{require(DownloadsSortAccess.allowed(context))},{},true);val base=SortedRenaming.plan(io)
            assertEquals(7,base.moves.size);val selected=base.moves.map{it.source.id}.toSet();var calls=0
            val result=SorterService.protect(context,SorterWorkPolicy.QUEUE_RUN_MS) {
                engine=LiteRtAiEngine(File(ModelFiles.dataEaterDirectory(),"Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm"),context.cacheDir,true);engine!!.load()
                PdfFolderReview(cache,io.root,"synthetic-qwen-layout").run(base,selected,{_,_->}) {move->
                    val evidence=LocalPdfEvidence.read(context,io,move.source,true,null)
                    assertTrue(evidence.text.startsWith("Likely document headings"));assertTrue(evidence.text.indexOf("ISUZU TROOPER")<evidence.text.indexOf("Page text:"))
                    val images=ScopedPdfExcerpt.coverImages(context,io,move.source,evidence.sha256)
                    assertEquals(1,images.size);assertTrue(images.single().startsWith("data:image/jpeg;base64,"))
                    val entry=ActionPacks.Entry("pdf",move.source.name,false,move.source.size,move.source.modified)
                    val proposal=PdfNames.suggest(evidence.text,entry,"a1"){prompt,emit->calls++;engine!!.generate(prompt,AnswerMode.PDF_NAME,onNewText=emit)}
                    proposal?.let{move.copy(name=it.getString("name"),evidenceSha256=evidence.sha256)} to ""
                }
            }
            assertTrue("Real model produced too few reliable names",result.plan.moves.size>3)
            val cached=PdfFolderReview(cache,io.root,"synthetic-qwen-layout");assertEquals(0,cached.pending(base.moves))
            val again=cached.run(base,selected,{_,_->}){error("Checkpoint repeated model work")};assertEquals(result.plan.moves,again.plan.moves)
            result.plan.moves.forEach{owned+=File(folder,it.name)}
            val done=SorterService.protect(context){SortedRenaming.run(result.plan,io)}
            assertNull(done.problem);assertTrue(done.moved.size>3);assertTrue(good.exists());assertFalse(File(root,"Sorted").exists())
            for(file in folder.listFiles()!!.filter{it.isFile})assertTrue(hash(file) in hashes)
            i.sendStatus(0,android.os.Bundle().apply{putString("stream","Seven synthetic PDFs queued; layout-ranked cover text and bounded cover rendering verified; real Qwen renamed ${done.moved.size} in place, cached resume made zero extra model calls; good name and hashes preserved. Calls=$calls\n")})
        } finally {
            engine?.close()
            for(file in owned)if(file.isFile){require(hash(file) in hashes);require(file.delete())}
            for(dir in listOf(folder,root,outer))if(dir.isDirectory && dir.list()?.isEmpty()==true)require(dir.delete())
            cache.listFiles().orEmpty().forEach{require(it.parentFile==cache && it.isFile);require(it.delete())};require(cache.delete())
        }
    }
}
