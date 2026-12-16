package com.dataeater.app.actions

import java.io.File
import java.nio.file.Files
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SortOperationJournalTest {
    @get:Rule val temporary=TemporaryFolder()
    private class Crash:Error("Simulated process death")
    private val source get()=File(temporary.root,"scope").apply { mkdirs() }
    private val records get()=File(temporary.root,"records")
    private fun io(rename:Boolean=false,permission:()->Unit={})=LocalSortBackend(source,permission,{},rename)
    private fun journal(fault:(String)->Unit={})=SortOperationJournal(records,"invented-session-scope",fault=fault)
    private fun plan(io:LocalSortBackend,count:Int=1):List<SortedExecution.Move> {
        repeat(count) { File(source,"file$it.txt").writeText("invented bytes $it") }
        return io.children(io.root).filter { !it.directory }.sortedBy{it.name}.map { SortedExecution.Move(it,"Documents") }
    }
    private fun execute(journal:SortOperationJournal,io:LocalSortBackend,moves:List<SortedExecution.Move>,checkpoint:(SortOperationJournal.Step)->Unit={}) : SortOperationJournal.Batch {
        val batch=journal.begin(io,moves);io.observer=journal.observer(batch,io,checkpoint,{_,_->},{})
        try { return journal.finish(batch.id,SortedExecution.run(io.root,moves,io)) }
        finally { io.observer=null }
    }
    @Test fun intentIsDurableBeforeMoveAndReopeningNeverExecutes() {
        val io=io();val moves=plan(io);val j=journal { if(it=="intent")throw Crash() }
        try { execute(j,io,moves);fail("Crash not injected") } catch(_:Crash){}
        val reopened=journal();assertEquals("intent",reopened.last()!!.steps.single().state)
        assertTrue(File(source,"file0.txt").isFile);assertFalse(File(source,"Sorted/Documents/file0.txt").exists())
        assertEquals("not_moved",reopened.recover(io)!!.steps.single().state);assertTrue(File(source,"file0.txt").isFile)
    }
    @Test fun crashAfterMoveRecoversWithoutRepeatingAndUpdatesSessionMemory() {
        val io=io();val moves=plan(io);val memory=SorterBatchMemory(File(temporary.root,"memory"),"scope");memory.observe(moves)
        try { execute(journal { if(it=="applied")throw Crash() },io,moves);fail("Crash not injected") } catch(_:Crash){}
        val j=journal();assertEquals("intent",j.last()!!.steps.single().state);assertFalse(File(source,"file0.txt").exists())
        val recovered=j.recover(io)!!;assertEquals("done",recovered.steps.single().state);j.syncMemory(io,memory)
        assertEquals(1,memory.stats().changed);assertEquals("invented bytes 0",File(source,"Sorted/Documents/file0.txt").readText())
        val bytes=File(source,"Sorted/Documents/file0.txt").readBytes();j.recover(io);j.syncMemory(io,memory);assertArrayEquals(bytes,File(source,"Sorted/Documents/file0.txt").readBytes());assertEquals(1,memory.stats().changed)
    }
    @Test fun committedMoveSurvivesFailureBeforeBatchMemorySave() {
        val io=io();val moves=plan(io)
        try { execute(journal { if(it=="committed")throw Crash() },io,moves);fail("Crash not injected") } catch(_:Crash){}
        val memory=SorterBatchMemory(File(temporary.root,"new-memory"),"scope");journal().syncMemory(io,memory);assertEquals(1,memory.stats().changed)
        assertEquals("done",journal().last()!!.steps.single().state)
    }
    @Test fun partialBatchRecoveryAccountsForEveryFile() {
        val io=io();val moves=plan(io,3);var calls=0
        try { execute(journal { if(it=="applied" && ++calls==2)throw Crash() },io,moves);fail("Crash not injected") } catch(_:Crash){}
        val j=journal();val recovered=j.recover(io)!!
        assertEquals(listOf("done","done","not_moved"),recovered.steps.map{it.state});assertTrue(File(source,"file2.txt").exists())
        assertEquals(2,File(source,"Sorted/Documents").listFiles()!!.size)
    }
    @Test fun journalFailureStopsBeforeAnyFileMove() {
        val io=io();val moves=plan(io);var writes=0
        val j=journal { if(it=="before_write" && ++writes==2)throw java.io.IOException("No storage") }
        val result=execute(j,io,moves);assertEquals("not_moved",result.steps.single().state);assertTrue(File(source,"file0.txt").exists());assertFalse(File(source,"Sorted/Documents/file0.txt").exists())
    }
    @Test fun ambiguousRecoveryBlocksAnotherBatchAndNeverOverwrites() {
        val io=io();val moves=plan(io)
        try { execute(journal { if(it=="applied")throw Crash() },io,moves) } catch(_:Crash){}
        File(source,"file0.txt").writeText("conflicting external file")
        val j=journal();assertTrue(j.recover(io)!!.needsCheck)
        try { j.begin(io,listOf(SortedExecution.Move(io.children(io.root).single{it.name=="file0.txt"},"Documents")));fail("Uncertain batch replaced") } catch(_:IllegalArgumentException){}
        assertEquals("conflicting external file",File(source,"file0.txt").readText());assertEquals("invented bytes 0",File(source,"Sorted/Documents/file0.txt").readText())
    }
    @Test fun explicitUndoRestoresOnlyVerifiedOriginalAndIsNotRepeated() {
        val io=io();val moves=plan(io);val j=journal();val completed=execute(j,io,moves);assertTrue(completed.undoable)
        val undone=j.undo(io,completed);assertEquals("undone",undone.steps.single().state);assertEquals("invented bytes 0",File(source,"file0.txt").readText())
        assertFalse(File(source,"Sorted/Documents/file0.txt").exists());assertTrue(File(source,"Sorted/Documents").isDirectory)
        try { j.undo(io,completed);fail("Old approval replayed") } catch(_:IllegalArgumentException){}
        val memory=SorterBatchMemory(File(temporary.root,"memory"),"scope");j.syncMemory(io,memory);assertEquals(0,memory.stats().changed);assertEquals(1,memory.stats().reviewed)
    }
    @Test fun undoRefusesOccupiedOriginalAndContinuesOtherSafeFiles() {
        val io=io();val moves=plan(io,2);val j=journal();val completed=execute(j,io,moves);File(source,"file0.txt").writeText("external")
        val result=j.undo(io,completed);assertEquals(listOf("done","undone"),result.steps.map{it.state});assertEquals("external",File(source,"file0.txt").readText());assertTrue(File(source,"Sorted/Documents/file0.txt").exists());assertTrue(File(source,"file1.txt").exists())
    }
    @Test fun modifiedBytesWithSameSizeAndDateCannotBeUndone() {
        val io=io();val j=journal();val completed=execute(j,io,plan(io));val step=completed.steps.single();val target=File(step.target!!)
        target.writeBytes(ByteArray(target.length().toInt()){42});require(target.setLastModified(step.result!!.modified))
        val result=j.undo(io,completed);assertEquals("done",result.steps.single().state);assertFalse(File(source,"file0.txt").exists());assertTrue(target.isFile)
    }
    @Test fun replacementWithIdenticalBytesAndDateCannotBeUndone() {
        val io=io();val j=journal();val completed=execute(j,io,plan(io));val step=completed.steps.single();val target=File(step.target!!);val original=File(source,"Sorted/Documents/held.txt")
        Files.move(target.toPath(),original.toPath());target.writeBytes(original.readBytes());require(target.setLastModified(step.result!!.modified))
        assertNotEquals(step.resultKey,io.fileKey(io.recordedNode(target.path)!!));val result=j.undo(io,completed);assertEquals("done",result.steps.single().state);assertFalse(File(source,"file0.txt").exists());assertTrue(original.isFile)
    }
    @Test fun interruptionDuringUndoIsResolvedByReadOnlyInspection() {
        val io=io();val base=journal();val completed=execute(base,io,plan(io))
        try { journal { if(it=="undo_applied")throw Crash() }.undo(io,completed);fail("Crash not injected") } catch(_:Crash){}
        assertEquals("undo_intent",journal().last()!!.steps.single().state);assertTrue(File(source,"file0.txt").exists())
        assertEquals("undone",journal().recover(io)!!.steps.single().state);assertFalse(File(source,"Sorted/Documents/file0.txt").exists())
    }
    @Test fun stoppedUndoNeverStartsAFileOperation() {
        val io=io();val j=journal();val completed=execute(j,io,plan(io))
        try { j.undo(io,completed,cancelled={throw CancellationException()});fail("Cancelled work ran") } catch(_:CancellationException){}
        assertTrue(File(source,"Sorted/Documents/file0.txt").exists());assertFalse(File(source,"file0.txt").exists())
    }
    @Test fun lostPermissionPreventsUndoAndRecoveryRemainsUncertain() {
        var allowed=true;val io=io(permission={check(allowed)});val j=journal();val completed=execute(j,io,plan(io));allowed=false
        val result=j.undo(io,completed);assertEquals("done",result.steps.single().state);assertFalse(File(source,"file0.txt").exists())
    }
    @Test fun rootMismatchAndSymlinkCannotRedirectUndo() {
        val io=io();val j=journal();val completed=execute(j,io,plan(io));val outside=temporary.newFolder("other")
        try { j.undo(LocalSortBackend(outside,{},{}),completed);fail("Another root accepted") } catch(_:IllegalArgumentException){}
        val docs=File(source,"Sorted/Documents");val held=File(source,"Sorted/Held");Files.move(docs.toPath(),held.toPath());Files.createSymbolicLink(docs.toPath(),outside.toPath())
        val result=j.undo(io,completed);assertEquals("done",result.steps.single().state);assertTrue(File(held,"file0.txt").exists());assertTrue(outside.listFiles()!!.isEmpty())
    }
    @Test fun sortedInPlaceRenameHasTheSameRecoveryAndUndoContract() {
        val io=io(true);val pdf=File(source,"34545.pdf").apply{writeText("synthetic PDF")};val original=io.children(io.root).single()
        val move=SortedExecution.Move(original,".","Invented manual.pdf",io.contentHash(original));val j=journal();val batch=j.begin(io,listOf(move));io.observer=j.observer(batch,io,{}, {_,_->},{})
        val plan=SortedRenaming.plan(io).copy(moves=listOf(move));val result=try{SortedRenaming.run(plan,io)}finally{io.observer=null};val completed=j.finish(batch.id,result)
        assertFalse(pdf.exists());assertTrue(File(source,"Invented manual.pdf").exists());j.undo(io,completed);assertEquals("synthetic PDF",pdf.readText());assertFalse(File(source,"Sorted").exists())
    }
    @Test fun malformedOrOversizedJournalIsRejectedWithoutTouchingSources() {
        val io=io();val j=journal();val moves=plan(io);j.begin(io,moves);val record=records.listFiles()!!.single()
        for(text in listOf("{bad}"," ".repeat(262145))) {
            record.writeText(text);try{journal().last();fail("Invalid record read")}catch(_:Exception){}
            assertTrue(File(source,"file0.txt").isFile)
        }
    }
    @Test fun recordedConfirmationBridgeCheckpointsEachMoveAndSkipsExistingNames() {
        val io=io();val moves=plan(io,2)
        File(source,"Sorted/Documents").mkdirs()
        File(source,"Sorted/Documents/file0.txt").writeText("existing destination")
        val memory=SorterBatchMemory(File(temporary.root,"memory"),"scope");memory.observe(moves)
        val proposed=RepeatSortPlanning.Plan(RepeatSortPlanning.inventory(io.root,io),moves,emptyMap(),0,1)
        val updates=mutableListOf<Pair<Int,Int>>()
        val result=RecordedSortExecution.run(proposed,io,journal(),memory,{}, {i,n->updates+=i to n})
        assertNull(result.problem);assertNull(io.observer)
        assertEquals(listOf("kept","done"),journal().last()!!.steps.map{it.state})
        assertEquals(2,memory.stats().reviewed);assertEquals(1,memory.stats().changed)
        assertEquals("existing destination",File(source,"Sorted/Documents/file0.txt").readText())
        assertEquals(listOf(2 to 2),updates)
    }
    @Test fun unselectedBatchCreatesNoJournalAndMovesNothing() {
        val io=io();val moves=plan(io);val memory=SorterBatchMemory(File(temporary.root,"memory"),"scope");memory.observe(moves)
        val base=RepeatSortPlanning.Plan(RepeatSortPlanning.inventory(io.root,io),moves,emptyMap(),0,1)
        val selected=SorterBatchMemory.chosen(base,emptySet())
        assertTrue(RecordedSortExecution.run(selected,io,journal(),memory,{}, {_,_->error("Unexpected progress")}).moved.isEmpty())
        assertNull(journal().last());assertTrue(File(source,"file0.txt").isFile)
    }
    @Test fun deletedHistoricalDestinationDoesNotBlockCommittedMemoryRepair() {
        val io=io();val j=journal();execute(j,io,plan(io))
        File(source,"Sorted/Documents/file0.txt").delete();File(source,"Sorted/Documents").delete()
        val memory=SorterBatchMemory(File(temporary.root,"memory"),"scope");j.syncMemory(io,memory)
        assertEquals(1,memory.stats().changed)
        val result=j.undo(io,j.last()!!);assertEquals("done",result.steps.single().state)
        assertFalse(File(source,"file0.txt").exists())
    }
    @Test fun stoppedBeforeHashingLeavesSourceAndNoApprovalToReplay() {
        val io=io();val moves=plan(io);val j=journal();val batch=j.begin(io,moves)
        io.observer=j.observer(batch,io,{}, {_,_->},{throw CancellationException()})
        val result=try{SortedExecution.run(io.root,moves,io)}finally{io.observer=null}
        assertNotNull(result.problem);j.finish(batch.id,result)
        assertEquals("not_moved",j.last()!!.steps.single().state)
        assertTrue(File(source,"file0.txt").exists());assertFalse(File(source,"Sorted/Documents/file0.txt").exists())
    }
    @Test fun filesAboveDigestLimitMoveButAreNotAutomaticallyUndoable() {
        val io=io();val large=File(source,"large.txt")
        java.io.RandomAccessFile(large,"rw").use{it.setLength(PdfNames.MAX_FILE_BYTES+1)}
        val sourceNode=io.children(io.root).single();val j=journal();val completed=execute(j,io,listOf(SortedExecution.Move(sourceNode,"Documents")))
        assertEquals("done",completed.steps.single().state);assertNull(completed.steps.single().sha256);assertFalse(completed.undoable)
        try{j.undo(io,completed);fail("Unhashed file undone")}catch(_:IllegalArgumentException){}
        assertEquals(PdfNames.MAX_FILE_BYTES+1,File(source,"Sorted/Documents/large.txt").length())
    }
}
