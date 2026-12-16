package com.dataeater.app.actions

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

/** Uses only unique app-private fixtures; never scans Downloads or changes owner conversations. */
class SortJournalDeviceTest {
    @Test fun androidDirectoryFlushJournalReopeningAndExplicitUndo() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("com.dataeater.app", context.packageName)
        val fixture = File(context.cacheDir, "journal-device-test-${UUID.randomUUID()}")
        require(!fixture.exists() && fixture.mkdir())
        try {
            val source = File(fixture, "input").apply { require(mkdir()) }
            File(source, "sample.txt").writeText("synthetic journal evidence")
            val session = FileReviewSession(fixture, "synthetic-session")
            val io = LocalSortBackend(source, {}, {})
            val node = io.children(io.root).single()
            val plan = RepeatSortPlanning.Plan(RepeatSortPlanning.inventory(io.root, io),
                listOf(SortedExecution.Move(node, "Documents")), emptyMap(), 0, 1)
            val memory = SorterBatchMemory(session.progress, "synthetic-source")
            memory.observe(plan.moves)
            val journal = AndroidSortJournal.open(session, "synthetic-source")
            assertNull(RecordedSortExecution.run(plan, io, journal, memory, {}, { _, _ -> }).problem)
            val reopened = AndroidSortJournal.open(session, "synthetic-source")
            val completed = requireNotNull(reopened.last())
            assertEquals("done", completed.steps.single().state)
            assertFalse(File(source, "sample.txt").exists())
            assertEquals("synthetic journal evidence", File(source, "Sorted/Documents/sample.txt").readText())
            val undone = reopened.undo(io, completed)
            assertEquals("undone", undone.steps.single().state)
            assertEquals("synthetic journal evidence", File(source, "sample.txt").readText())
            assertFalse(File(source, "Sorted/Documents/sample.txt").exists())
        } finally {
            require(fixture.deleteRecursively())
        }
    }
    @Test fun externalStorageMoveReopeningAndUndoPreserveBytes() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("com.dataeater.app",context.packageName)
        val root=File(requireNotNull(context.getExternalFilesDir(null)),"journal-external-${UUID.randomUUID()}")
        require(!root.exists() && root.mkdir())
        val records=File(context.cacheDir,"journal-records-${UUID.randomUUID()}")
        try {
            File(root,"fixture.txt").writeText("Synthetic external storage evidence")
            val io=LocalSortBackend(root,{},{});val node=io.children(io.root).single()
            val session=FileReviewSession(records,"synthetic-external")
            val ledger=SorterBatchMemory(session.progress,"source");val moves=listOf(SortedExecution.Move(node,"Documents"));ledger.observe(moves)
            val journal=AndroidSortJournal.open(session,"source")
            val plan=RepeatSortPlanning.Plan(RepeatSortPlanning.inventory(io.root,io),moves,emptyMap(),0,1)
            assertNull(RecordedSortExecution.run(plan,io,journal,ledger,{}, {_,_->}).problem)
            val reopened=AndroidSortJournal.open(session,"source");val saved=reopened.last()!!
            assertTrue("External filesystem cannot supply verified undo identity",saved.undoable)
            assertEquals("undone",reopened.undo(io,saved).steps.single().state)
            assertEquals("Synthetic external storage evidence",File(root,"fixture.txt").readText())
        } finally {require(root.deleteRecursively());if(records.exists())require(records.deleteRecursively())}
    }
}
