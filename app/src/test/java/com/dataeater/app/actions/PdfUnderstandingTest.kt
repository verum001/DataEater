package com.dataeater.app.actions

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PdfUnderstandingTest {
    private val source=SortedExecution.Node("f","34545we3.pdf",false,32,10)
    private val text="ISUZU TROOPER 1994 SERVICE MANUAL"
    private val hash="a".repeat(64)
    private fun base(vararg files:SortedExecution.Node)=RepeatSortPlanning.Plan(RepeatSortPlanning.Inventory(files.toList(),null,emptyList(),emptyMap()),files.map{SortedExecution.Move(it,"Documents")},emptyMap(),0,0)
    @Test fun titleAndTopicAreBoundToExcerptAndFingerprint() {
        val m=PdfUnderstanding.resolve("""{"folder":"Manuals","title":"Isuzu Trooper 1994 Service Manual"}""",text,source,hash)
        assertEquals("Manuals",m.folder);assertEquals("Isuzu Trooper 1994 Service Manual.pdf",m.name);assertEquals(hash,m.evidenceSha256)
    }
    @Test fun inventedYearsPathsExtensionsAndCategoriesAreRejected() {
        for(raw in listOf("""{"folder":"Manuals","title":"Isuzu Trooper 2001 Service Manual"}""","""{"folder":"../Manuals","title":""}""","""{"folder":"Manuals","title":"../Isuzu Trooper"}""","""{"folder":"Manuals","title":"Isuzu Trooper.pdf"}""")) {
            try{PdfUnderstanding.resolve(raw,text,source,hash);fail("Unsafe suggestion accepted")}catch(_:IllegalArgumentException){}catch(_:IllegalStateException){}
        }
    }
    @Test fun descriptiveExistingNamesCannotBeReplaced() {
        try{PdfUnderstanding.resolve("""{"folder":"Manuals","title":"Isuzu Trooper"}""",text,source.copy(name="Isuzu Trooper Service Manual.pdf"),hash);fail("Existing clear name changed")}catch(_:IllegalArgumentException){}
        assertEquals("Isuzu Trooper Service Manual.pdf",PdfUnderstanding.resolve("""{"folder":"Manuals","title":""}""",text,source.copy(name="Isuzu Trooper Service Manual.pdf"),hash).name)
    }
    @Test fun contentReadRequiresConsentAndBoundedExplicitSelection()=runBlocking {
        for(selection in listOf(emptySet(),setOf("elsewhere"))) {
            try{PdfUnderstanding.improve(base(source),selection,true,{error("No read")}){_,_->error("No model")};fail("Invalid selection accepted")}catch(_:IllegalArgumentException){}
        }
        try{PdfUnderstanding.improve(base(source),setOf(source.id),false,{error("No read")}){_,_->error("No model")};fail("No consent accepted")}catch(_:IllegalArgumentException){}
    }
    @Test fun onlySelectedPdfReachesReaderAndModelAndFailuresKeepOriginalName()=runBlocking {
        val other=source.copy(id="other",name="other.pdf")
        val result=PdfUnderstanding.improve(base(source,other),setOf("f"),true,{n->assertEquals("f",n.id);text to hash}){_,emit->emit("""{"folder":"Manuals","title":"Invented New Year"}""")}
        assertEquals(base(source,other).moves,result.plan.moves);assertEquals(1,result.notes.size);assertEquals(2,result.plan.modelCalls)
    }
    @Test fun duplicateNewTitlesCannotProduceTwoMovesToOneDestination()=runBlocking {
        val other=source.copy(id="other",name="34545we4.pdf")
        val result=PdfUnderstanding.improve(base(source,other),setOf("f","other"),true,{text to hash}){_,emit->emit("""{"folder":"Manuals","title":"Isuzu Trooper Service Manual"}""")}
        assertEquals(1,result.plan.moves.size);assertEquals(1,result.plan.kept.size)
    }
    @Test fun existingDestinationNamesStayUntouched()=runBlocking {
        val sorted=source.copy(id="sorted",name="Sorted",directory=true);val dir=sorted.copy(id="manuals",name="Manuals")
        val old=source.copy(id="old",name="Isuzu Trooper Service Manual.pdf")
        val b=base(source).let{it.copy(inventory=it.inventory.copy(sorted=sorted,sortedChildren=listOf(dir),contents=mapOf(dir.id to listOf(old))))}
        val result=PdfUnderstanding.improve(b,setOf("f"),true,{text to hash}){_,emit->emit("""{"folder":"Manuals","title":"Isuzu Trooper Service Manual"}""")}
        assertTrue(result.plan.moves.isEmpty());assertEquals(1,result.plan.kept.size)
    }
    @Test fun partialResultUsesFullDestinationNotJustRenamedBasename() {
        val a=SortedExecution.Move(source,"Manuals","Shared title.pdf",hash)
        val b=SortedExecution.Move(source.copy(id="b",name="34546.pdf"),"Finance","Shared title.pdf",hash)
        val result=SortedExecution.Result(listOf("sorted/manuals/Shared title.pdf"),"Stopped",true,uncertainFile=b.source.name)
        val remaining=SortedExecution.unfinished(listOf(a,b),result)
        assertEquals(setOf(b.source.name),remaining.keys);assertTrue(remaining.getValue(b.source.name).startsWith("Location not verified"))
    }
    @Test fun explicitRenameChoiceOverridesFilenameGuessWithoutRelaxingEvidence()=runBlocking {
        val clear=source.copy(name="old service manual.pdf")
        val result=PdfUnderstanding.improve(base(clear),setOf(clear.id),true,{text to hash},renameSelected=true){prompt,emit->
            assertTrue(prompt.contains("Suggest a descriptive title"))
            emit("""{"folder":"Manuals","title":"Isuzu Trooper 1994 Service Manual"}""")
        }
        assertEquals("Isuzu Trooper 1994 Service Manual.pdf",result.plan.moves.single().name)
        try { PdfUnderstanding.resolve("""{"folder":"Manuals","title":"Isuzu Trooper 2001"}""",text,clear,hash,true);fail("Invented year accepted") } catch(_:IllegalArgumentException) {}
    }
    @Test fun structuredPdfModeIsNotOverriddenByChatReplySettings() {
        val mode=com.dataeater.app.ai.AnswerMode.PDF_UNDERSTANDING
        for(length in com.dataeater.app.ai.ReplyLength.entries) {
            assertEquals(mode.systemInstruction,com.dataeater.app.ai.ReplyBehavior(length=length).instruction(mode))
        }
    }

    @Test fun disablingNamesKeepsEvenUnclearNames()=runBlocking {
        val result=PdfUnderstanding.improve(base(source),setOf(source.id),true,{text to hash},renameSelected=false){prompt,emit->
            assertTrue(prompt.contains("return an empty title"))
            emit("""{"folder":"Manuals","title":"Isuzu Trooper Service Manual"}""")
        }
        assertEquals(source.name,result.plan.moves.single().name);assertEquals(1,result.notes.size)
    }

    @Test fun uncertainEmptyTitleExplainsWhyOriginalNameRemains()=runBlocking {
        val result=PdfUnderstanding.improve(base(source),setOf(source.id),true,{text to hash},renameSelected=true){_,emit->emit("""{"folder":"Documents","title":""}""")}
        assertEquals(source.name,result.plan.moves.single().name)
        assertTrue(result.notes.single().contains("Original name retained"))
        assertFalse(PdfUnderstanding.prompt(text,true).contains("{\"folder\":\"Documents\",\"title\":\"\"}"))
    }

    @Test fun namingCanSucceedWhenTopicResponseFails()=runBlocking {
        val result=PdfUnderstanding.improve(base(source),setOf(source.id),true,{text to hash},renameSelected=true,
            nameInfer={prompt,emit->assertTrue(prompt.contains("complete document heading"));emit("""{"title":"Isuzu Trooper 1994 Service Manual"}""")}){_,emit->emit("not json")}
        assertEquals("Isuzu Trooper 1994 Service Manual.pdf",result.plan.moves.single().name)
        assertEquals("Documents",result.plan.moves.single().folder)
        assertEquals(hash,result.plan.moves.single().evidenceSha256)
        assertEquals(3,result.plan.modelCalls)
    }
    @Test fun verifiedTopicRemainsWhenSeparateNamingFails()=runBlocking {
        val result=PdfUnderstanding.improve(base(source),setOf(source.id),true,{text to hash},renameSelected=true,
            nameInfer={_,emit->emit("""{"title":"Invented Maker 2001"}""")}){_,emit->emit("""{"folder":"Manuals"}""")}
        assertEquals("Manuals",result.plan.moves.single().folder)
        assertEquals(source.name,result.plan.moves.single().name)
        assertTrue(result.notes.any{it.contains("naming response")})
    }

    @Test fun topicHasOneFieldAndNeverSuppliesAFileName() {
        val move=PdfUnderstanding.resolveTopic("""{"folder":"Manuals"}""",text,source,hash)
        assertEquals("Manuals",move.folder);assertEquals(source.name,move.name);assertEquals(hash,move.evidenceSha256)
        try{PdfUnderstanding.resolveTopic("""{"folder":"Manuals","title":"Isuzu Trooper"}""",text,source,hash);fail("Unexpected name accepted")}catch(_:IllegalArgumentException){}
        for(length in com.dataeater.app.ai.ReplyLength.entries) assertEquals(com.dataeater.app.ai.AnswerMode.PDF_TOPIC.systemInstruction,com.dataeater.app.ai.ReplyBehavior(length=length).instruction(com.dataeater.app.ai.AnswerMode.PDF_TOPIC))
    }

}
