package com.dataeater.app.engine

import com.dataeater.app.model.Chunk
import com.dataeater.app.model.SourceDiagram
import org.junit.Assert.*
import org.junit.Test

class IllustrationRankingTest {
    private fun page(n: Int, text: String, caption: String, description: String = ""): Chunk {
        val image = SourceDiagram("sample.dataeater", "0".repeat(64), "f$n", "s", "sha256:" + "1".repeat(64),
            n, "$n", caption, "", "Guide", "media/$n.png", "", "media/$n.png", "", description)
        return Chunk("c$n", "s", "", n, text, diagrams = listOf(image))
    }

    private val reference = page(1, "See Figure 7. The hinge assembly is discussed here. Hinge assembly drawing.",
        "Assembly notes", "An introduction to the hinge assembly drawing.")
    private val drawing = page(2, "Figure 7.\n\nHinge assembly", "Folding panels")
    private val other = page(3, "Figure 17.\n\nFasteners", "Parts list", "See Figure 7 for the hinge.")
    private val rows = listOf(reference, drawing, other)

    @Test fun drawingWinsBeforeLimitAndBecomesThePrimaryChatImage() {
        val query = "Show me the hinge assembly drawing"
        assertEquals(2, SearchEngine(rows).search(query, 1).single().chunk.page)
        val rag = RagEngine(rows, emptyList())
        val result = rag.retrieve(query, 3)
        assertEquals(2, rag.diagrams(result).first().page)
        assertEquals(drawing.text, result.first().chunk.text)
    }

    @Test fun numberedCaptionsAreLiteralAndDoNotUseAiDescriptions() {
        val engine = SearchEngine(rows + page(4, "Рис. 7.2 — Крышка", "Крышка"))
        assertEquals(listOf(2), engine.search("Fig. 7").map { it.chunk.page })
        assertEquals(3, engine.search("Show figure 17", 1).single().chunk.page)
        assertEquals(4, engine.search("Покажи рисунок 7.2").single().chunk.page)
        assertTrue(engine.search("Figure 1").isEmpty())
        assertTrue(engine.search("Figure 77").isEmpty())
        assertTrue(engine.search("Figure 7", 0).isEmpty())
    }

    @Test fun exactLookupRejectsProseReferencesAndHandlesStandaloneAndCompoundLabels() {
        val engine = SearchEngine(listOf(page(1, "Figure 11 shows the socket.", "Overview"),
            page(2, "Figure 11", "Socket"), page(3, "Fig. 11-2: Connector", "Diagram")))
        assertEquals(listOf(2), engine.search("Figure 11").map { it.chunk.page })
        assertEquals(3, engine.search("Fig. 11-2").single().chunk.page)
        assertTrue(engine.search("Figure 11.2").isEmpty())
    }

    @Test fun visualBoostRequiresAllTopicWordsAndNeverChangesOrdinaryScores() {
        val engine = SearchEngine(rows)
        val plain = SearchEngine(rows.map { it.copy(diagrams = emptyList()) })
        val ordinary = "discussed"
        assertEquals(plain.search(ordinary).first().score, engine.search(ordinary).first().score, 0.00001)
        val discussion = reference.copy(text = "Lower hinge assembly drawing")
        assertEquals(discussion, SearchEngine(listOf(discussion, drawing))
            .search("lower hinge assembly drawing", 1).single().chunk)
    }

    @Test fun headingWithoutActualCaptionDoesNotBoostEveryChunkOfPage() {
        val generic = page(1, "Pinout details are in the next chapter.", "Pinout")
        val numbered = page(2, "Figure 3.\nPhysical terminal positions", "Pinout")
        val sibling = numbered.copy(id = "sibling", text = "Connector notes")
        assertEquals(numbered, SearchEngine(listOf(generic, sibling, numbered)).search("pinout", 1).single().chunk)
    }

    @Test fun ordinaryQueriesAndExplicitCodeFiltersStayGrounded() {
        val exact = page(1, "Fault code E82 means a disconnected cable.", "Text")
        val indirect = page(2, "Figure 5. Error indicators", "Error code E82", "E82 E82")
        val engine = SearchEngine(listOf(exact, indirect))
        assertEquals(listOf(exact), engine.search("diagram for error code E82").map { it.chunk })
        assertEquals(exact, engine.search("disconnected cable").first().chunk)
        val plain = SearchEngine(rows.map { it.copy(diagrams = emptyList()) })
        assertTrue(plain.search("Figure 7").isNotEmpty())
    }

    @Test fun russianCaptionWinsOverRelatedDiscussion() {
        val rows = listOf(page(1, "Схема корпуса описана ниже. Схема корпуса.", "Содержание"),
            page(2, "Рисунок 2 — Схема корпуса", "Раздел"))
        assertEquals(2, SearchEngine(rows).search("Покажи схему корпуса", 1).single().chunk.page)
    }
}
