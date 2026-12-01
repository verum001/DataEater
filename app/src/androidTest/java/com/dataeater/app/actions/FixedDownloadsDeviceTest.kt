package com.dataeater.app.actions

import androidx.test.platform.app.InstrumentationRegistry
import com.dataeater.app.ai.AnswerMode
import com.dataeater.app.ai.LiteRtAiEngine
import com.dataeater.app.ai.ModelFiles
import com.dataeater.app.modules.PackContainers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE

/** Opt-in: only two uniquely named synthetic files may enter the model or execution plan. */
class FixedDownloadsDeviceTest {
    @Test fun localAiMovesOnlyOwnedFixturesIntoActualDownloadsSorted() = runBlocking {
        val instrumentation=InstrumentationRegistry.getInstrumentation();val context=instrumentation.targetContext
        val token=InstrumentationRegistry.getArguments().getString("fixedDownloadsToken")
        assumeTrue(token!=null);require(Regex("[a-f0-9]{8}").matches(requireNotNull(token)))
        assertEquals("com.dataeater.app",context.packageName);assertTrue(DownloadsSortAccess.allowed(context))
        context.startActivity(android.content.Intent(context,com.dataeater.app.MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        val io=DownloadsSortAccess.open(context);val root=File(io.root)
        assertEquals(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS).canonicalFile,root)
        val names=listOf("DataEater-fixed-test-$token-manual.pdf","DataEater-fixed-test-$token-notes.txt")
        val data=names.associateWith { "Disposable DataEater Downloads test: $it\n".toByteArray() }
        val before=io.children(io.root)
        val sorted=before.singleOrNull{ActionPacks.folded(it.name)=="sorted"}
        val sortedDir=sorted?.let{File(it.id)} ?: File(root,"Sorted")
        val sortedBefore=if(sorted!=null)io.children(sorted.id) else emptyList()
        val docs=sortedBefore.singleOrNull{ActionPacks.folded(it.name)=="documents"}
        val docsDir=docs?.let{File(it.id)} ?: File(sortedDir,"Documents")
        val docsBefore=if(docs!=null)io.children(docs.id) else emptyList()
        names.forEach { require(!File(root,it).exists() && !File(docsDir,it).exists()) }
        val owned=mutableListOf<File>();var engine:LiteRtAiEngine?=null
        try {
            names.forEach { name -> val file=File(root,name);Files.write(file.toPath(),data.getValue(name),CREATE_NEW,WRITE);owned+=file }
            val container=File.createTempFile("fixed-downloads-pack-",".dataeater",context.cacheDir)
            val pack=try { context.assets.open("packs/downld_sorter.dataeater").use { input -> container.outputStream().use{input.copyTo(it)} };PackContainers.read(container).pack()!! } finally {require(container.delete())}
            val all=RepeatSortPlanning.inventory(io.root,io)
            val isolated=all.copy(roots=all.roots.filter{it.name in names || ActionPacks.folded(it.name)=="sorted"})
            val model=File(ModelFiles.dataEaterDirectory(),"Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm");require(model.isFile)
            engine=LiteRtAiEngine(model,context.cacheDir,true);engine.load()
            val active=requireNotNull(engine)
            val plan=RepeatSortPlanning.generate(pack,isolated,setOf("folder.read_metadata","folder.organise")) { prompt,emit ->
                assertTrue(names.all{prompt.contains(it)})
                withTimeout(90_000){active.generate(prompt,AnswerMode.ACTION_PLAN,onNewText=emit)}
            }
            assertEquals(2,plan.moves.size);assertTrue(names.all{File(root,it).readBytes().contentEquals(data.getValue(it))})
            RepeatSortPlanning.validateCurrent(isolated,RepeatSortPlanning.inventory(io.root,io).let{it.copy(roots=it.roots.filter{n->n.name in names || ActionPacks.folded(n.name)=="sorted"})})
            val result=SortedExecution.run(io.root,plan.moves,io)
            names.forEach { owned+=File(docsDir,it) }
            assertNull(result.problem);assertEquals(2,result.moved.size)
            names.forEach { assertFalse(File(root,it).exists());assertArrayEquals(data.getValue(it),File(docsDir,it).readBytes()) }
            fun identities(nodes:List<SortedExecution.Node>)=nodes.filter{it.name !in names}.map{if(it.directory)it.copy(size=0,modified=0)else it}.sortedBy{it.id}
            assertEquals(identities(before).filter{ActionPacks.folded(it.name)!="sorted"},identities(io.children(io.root)).filter{ActionPacks.folded(it.name)!="sorted"})
            assertEquals(identities(docsBefore),identities(io.children(docsDir.path)))
            instrumentation.sendStatus(0,android.os.Bundle().apply{putString("stream","Fixed Downloads: two synthetic local-AI moves, hashes preserved; other root/category metadata unchanged; backend=${active.backendInUse}\n")})
        } finally {
            engine?.close()
            names.forEach { name -> for(file in listOf(File(root,name),File(docsDir,name))) {
                if(file.exists()) {require(file.readBytes().contentEquals(data.getValue(name)));require(file.delete())}
            } }
            if(docs==null && docsDir.isDirectory && docsDir.list()?.isEmpty()==true)require(docsDir.delete())
            if(sorted==null && sortedDir.isDirectory && sortedDir.list()?.isEmpty()==true)require(sortedDir.delete())
        }
    }
}
