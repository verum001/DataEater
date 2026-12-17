package com.dataeater.app.engine

import com.dataeater.app.chat.ChatMessage
import com.dataeater.app.chat.ChatResponder
import com.dataeater.app.model.*
import org.junit.Assert.*
import org.junit.Test

class SchematicIndexTest {
    private fun page(n: Int, caption: String, text: String): Chunk {
        val image = SourceDiagram("sample.dataeater", "0".repeat(64), "f$n", "s", "sha256:" + "1".repeat(64),
            n, "$n", caption, "", "Guide", "media/$n.png", "", "media/$n.png", "", "")
        return Chunk("c$n", "s", caption, n, text, diagrams = listOf(image))
    }

    private val title = "Circuit schematic - Main station"
    private val first = page(7, "Main station schematic", title)
    private val key = page(9, "Component list", "$title (cont’d)\n43 Blue lamp\n44 Cooling fan")
    private val second = page(10, "Main station schematic continued", "$title (cont'd)")
    private val other = page(14, "Pulley test", "See wiring diagram. Wiring diagram for the belt.")
    private val rows = listOf(other, first, key, second)
    private val rag = RagEngine(rows, emptyList())
    private val chat = ChatResponder(rag,"Catalog","A")
    private fun history(question: String) = listOf(ChatMessage("u",true,question,contextKey="A"),
        ChatMessage("a",false,"Unrelated belt. ".repeat(200),sources=listOf("p14"),contextKey="A"))

    @Test fun headingAndContinuationLinkTheCorrectSheet() {
        val hits = rag.retrieve("blue lamp wiring diagram")
        assertEquals(listOf(10,9,7), hits.map { it.chunk.page })
        assertEquals(10, rag.diagrams(hits).first().page)
        assertEquals(7, rag.retrieve("wiring diagram for whole statien").first().chunk.page)
        assertEquals(7, rag.retrieve("wiring diagram").first().chunk.page)
        assertEquals(10, SearchEngine(rows).search("fan circuit diagram",1).single().chunk.page)
        assertTrue(rag.retrieve("turbine wiring diagram").isEmpty())
    }

    @Test fun avoidCrossDocumentAmbiguousAndWrongContinuationLinks() {
        fun linked(data: List<Chunk>) = RagEngine(data, emptyList()).retrieve("blue lamp wiring diagram")
            .any { it.chunk.id == second.id }
        assertFalse(linked(listOf(key.copy(sourceId="different"),second)))
        assertFalse(linked(listOf(key.copy(text=key.text.replace(" (cont’d)","")),second)))
        assertFalse(linked(rows + page(8, "Station schematic", "$title (cont’d)")))
        assertFalse(linked(listOf(key.copy(page=20,pageEnd=20),second)))
        assertFalse(linked(listOf(key.copy(text="$title (cont’d)\n43 Blue lamp"),second)))
        assertTrue(rag.retrieve("wiring diagram for fuse F95").isEmpty())
    }

    @Test fun keepFollowupSubjectButDropStaleGeneratedReplies() {
        val follow = chat.decide("wiring diagram",history("blue lamp not working"),true,true) as ChatResponder.Decision.FromDatabase
        assertEquals(10,follow.diagrams.first().page)
        assertTrue(follow.history.isEmpty())
        assertTrue(follow.prompt.contains("source image for PDF page 10"))
        assertFalse(follow.prompt.contains("Unrelated belt"))
        val fresh = chat.decide("blue lamp not working",history("belt"),true,true) as ChatResponder.Decision.FromDatabase
        assertTrue(fresh.history.isEmpty())
        assertFalse(fresh.prompt.contains("belt"))
        assertEquals(10,fresh.diagrams.first().page)
        val whole = chat.decide("whole station wiring diagram",history("blue lamp"),true,true) as ChatResponder.Decision.FromDatabase
        assertEquals(7,whole.diagrams.first().page)
        assertFalse(whole.prompt.contains("Previous user"))
    }

    @Test fun separateEquallyNamedSourcesAndRespectSmallBudgets() {
        val another = second.copy(id="other",sourceId="different",diagrams=listOf(
            second.diagrams.single().copy(sourceId="different",figureId="other")))
        val both = SearchEngine(listOf(second,another)).search("station circuit diagram")
        assertEquals(setOf("s","different"),both.map { it.chunk.sourceId }.toSet())
        val result = rag.retrieve("blue lamp not working")
        val small = rag.fitContext(result, 150)
        assertEquals(listOf(key),small.map { it.chunk })
        assertFalse(rag.buildPrompt("blue lamp not working",small).contains("source image for PDF page 10"))
    }

    @Test fun ignoreUnfinishedAndForeignSubjects() {
        val pair = history("blue lamp")
        for (invalid in listOf(pair.last().copy(incomplete=true),pair.last().copy(contextKey="B"),
            pair.last().copy(databaseHadNoAnswer=true), pair.last().copy(sources=emptyList()))) {
            val answer = chat.decide("wiring diagram",listOf(pair.first(), invalid),true,true) as ChatResponder.Decision.FromDatabase
            assertEquals(7,answer.diagrams.first().page)
        }
    }
}
