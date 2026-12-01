package com.dataeater.app.actions

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

class PdfFolderReviewTest {
    private fun hash(f:File)=MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString(""){"%02x".format(it)}
    @Test fun sevenFilesContinuePastUncertainFirstThreeAndResumeWithoutAnotherModelCall()=runBlocking {
        val root=Files.createTempDirectory("pdf-queue").toFile();val cache=Files.createTempDirectory("pdf-checkpoint").toFile()
        try {
            for(i in 1..7)File(root,"34545$i.pdf").writeText("Service Manual $i")
            val io=LocalSortBackend(root,{}, {},true);val base=SortedRenaming.plan(io);val selected=base.moves.map{it.source.id}.toSet();var calls=0
            val q=PdfFolderReview(cache,io.root,"model-a");val result=q.run(base,selected,{_,_->},0){move->
                calls++;if(calls<=3)null to "uncertain" else move.copy(name="Service Manual $calls.pdf",evidenceSha256=hash(File(move.source.id))) to ""
            }
            assertEquals(7,calls);assertEquals(4,result.plan.moves.size)
            val again=PdfFolderReview(cache,io.root,"model-a");assertEquals(0,again.pending(base.moves))
            assertEquals(result.plan.moves,again.run(base,selected,{_,_->},0){error("Unchanged PDF analysed twice")}.plan.moves)
            again.retryUncertain(base.moves);assertEquals(3,again.pending(base.moves))
            assertEquals(7,PdfFolderReview(cache,io.root,"different-model").pending(base.moves))
        }finally{root.deleteRecursively();cache.deleteRecursively()}
    }
    @Test fun interruptionKeepsCompletedCheckpointButNeverAnApproval()=runBlocking {
        val root=Files.createTempDirectory("pdf-queue").toFile();val cache=Files.createTempDirectory("pdf-checkpoint").toFile()
        try {
            for(i in 1..4)File(root,"34545$i.pdf").writeText("Service Manual $i")
            val io=LocalSortBackend(root,{}, {},true);val base=SortedRenaming.plan(io);val selected=base.moves.map{it.source.id}.toSet();var calls=0
            try{PdfFolderReview(cache,io.root,"m").run(base,selected,{_,_->},0){move->if(++calls==2)throw CancellationException("pause");move.copy(name="Service Manual $calls.pdf",evidenceSha256=hash(File(move.source.id))) to ""};fail("Did not pause")}catch(_:CancellationException){}
            val resumed=PdfFolderReview(cache,io.root,"m");assertEquals(3,resumed.pending(base.moves));assertEquals(4,root.listFiles()!!.size)
            val text=cache.listFiles()!!.single().readText();assertFalse(text.contains("approval"));assertFalse(text.contains("first_pages"))
        }finally{root.deleteRecursively();cache.deleteRecursively()}
    }
    @Test fun sameSizeSameTimestampChangeStillInvalidatesCachedTitle()=runBlocking {
        val root=Files.createTempDirectory("pdf-queue").toFile();val cache=Files.createTempDirectory("pdf-checkpoint").toFile()
        try {
            val file=File(root,"34545.pdf").apply{writeText("Title AAA")};val io=LocalSortBackend(root,{}, {},true);val base=SortedRenaming.plan(io);val selected=setOf(file.path)
            val q=PdfFolderReview(cache,io.root,"m")
            q.run(base,selected,{_,_->},0){move->move.copy(name="Title AAA.pdf",evidenceSha256=hash(file)) to ""}
            val timestamp=file.lastModified();file.writeText("Title BBB");assertTrue(file.setLastModified(timestamp))
            var calls=0
            val fresh=q.run(base,selected,{_,_->},0,validate={move,h->io.verifyEvidence(move.source,h)}){move->calls++;move.copy(name="Title BBB.pdf",evidenceSha256=hash(file)) to ""}
            assertEquals(1,calls);assertEquals("Title BBB.pdf",fresh.plan.moves.single().name)
        }finally{root.deleteRecursively();cache.deleteRecursively()}
    }
    @Test fun sessionDeadlineDoesNotMarkUnfinishedFileAsReviewed()=runBlocking {
        val root=Files.createTempDirectory("pdf-queue").toFile();val cache=Files.createTempDirectory("pdf-checkpoint").toFile()
        try {
            val file=File(root,"34545.pdf").apply{writeText("Service Manual")};val io=LocalSortBackend(root,{}, {},true);val base=SortedRenaming.plan(io)
            try{withTimeout(100){PdfFolderReview(cache,io.root,"m").run(base,setOf(file.path),{_,_->},0){delay(5_000);null to ""}};fail("Session deadline ignored")}catch(_:TimeoutCancellationException){}
            assertEquals(1,PdfFolderReview(cache,io.root,"m").pending(base.moves))
        }finally{root.deleteRecursively();cache.deleteRecursively()}
    }
    @Test fun metadataChangesInvalidateCheckpointAndCachedNamesCannotOverwrite()=runBlocking {
        val root=Files.createTempDirectory("pdf-queue").toFile();val cache=Files.createTempDirectory("pdf-checkpoint").toFile()
        try {
            val file=File(root,"34545.pdf").apply{writeText("Service Manual")};val io=LocalSortBackend(root,{}, {},true);val base=SortedRenaming.plan(io);val selected=setOf(file.path)
            val q=PdfFolderReview(cache,io.root,"m");val result=q.run(base,selected,{_,_->},0){move->move.copy(name="Service Manual.pdf",evidenceSha256=hash(file)) to ""}
            File(root,"Service Manual.pdf").writeText("existing")
            assertTrue(q.result(SortedRenaming.plan(io),selected).plan.moves.isEmpty())
            assertNotNull(SortedRenaming.run(result.plan,io).problem)
            file.writeText("changed source contents");assertEquals(2,q.pending(SortedRenaming.plan(io).moves))
        }finally{root.deleteRecursively();cache.deleteRecursively()}
    }
}
