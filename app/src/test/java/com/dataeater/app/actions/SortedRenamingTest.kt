package com.dataeater.app.actions

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

class SortedRenamingTest {
    private fun hash(file:File)=MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString(""){"%02x".format(it)}
    @Test fun sortedScopesIncludeDescendantsButNotSimilarNames() {
        assertTrue(FileSorterRoot.isSorted("primary:Download/Sorted"));assertTrue(FileSorterRoot.isSorted("primary:Download/Sorted/Manuals"))
        assertFalse(FileSorterRoot.isSorted("primary:Download/SortedStuff"))
    }
    @Test fun allPdfNamesArePlannedWithoutChangingStructure() {
        val root=Files.createTempDirectory("sorted-review").toFile()
        try {
            File(root,"Manuals").mkdir();File(root,"Manuals/34545we3.pdf").writeText("synthetic")
            File(root,"Manuals/Isuzu Trooper service manual.pdf").writeText("keep")
            File(root,"clear notes.txt").writeText("keep")
            val io=LocalSortBackend(root,{}, {},true);val plan=SortedRenaming.plan(io)
            assertTrue(plan.renameOnly);assertEquals(setOf("34545we3.pdf","Isuzu Trooper service manual.pdf"),plan.moves.map{it.source.name}.toSet());assertTrue(plan.moves.all{it.folder=="Manuals"})
            try{io.create(io.root,"Sorted");fail("Created nested Sorted")}catch(_:IllegalArgumentException){}
        } finally {root.deleteRecursively()}
    }
    @Test fun reviewedNamesStayInTheirExistingDirectoryAndGoodFilesStayUntouched()=runBlocking {
        val root=Files.createTempDirectory("sorted-review").toFile()
        try {
            File(root,"Manuals").mkdir();val file=File(root,"Manuals/34545.pdf").apply{writeText("synthetic")}
            val good=File(root,"Manuals/Clear service manual.pdf").apply{writeText("unchanged")}
            val io=LocalSortBackend(root,{}, {},true);val plan=SortedRenaming.plan(io)
            val result=PdfUnderstanding.improve(plan.copy(moves=plan.moves.filter{it.source.id==file.path}),setOf(file.path),true,{"Isuzu Trooper Service Manual" to hash(file)},nameInfer={_,emit->emit("""{"title":"Isuzu Trooper Service Manual"}""")}){_,_->error("No topic/reorganisation request in rename-only mode")}
            val moved=SortedRenaming.run(result.plan,io)
            assertNull(moved.problem);assertEquals("synthetic",File(root,"Manuals/Isuzu Trooper Service Manual.pdf").readText())
            assertEquals("unchanged",good.readText());assertFalse(File(root,"Sorted").exists());assertFalse(file.exists())
        }finally{root.deleteRecursively()}
    }
    @Test fun changedPdfAndCollidingNameAreRejectedBeforeRename() {
        val root=Files.createTempDirectory("sorted-review").toFile()
        try {
            val source=File(root,"34545.pdf").apply{writeText("synthetic")};val io=LocalSortBackend(root,{}, {},true)
            val p=SortedRenaming.plan(io);val move=p.moves.single().copy(name="Service manual.pdf",evidenceSha256=hash(source));val plan=p.copy(moves=listOf(move))
            source.writeText("different");assertNotNull(SortedRenaming.run(plan,io).problem);assertTrue(source.exists())
            source.writeText("synthetic");val fresh=SortedRenaming.plan(io).copy(moves=listOf(move.copy(source=io.children(io.root).first{it.name=="34545.pdf"})))
            File(root,"Service manual.pdf").writeText("existing");assertNotNull(SortedRenaming.run(fresh,io).problem);assertEquals("existing",File(root,"Service manual.pdf").readText())
        }finally{root.deleteRecursively()}
    }
    @Test fun allUnclearPdfsAreOfferedToTheQueue() {
        val root=Files.createTempDirectory("sorted-review").toFile()
        try {for(i in 1..8)File(root,"34545$i.pdf").writeText("synthetic");assertEquals(8,SortedRenaming.plan(LocalSortBackend(root,{}, {},true)).moves.size)}finally{root.deleteRecursively()}
    }
    @Test fun all160PdfsAreReviewedRegardlessOfFilenameHeuristic() {
        val root=Files.createTempDirectory("sorted-count").toFile()
        try {
            for(i in 1..160)File(root,if(i<=39)"34545$i.pdf" else "Isuzu Trooper service manual chapter $i.pdf").writeText("fixture")
            val p=SortedRenaming.plan(LocalSortBackend(root,{}, {},true))
            assertEquals(160,p.inventory.roots.size);assertEquals(160,p.moves.size)
            val text=SortedRenaming.describe(p.inventory,p.moves.size,true)
            assertTrue(text.contains("PDFs found: 160"));assertTrue(text.contains("PDFs eligible for review: 160"))
        }finally{root.deleteRecursively()}
    }
    @Test fun sevenSubfolderLevelsAreInventoriedAndRenameStaysInPlace() {
        val root=Files.createTempDirectory("sorted-depth").toFile()
        try {
            val folder=File(root,"a/b/c/d/e/f/g");assertTrue(folder.mkdirs())
            val file=File(folder,"34545.pdf").apply{writeText("fixture")};val io=LocalSortBackend(root,{}, {},true);val p=SortedRenaming.plan(io)
            assertEquals(file.path,p.moves.single().source.id)
            val done=SortedRenaming.run(p.copy(moves=listOf(p.moves.single().copy(name="Service manual.pdf",evidenceSha256=hash(file)))),io)
            assertNull(done.problem);assertEquals("fixture",File(folder,"Service manual.pdf").readText());assertFalse(File(root,"Sorted").exists())
        }finally{root.deleteRecursively()}
    }
    @Test fun excessiveDepthFailsExplicitlyInsteadOfSilentlyMissingPdfs() {
        val root=Files.createTempDirectory("sorted-depth").toFile()
        try {
            assertTrue(File(root,(1..18).joinToString("/"){"d$it"}).mkdirs())
            try{SortedRenaming.plan(LocalSortBackend(root,{}, {},true));fail("Deep folders silently omitted")}catch(_:IllegalArgumentException){}
        }finally{root.deleteRecursively()}
    }

    @Test fun descriptiveLookingNameCanBeCorrectedWithVerifiedPageEvidence()=runBlocking {
        val root=Files.createTempDirectory("sorted-readable").toFile()
        try {
            val source=File(root,"Misleading readable title.pdf").apply{writeText("fixture")}
            val io=LocalSortBackend(root,{}, {},true);val base=SortedRenaming.plan(io)
            val result=PdfUnderstanding.improve(base,setOf(source.path),true,{"ISUZU Trooper Service Manual" to hash(source)},renameSelected=true,
                nameInfer={_,emit->emit("""{"title":"ISUZU Trooper Service Manual"}""")}){_,_->error("No reclassification in Sorted")}
            assertEquals(1,result.plan.moves.size)
            assertNull(SortedRenaming.run(result.plan,io).problem)
            assertFalse(source.exists());assertTrue(File(root,"ISUZU Trooper Service Manual.pdf").exists())
        }finally{root.deleteRecursively()}
    }

}
