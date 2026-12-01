package com.dataeater.app.actions

import androidx.test.platform.app.InstrumentationRegistry
import com.dataeater.app.ai.AnswerMode
import com.dataeater.app.ai.LiteRtAiEngine
import com.dataeater.app.ai.ModelFiles
import com.dataeater.app.modules.PackContainers
import com.dataeater.app.ocr.OcrLanguage
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font

/** Only two synthetic PDFs enter content parsing/model/plans. Never sorts owner files. */
class SemanticPdfDeviceTest {
    @Test fun localModelUnderstandsRenamesAndMovesSelectedSyntheticPdfs() = runBlocking {
        val instrument=InstrumentationRegistry.getInstrumentation();val context=instrument.targetContext
        val token=InstrumentationRegistry.getArguments().getString("semanticPdfToken");assumeTrue(token!=null)
        require(Regex("[a-f0-9]{8}").matches(requireNotNull(token)));assertEquals("com.dataeater.app",context.packageName)
        context.startActivity(android.content.Intent(context,com.dataeater.app.MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        val io=DownloadsSortAccess.open(context);val root=File(io.root)
        val names=listOf("34545$token.pdf","34546$token.pdf")
        val before=io.children(io.root);val sorted=before.singleOrNull{ActionPacks.folded(it.name)=="sorted"}
        val sortedDir=sorted?.let{File(it.id)} ?: File(root,"Sorted")
        val dirsBefore=if(sorted!=null)io.children(sorted.id) else emptyList()
        val contentsBefore=dirsBefore.filter{it.directory && it.name in PdfUnderstanding.folders}.associate{it.id to io.children(it.id)}
        require(names.none{File(root,it).exists()})
        val sourceHashes=mutableMapOf<String,String>();val created=mutableListOf<File>();var engine:LiteRtAiEngine?=null
        fun digest(file:File)=MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString(""){"%02x".format(it)}
        try {
            com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(context)
            val manual=File(root,names[0]);require(manual.createNewFile());created+=manual
            PDDocument().use{doc->val page=PDPage();doc.addPage(page);PDPageContentStream(doc,page).use{out->out.beginText();out.setFont(PDType1Font.HELVETICA_BOLD,18f);out.newLineAtOffset(40f,730f);out.showText("ISUZU TROOPER 1994 SERVICE MANUAL");out.newLineAtOffset(0f,-40f);out.setFont(PDType1Font.HELVETICA,12f);out.showText("Repair and maintenance instructions. Engine service procedure.");out.endText()};doc.save(manual)}
            val invoice=File(root,names[1]);require(invoice.createNewFile());created+=invoice
            val doc=android.graphics.pdf.PdfDocument()
            val bitmap=android.graphics.Bitmap.createBitmap(600,800,android.graphics.Bitmap.Config.ARGB_8888)
            try {
                val canvas=android.graphics.Canvas(bitmap);canvas.drawColor(android.graphics.Color.WHITE)
                val paint=android.graphics.Paint().apply{color=android.graphics.Color.BLACK;textSize=40f;isAntiAlias=true}
                canvas.drawText("INVOICE 2024",40f,80f,paint);paint.textSize=28f
                canvas.drawText("Acme Company",40f,150f,paint);canvas.drawText("Payment due for purchased goods",40f,210f,paint)
                val page=doc.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(600,800,1).create())
                page.canvas.drawBitmap(bitmap,0f,0f,null);doc.finishPage(page);invoice.outputStream().use(doc::writeTo)
            } finally {doc.close();bitmap.recycle()}
            created.forEach{sourceHashes[it.path]=digest(it)}
            val container=File.createTempFile("semantic-test-pack-",".dataeater",context.cacheDir)
            val pack=try{context.assets.open("packs/downld_sorter.dataeater").use{input->container.outputStream().use{input.copyTo(it)}};PackContainers.read(container).pack()!!}finally{container.delete()}
            val all=RepeatSortPlanning.inventory(io.root,io);val inventory=all.copy(roots=all.roots.filter{it.name in names || ActionPacks.folded(it.name)=="sorted"})
            val base=RepeatSortPlanning.generate(pack,inventory,setOf("folder.read_metadata","folder.organise"),useTypeModel=false){_,_->error("No AI needed for file extensions")}
            engine=LiteRtAiEngine(File(ModelFiles.dataEaterDirectory(),"Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm"),context.cacheDir,true);engine.load();val active=requireNotNull(engine)
            val selected=base.moves.map{it.source.id}.toSet();var ocrPages=0
            val result=PdfUnderstanding.improve(base,selected,true,read={source->val evidence=LocalPdfEvidence.read(context,io,source,true,if(source.name==names[1])OcrLanguage.ENGLISH else null){ocrPages++};assertTrue(evidence.text.isNotBlank());evidence.text to evidence.sha256},nameInfer={prompt,emit->withTimeout(90_000){active.generate(prompt,AnswerMode.PDF_NAME,onNewText={chunk->emit(chunk)})}}){prompt,emit->withTimeout(90_000){active.generate(prompt,AnswerMode.PDF_TOPIC,onNewText=emit)}}
            assertTrue("The scanned fixture must actually use OCR",ocrPages>=1)
            instrument.sendStatus(0,android.os.Bundle().apply{putString("stream","Synthetic PDF suggestions: " + result.plan.moves.joinToString { "${it.source.name} -> ${it.folder}/${it.name}" } + "; notes="+result.notes.joinToString()+"\n")})
            assertEquals(2,result.plan.moves.size);assertTrue(result.plan.moves.all{it.name!=it.source.name && it.evidenceSha256!=null})
            assertEquals("Manuals",result.plan.moves.single{it.source.name==names[0]}.folder)
            assertEquals("Finance",result.plan.moves.single{it.source.name==names[1]}.folder)
            result.plan.moves.forEach { move ->
                val dir=dirsBefore.singleOrNull{ActionPacks.folded(it.name)==ActionPacks.folded(move.folder)}?.let{File(it.id)} ?: File(sortedDir,move.folder)
                val target=File(dir,move.name);require(!target.exists());created+=target
            }
            val moved=SortedExecution.run(io.root,result.plan.moves,io);assertNull(moved.problem);assertEquals(2,moved.moved.size)
            result.plan.moves.forEach{move->val folder=io.named(io.named(io.root,"Sorted")!!.id,move.folder)!!;val target=File(folder.id,move.name);created+=target;assertEquals(sourceHashes.getValue(move.source.id),digest(target));assertFalse(File(move.source.id).exists())}
            fun identities(nodes:List<SortedExecution.Node>)=nodes.filter{it.name !in names && it.id !in created.map { file -> file.path }}.map{if(it.directory)it.copy(size=0,modified=0)else it}.sortedBy{it.id}
            assertEquals(identities(before).filter{ActionPacks.folded(it.name)!="sorted"},identities(io.children(io.root)).filter{ActionPacks.folded(it.name)!="sorted"})
            contentsBefore.forEach{(id,old)->assertEquals(identities(old),identities(io.children(id)))}
            instrument.sendStatus(0,android.os.Bundle().apply{putString("stream","Semantic PDFs: selectable manual + scanned invoice/OCR; evidence-bound new names and Manuals/Finance categories; two verified moves; original contents preserved; backend=${active.backendInUse}\n")})
        } finally {
            engine?.close()
            // Only files whose bytes match one of the owned synthetic originals may be removed.
            for(file in created.distinct())if(file.isFile){require(digest(file) in sourceHashes.values || (sourceHashes.isEmpty() && file.name in names));require(file.delete())}
            for(folder in PdfUnderstanding.folders) {
                val dir=dirsBefore.singleOrNull{ActionPacks.folded(it.name)==ActionPacks.folded(folder)}?.let{File(it.id)} ?: File(sortedDir,folder)
                if(dirsBefore.none{it.id==dir.path} && dir.isDirectory && dir.list()?.isEmpty()==true)require(dir.delete())
            }
            if(sorted==null && sortedDir.isDirectory && sortedDir.list()?.isEmpty()==true)require(sortedDir.delete())
        }
    }
}
