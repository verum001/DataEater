package com.dataeater.app.actions

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SortedExecutionTest {
    private val source = SortedExecution.Node("file", "manual.pdf", false, 8, 10)
    private class Memory(val initial: SortedExecution.Node) : SortedExecution.Backend {
        val nodes = linkedMapOf("root" to mutableListOf(initial))
        val events = mutableListOf<String>()
        var calls = 0
        var failMove = false
        var beforeMove: (() -> Unit)? = null
        override fun children(parent: String) = nodes.getValue(parent).toList()
        override fun create(parent: String, name: String): SortedExecution.Node {
            val n = SortedExecution.Node("folder${nodes.size}", name, true, 0, 0)
            nodes.getValue(parent).add(n); nodes[n.id] = mutableListOf(); return n
        }
        override fun move(source: SortedExecution.Node, from: String, to: String): SortedExecution.Node {
            calls++; beforeMove?.invoke()
            if (failMove) error("Provider failed")
            check(nodes.getValue(to).none { it.name == source.name })
            check(nodes.getValue(from).remove(source)); nodes.getValue(to).add(source); return source
        }
        override fun record(event: String) { events += event }
    }
    private fun execute(io: Memory) = SortedExecution.run("root", listOf(SortedExecution.Move(source, "Documents")), io)
    @Test fun confirmedMoveUsesSortedAndPreservesBytesMetadata() {
        val io = Memory(source); val result = execute(io)
        assertNull(result.problem); assertEquals(listOf("Sorted/Documents/manual.pdf"), result.moved)
        assertEquals(1, io.calls); assertEquals(listOf(source), io.nodes.values.single { it.contains(source) })
        assertTrue(io.events.last().startsWith("Completed"))
    }
    @Test fun existingSortedCaseInsensitiveIsUntouched() {
        val io = Memory(source); io.nodes["root"]!!.add(source.copy(id="old",name="SORTED",directory=true))
        val result = execute(io)
        assertNotNull(result.problem); assertEquals(0, io.calls); assertEquals(2,io.nodes["root"]!!.size)
    }
    @Test fun changedSourceStopsBeforeMoving() {
        val io = Memory(source.copy(modified=11)); val result=execute(io)
        assertNotNull(result.problem); assertFalse(result.uncertain); assertEquals(0,io.calls)
    }
    @Test fun providerFailureIsUncertainAndNeverRetried() {
        val io=Memory(source);io.failMove=true
        val result=execute(io)
        assertTrue(result.uncertain); assertEquals("manual.pdf",result.uncertainFile); assertTrue(result.moved.isEmpty()); assertEquals(1,io.calls)
    }
    @Test fun cancellationLeavesOriginalAndStops() {
        val io=Memory(source)
        val result=SortedExecution.run("root",listOf(SortedExecution.Move(source,"Documents")),io) { throw kotlinx.coroutines.CancellationException() }
        assertNotNull(result.problem);assertEquals(listOf(source),io.nodes["root"]);assertEquals(0,io.calls)
    }
    @Test fun invalidPathsAndDuplicateSourcesNeverReachBackend() {
        for (moves in listOf(listOf(SortedExecution.Move(source,"../oops")),List(2){SortedExecution.Move(source,"Documents")})) {
            val io=Memory(source)
            try { SortedExecution.run("root",moves,io);fail("Unsafe") } catch (_:IllegalArgumentException) {}
            assertTrue(io.events.isEmpty());assertEquals(1,io.nodes.size)
        }
    }
    @Test fun partialFailureReportsOnlyVerifiedMoves() {
        val second=source.copy(id="two",name="notes.txt")
        val io=Memory(source);io.nodes["root"]!!.add(second)
        io.beforeMove={if(io.calls==2) error("second operation failed")}
        val result=SortedExecution.run("root",listOf(SortedExecution.Move(source,"Documents"),SortedExecution.Move(second,"Documents")),io)
        assertEquals(1,result.moved.size);assertTrue(result.uncertain);assertTrue(io.nodes["root"]!!.contains(second))
    }
    @Test fun realPlannerOutputRequiresModelChoiceAndCompilesToSortedMoves() = runBlocking {
        val pack=ActionPacks.parse(javaClass.classLoader!!.getResourceAsStream("download-folder-sorter.action.json")!!.bufferedReader().use{it.readText()})
        val entries=listOf(ActionPacks.Entry("f1",source.name,false,8,10))
        var calls=0
        val result=ActionPlanning.generate(pack,entries,emptyMap(),setOf("folder.read_metadata","folder.organise")) { _,emit -> calls++;emit("""{"choices":["c1"]}""") }
        val io=Memory(source)
        val moves=SortedExecution.moves(result.proposals,entries,mapOf("f1" to "file"))
        assertEquals(1,calls);assertEquals(0,io.calls) // planning alone never writes
        assertNull(SortedExecution.run("root",moves,io).problem)
    }
    @Test fun existingSortedAndCategoryAreReused() {
        val io=Memory(source);val sorted=source.copy(id="s",name="Sorted",directory=true);val docs=sorted.copy(id="d",name="Documents")
        io.nodes["root"]!!.add(sorted);io.nodes["s"]=mutableListOf(docs);io.nodes["d"]=mutableListOf()
        val result=execute(io)
        assertNull(result.problem);assertEquals(1,io.calls);assertEquals(3,io.nodes.size)
        assertEquals(listOf("Sorted/Documents/manual.pdf"),result.moved)
    }
    @Test fun duplicateNameIsKeptAndNextFileMoves() {
        val io=Memory(source);val second=source.copy(id="second",name="new.pdf")
        val sorted=source.copy(id="s",name="Sorted",directory=true);val docs=sorted.copy(id="d",name="Documents")
        val existing=source.copy(id="existing",name="MANUAL.PDF",size=999)
        io.nodes["root"]!!.addAll(listOf(second,sorted));io.nodes["s"]=mutableListOf(docs);io.nodes["d"]=mutableListOf(existing)
        val result=SortedExecution.run("root",listOf(SortedExecution.Move(source,"Documents"),SortedExecution.Move(second,"Documents")),io)
        assertNull(result.problem);assertEquals(1,io.calls);assertEquals(setOf("manual.pdf"),result.skipped.keys)
        assertTrue(io.nodes["root"]!!.contains(source));assertTrue(io.nodes["d"]!!.contains(existing))
        assertEquals(listOf("Sorted/Documents/new.pdf"),result.moved)
    }
    @Test fun blockedCategoryIsSkippedAndAnotherCategoryStillMoves() {
        val photo=source.copy(id="photo",name="photo.jpg");val io=Memory(source)
        val sorted=source.copy(id="s",name="Sorted",directory=true);val blocked=source.copy(id="blocked",name="Photos")
        io.nodes["root"]!!.addAll(listOf(photo,sorted));io.nodes["s"]=mutableListOf(blocked)
        val result=SortedExecution.run("root",listOf(SortedExecution.Move(photo,"Photos"),SortedExecution.Move(source,"Documents")),io)
        assertNull(result.problem);assertEquals(setOf("photo.jpg"),result.skipped.keys);assertEquals(1,result.moved.size)
    }
    @Test fun combinedBatchesCanExecuteMoreThanTenMoves() {
        val files=(1..31).map {source.copy(id="f$it",name="manual-$it.pdf")};val io=Memory(files.first())
        io.nodes["root"]!!.clear();io.nodes["root"]!!.addAll(files)
        val result=SortedExecution.run("root",files.map {SortedExecution.Move(it,"Documents")},io)
        assertNull(result.problem);assertEquals(31,result.moved.size);assertEquals(31,io.calls)
    }
}
