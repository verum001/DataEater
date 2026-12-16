package com.dataeater.app.engine

import com.dataeater.app.ai.BoundedGeneration
import com.dataeater.app.chat.*
import com.dataeater.app.model.*
import org.junit.Assert.*
import org.junit.Test

class VariantTablesTest {
    private val source = SourceInfo("manual","Workshop","",0)
    private val table = Chunk("table","manual","Fan curves",8,"""
        Model A
        Stage Coils selected
        Intake Exhaust
        1st K,L M,L
        2nd J,L K,L
        Model B
        Stage Coils selected
        Intake Exhaust
        1st J,L M,L
        2nd K,L -
    """.trimIndent(),"Ventilation")
    private val legend = Chunk("key","manual","Coil legend",8,
        "K Blue coil\nL Main coil\nM Amber coil\nJ White coil","Ventilation")
    private val question = "Which coils for 1st stage?"
    private val rag = RagEngine(listOf(table, legend),listOf(source))

    @Test fun comparisonRemainsVisibleEvenIfAnswerIsWrong() {
        val decision = ChatResponder(rag,"Test").decide(question, emptyList(),true,true) as ChatResponder.Decision.FromDatabase
        val request = BoundedGeneration.request(decision)
        val rows = request.comparison
        assertTrue(rows.contains("Model A\nIntake  K,L   ·   Exhaust  M,L"))
        assertTrue(rows.contains("Model B\nIntake  J,L   ·   Exhaust  M,L"))
        assertTrue(request.prompt.contains(rows))
        assertTrue(request.prompt.contains(table.text))
        assertTrue(request.prompt.contains(legend.text))
        assertEquals(2,request.sources.size)
        val message = ChatMessage("m",false,"An incomplete explanation",sources=request.sources,comparison=rows)
        val session = Session("s","Test",messages=listOf(message))
        val saved = SessionCodec.decodeSession(SessionCodec.encodeSession(session))!!.messages.single()
        assertEquals(rows,saved.comparison)
        assertTrue(MessageCopy.forMessage(saved).contains(rows))
    }

    @Test fun aSecondManualWithDifferentHeadersAndIdentifiers() {
        val grid = table.copy(text="""12 V Controller
            |Preset Lamps enabled
            |Day Night
            |P1 R1 R2
            |P2 R2 R1
            |24 V Controller
            |Preset Lamps enabled
            |Day Night
            |P1 R3 R4
            |P2 R4 R3""".trimMargin())
        val result = VariantTables(listOf(grid)).match("preset P2 lamps",grid)!!
        assertTrue(result.display.contains("24 V Controller\nDay  R4"))
        assertTrue(result.display.contains("12 V Controller\nDay  R2"))
        assertNull(result.key)
    }

    @Test fun doesNotGuessThroughDamagedRowsOrAmbiguousRequests() {
        val parser = VariantTables(listOf(table))
        for (text in listOf(table.text.replace("K,L M,L","K,L"),table.text.replace("Model B","Model A"),
            table.text.replace("2nd K,L -","1st K,L -"),table.text.replaceFirst("Intake Exhaust","Exhaust Intake"),
            table.text.replace("1st J,L M,L","1st K,L M,L"),table.text+"\nDo not use on earlier models."))
            assertNull(parser.match(question,table.copy(text=text)))
        for (q in listOf("Coils", "Compare 1st and 2nd stages", "fuse F13 1st stage"))
            assertNull(parser.match(q,table))
    }

    @Test fun keyRequiresSourcePageSymbolsAndUnambiguousMatch() {
        fun find(vararg options: Chunk) = VariantTables(listOf(table)+options).match(question,table)!!.key
        assertNull(find(legend.copy(sourceId="other")))
        assertNull(find(legend.copy(page=7,pageEnd=7)))
        assertNull(find(legend.copy(searchContext="Other")))
        assertNull(find(legend.copy(text="K Blue coil\nL Main coil")))
        assertNull(find(legend,legend.copy(id="other")))
        assertEquals(legend, find(legend))
    }

    @Test fun fitsOriginalBeforeOptionalPresentationAndKeepsWholeRows() {
        val hits=rag.retrieve(question)
        val plain=table.text.length+table.section.length+source.title.length+60
        val retained=rag.fitContext(hits,plain)
        assertEquals(table,retained.single().chunk)
        assertTrue(retained.single().comparison.isEmpty())
        assertTrue(rag.fitContext(hits,plain-1).isEmpty())
    }

    @Test fun sequenceLookupFindsMatchingNearbyTableButDoesNotCrossBranches() {
        val intro=Chunk("intro","manual","Fan",6,"The coil sequence uses a rotary selector.","Ventilation")
        val parser=VariantTables(listOf(intro,table,legend))
        assertEquals(table,parser.match("coil sequence",intro)!!.table)
        val engine = RagEngine(listOf(intro,table,legend), listOf(source))
        val ranked = engine.retrieve("coil sequence")
        assertEquals(listOf("table","key","intro"), ranked.map { it.chunk.id })
        val budget = ranked.take(2).sumOf { it.chunk.text.length + it.sourceTitle.length + it.chunk.section.length + 60 }
        assertEquals(listOf("table","key"),engine.fitContext(ranked,budget).map { it.chunk.id })
        assertNull(parser.match("coil sequence",intro.copy(searchContext="Heating")))
        val scope = "Cooling > Fans > "
        val sibling = VariantTables(listOf(table.copy(searchContext=scope+"Stages"),legend.copy(searchContext=scope+"Stages")))
        assertEquals("table",sibling.match("coil sequence",intro.copy(searchContext=scope+"Overview"))!!.table.id)
        assertNull(sibling.match("coil sequence",intro.copy(searchContext="Cooling > Pumps > Overview")))
        assertNull(parser.match("price order",intro))
        assertNull(parser.match("coil construction",intro))
    }
}
