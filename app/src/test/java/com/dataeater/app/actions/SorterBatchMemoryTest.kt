package com.dataeater.app.actions

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class SorterBatchMemoryTest {
    private fun plan(count:Int):RepeatSortPlanning.Plan {
        val nodes=(1..count).map{SortedExecution.Node("/fixture/$it","doc-$it.txt",false,12,100)}
        return RepeatSortPlanning.Plan(RepeatSortPlanning.Inventory(nodes,null,emptyList(),emptyMap()),nodes.map{SortedExecution.Move(it,"Documents")},emptyMap(),0,0)
    }
    private fun withMemory(block:(File)->Unit){val dir=Files.createTempDirectory("sorter-batch").toFile();try{block(dir)}finally{dir.deleteRecursively()}}
    @Test fun thirtyOneCandidatesRequireThreeUserConfirmedBatches()=withMemory{dir->
        val all=plan(31);var m=SorterBatchMemory(dir,"scope");m.observe(all.moves)
        for(size in listOf(15,15,1)) {
            val batch=m.batch(all);assertEquals(size,batch.moves.size)
            m.record(batch.moves.map{it.source},"changed")
            m=SorterBatchMemory(dir,"scope")
        }
        assertTrue(m.batch(all).moves.isEmpty());assertEquals(SorterBatchMemory.Stats(31,31,31),m.stats())
    }
    @Test fun uncheckedFilesAreRememberedWithoutApplyingTheirChanges()=withMemory{dir->
        val all=plan(16);val m=SorterBatchMemory(dir,"scope");m.observe(all.moves);val offered=m.batch(all)
        val checked=offered.moves.drop(1).map{it.source.id}.toSet();val chosen=SorterBatchMemory.chosen(offered,checked)
        assertEquals(14,chosen.moves.size);assertFalse(chosen.moves.any{it.source==all.moves.first().source})
        m.record(offered.moves.take(1).map{it.source},"kept");m.record(chosen.moves.map{it.source},"changed")
        val reopened=SorterBatchMemory(dir,"scope");assertEquals(SorterBatchMemory.Stats(15,16,14),reopened.stats())
        assertEquals(all.moves.last(),reopened.batch(all).moves.single())
    }
    @Test fun unknownSelectionsOrUnboundedPlansCannotBeConfirmed() {
        for((p,ids) in listOf(plan(1) to setOf("other"),plan(16) to emptySet())) {
            try{SorterBatchMemory.chosen(p,ids);fail("Invalid selection accepted")}catch(_:IllegalArgumentException){}
        }
        assertTrue(SorterBatchMemory.chosen(plan(15),emptySet()).moves.isEmpty())
    }
    @Test fun uncertainFilesDoNotBlockLaterFilesAndSourceScopesStaySeparate()=withMemory{dir->
        val all=plan(16);val a=SorterBatchMemory(dir,"source-a");a.observe(all.moves)
        a.record(a.batch(all).moves.map{it.source},"uncertain")
        assertEquals(1,a.batch(all).moves.size);assertEquals(15,a.stats().reviewed)
        val b=SorterBatchMemory(dir,"source-b");b.observe(all.moves);assertEquals(15,b.batch(all).moves.size);assertEquals(0,b.stats().reviewed)
    }
    @Test fun changedMetadataCreatesNewCandidateAndGonePendingDoesNotInflateRemaining()=withMemory{dir->
        val all=plan(2);val m=SorterBatchMemory(dir,"scope");m.observe(all.moves);m.record(listOf(all.moves.first().source),"kept")
        val altered=all.moves.first().copy(source=all.moves.first().source.copy(modified=101))
        m.observe(listOf(altered));assertEquals(SorterBatchMemory.Stats(1,2,0),m.stats());assertEquals(altered,m.batch(all.copy(moves=listOf(altered))).moves.single())
    }
    @Test fun failedPersistentDecisionNeverUpdatesLiveOrSavedProgress()=withMemory{dir->
        val all=plan(1);val m=SorterBatchMemory(dir,"scope");m.observe(all.moves)
        val record=dir.listFiles()!!.single();val temp=File(dir,record.name+".tmp");assertTrue(temp.mkdir());File(temp,"block").writeText("fixture")
        try{m.record(all.moves.map{it.source},"changed");fail("Write unexpectedly succeeded")}catch(_:java.io.IOException){}
        assertEquals(SorterBatchMemory.Stats(0,1,0),m.stats());assertEquals(m.stats(),SorterBatchMemory(dir,"scope").stats())
    }
    @Test fun unknownSourceOrCorruptLedgerFailsClosed()=withMemory{dir->
        val m=SorterBatchMemory(dir,"scope");m.observe(plan(1).moves)
        try{m.record(plan(2).moves.map{it.source},"changed");fail("Unknown source recorded")}catch(_:IllegalArgumentException){}
        assertEquals(0,m.stats().reviewed)
        dir.listFiles()!!.single().writeText("[{\"id\":\"bad\",\"state\":\"changed\"}]")
        try{SorterBatchMemory(dir,"scope");fail("Malformed ledger accepted")}catch(_:IllegalArgumentException){}
    }
    @Test fun freshSessionReviewsAll160AndReopenedSessionKeepsOnlyItsOwnProgress()=withMemory{dir->
        val all=plan(160);val first=FileReviewSession(dir,"chat-a");val m=SorterBatchMemory(first.progress,"source");m.observe(all.moves)
        m.record(m.batch(all).moves.map{it.source},"kept")
        assertEquals(15,SorterBatchMemory(FileReviewSession(dir,"chat-a").progress,"source").stats().reviewed)
        val n=SorterBatchMemory(FileReviewSession(dir,"chat-b").progress,"source");n.observe(all.moves)
        assertEquals(SorterBatchMemory.Stats(0,160,0),n.stats());assertEquals(15,n.batch(all).moves.size)
    }
    @Test fun renamedResultDoesNotReenterSameSessionButChangedFileDoes()=withMemory{dir->
        val source=plan(1).moves.single();val m=SorterBatchMemory(dir,"scope");m.observe(listOf(source))
        val result=source.source.copy(id="/fixture/Renamed.pdf",name="Renamed.pdf")
        m.recordChanged(listOf(source.source to result))
        val reopened=SorterBatchMemory(dir,"scope");reopened.observe(listOf(source.copy(source=result)))
        assertEquals(SorterBatchMemory.Stats(1,1,1),reopened.stats())
        assertTrue(reopened.batch(plan(1).copy(moves=listOf(source.copy(source=result)))).moves.isEmpty())
        val altered=source.copy(source=result.copy(modified=200));reopened.observe(listOf(altered))
        assertEquals(altered,reopened.batch(plan(1).copy(moves=listOf(altered))).moves.single())
    }

}
