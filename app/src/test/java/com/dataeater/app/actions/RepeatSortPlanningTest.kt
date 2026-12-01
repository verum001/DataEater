package com.dataeater.app.actions

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class RepeatSortPlanningTest {
    private val pack get()=ActionPacks.parse(javaClass.classLoader!!.getResourceAsStream("download-folder-sorter.action.json")!!.bufferedReader().readText())
    private val grants=setOf("folder.read_metadata","folder.organise")
    private fun node(id:String,name:String,dir:Boolean=false)=SortedExecution.Node(id,name,dir,8,10)
    private fun chooseAll(prompt:String,emit:(String)->Unit) {
        val data=JSONObject(prompt.substringAfterLast('\n'));val choices=data.getJSONArray("available_choices")
        emit(JSONObject().put("choices",JSONArray((0 until choices.length()).map{choices.getJSONObject(it).getString("id")})).toString())
    }
    @Test fun moreThanThirtyFilesUseMultipleBatchesAndOneCombinedPlan() = runBlocking {
        val roots=(1..35).map{node("f$it","manual-$it.pdf")}
        val progress=mutableListOf<Pair<Int,Int>>()
        val result=RepeatSortPlanning.generate(pack,RepeatSortPlanning.Inventory(roots,null,emptyList(),emptyMap()),grants,
            progress={a,b->progress+=a to b}) { prompt,emit ->chooseAll(prompt,emit) }
        assertEquals(35,result.moves.size);assertEquals(4,result.batches);assertEquals(4,result.modelCalls)
        assertEquals(listOf(1 to 4,2 to 4,3 to 4,4 to 4),progress)
        assertEquals(35,result.moves.map{it.source.id}.distinct().size)
    }
    @Test fun collisionsUnknownTypesAndBlockedCategoriesStayBeforeInference() = runBlocking {
        val sorted=node("s","Sorted",true);val docs=node("d","Documents",true);val blocked=node("p","Photos")
        val inventory=RepeatSortPlanning.Inventory(listOf(sorted,node("1","manual.pdf"),node("2","photo.jpg"),node("3","new.pdf"),node("4","x.bin")),sorted,
            listOf(docs,blocked),mapOf("d" to listOf(node("old","MANUAL.PDF"))))
        val result=RepeatSortPlanning.generate(pack,inventory,grants) { prompt,emit ->
            assertFalse(prompt.contains("manual.pdf"));assertFalse(prompt.contains("photo.jpg"));assertFalse(prompt.contains("x.bin"));chooseAll(prompt,emit)
        }
        assertEquals(listOf("new.pdf"),result.moves.map{it.source.name});assertEquals(3,result.kept.size);assertEquals(1,result.modelCalls)
    }
    @Test fun allKeptNeedsNoModelOrWrites() = runBlocking {
        val result=RepeatSortPlanning.generate(pack,RepeatSortPlanning.Inventory(listOf(node("1","x.bin")),null,emptyList(),emptyMap()),grants) { _,_->fail("No inference needed") }
        assertTrue(result.moves.isEmpty());assertEquals(0,result.modelCalls);assertEquals(1,result.kept.size)
    }
    @Test fun onlyRootFilesReachModelNotSortedContentsOrOtherDirectories() = runBlocking {
        val sorted=node("s","Sorted",true);val docs=node("d","Documents",true)
        val inventory=RepeatSortPlanning.Inventory(listOf(sorted,node("other","Other",true),node("f","new.pdf")),sorted,listOf(docs),mapOf("d" to listOf(node("private","private-old-name.pdf"))))
        val result=RepeatSortPlanning.generate(pack,inventory,grants) { prompt,emit ->assertFalse(prompt.contains("private-old-name"));assertFalse(prompt.contains("Other"));chooseAll(prompt,emit) }
        assertEquals(listOf("new.pdf"),result.moves.map{it.source.name})
    }
    @Test fun inventoryOnlyScansKnownCategoryDirectories() {
        val sorted=node("s","Sorted",true);val docs=node("d","Documents",true);val other=node("o","Other",true)
        val calls=mutableListOf<String>()
        val io=object:SortedExecution.Backend {
            override fun children(parent:String):List<SortedExecution.Node> {calls+=parent;return when(parent){"root"->listOf(sorted);"s"->listOf(docs,other);"d"->emptyList();else->error("Must not read other contents")}}
            override fun create(parent:String,name:String):SortedExecution.Node=error("No writes")
            override fun move(source:SortedExecution.Node,from:String,to:String):SortedExecution.Node=error("No writes")
            override fun record(event:String)=Unit
        }
        RepeatSortPlanning.inventory("root",io);assertEquals(listOf("root","s","d"),calls)
    }
    @Test fun sourceChangesAndDestinationReplacementRejectApproval() {
        val s=node("s","Sorted",true);val f=node("f","new.pdf")
        val original=RepeatSortPlanning.Inventory(listOf(f,s),s,emptyList(),emptyMap())
        for(changed in listOf(original.copy(roots=listOf(f.copy(modified=11),s)),original.copy(roots=listOf(f,s.copy(id="replaced")),sorted=s.copy(id="replaced")))) {
            try {RepeatSortPlanning.validateCurrent(original,changed);fail("Stale plan accepted")}catch(_:IllegalArgumentException){}
        }
    }
    @Test fun additionsInsideDestinationsDoNotPreventOtherSafeMoves() {
        val s=node("s","Sorted",true);val d=node("d","Documents",true);val f=node("f","new.pdf")
        val original=RepeatSortPlanning.Inventory(listOf(f,s),s,listOf(d),mapOf("d" to emptyList()))
        RepeatSortPlanning.validateCurrent(original,original.copy(roots=listOf(f,s.copy(modified=11)),contents=mapOf("d" to listOf(node("collision","new.pdf")))))
    }
    @Test fun missingPermissionFailsBeforeInference() = runBlocking {
        try {RepeatSortPlanning.generate(pack,RepeatSortPlanning.Inventory(listOf(node("f","x.pdf")),null,emptyList(),emptyMap()),emptySet()){_,_->fail("Missing grant")};fail("Must reject")}
        catch(_:IllegalArgumentException){}
    }
    @Test fun basicTypeSortingDoesNotSpendAModelCall() = runBlocking {
        val files=listOf(node("pdf","manual.pdf"),node("photo","photo.jpg"),node("unknown","x.bin"))
        val result=RepeatSortPlanning.generate(pack,RepeatSortPlanning.Inventory(files,null,emptyList(),emptyMap()),grants,useTypeModel=false){_,_->fail("Basic type organisation must not call AI")}
        assertEquals(0,result.modelCalls);assertEquals(2,result.moves.size);assertEquals(setOf("Documents","Photos"),result.moves.map{it.folder}.toSet());assertEquals(1,result.kept.size)
    }
}
