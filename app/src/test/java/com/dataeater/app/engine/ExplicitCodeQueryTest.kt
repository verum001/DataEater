package com.dataeater.app.engine

import com.dataeater.app.chat.ChatResponder
import com.dataeater.app.model.Chunk
import com.dataeater.app.model.SourceInfo
import com.dataeater.app.model.SourcePage
import org.junit.Assert.*
import org.junit.Test

class ExplicitCodeQueryTest {
    private val rows = listOf(
        Chunk("fuse", "s", "Electrical protection", 4, "Fuse F12 protects the fuel pump; its rating is 10 A."),
        Chunk("other", "s", "Electrical protection", 5, "Fuse F120 protects the cabin fan; its rating is 20 A."),
        Chunk("fault", "s", "Fault diagnosis", 9, "Code P0462 identifies the low fuel-level sensor signal."),
    )
    private val engine = SearchEngine(rows)

    @Test fun `explicit fuse code excludes similar prefix codes`() {
        for (q in listOf("Which fuse is F12?", "F12 fuse rating", "предохранитель F12", "Номинал предохранителя F12?")) {
            assertEquals(q, listOf("fuse"), engine.search(q).map { it.chunk.id })
        }
    }
    @Test fun `unknown explicit code does not become a nearby factual passage`() {
        for (q in listOf("Which fuse is F13?", "Where is fuse F13?", "код ошибки P0463", "What does fault code P0463 mean?")) {
            assertTrue(q, engine.search(q).isEmpty())
        }
    }
    @Test fun `fault code query keeps exact supported evidence`() {
        for (q in listOf("fault code P0462", "error code p0462", "DTC P0462", "код неисправности P0462")) {
            assertEquals(q,listOf("fault"),engine.search(q).map { it.chunk.id })
        }
    }
    @Test fun `leading zero is part of the identity`() {
        assertTrue(engine.search("fuse F012").isEmpty())
    }
    @Test fun `non ASCII dash spelling retains a literal dashed code`() {
        val e=SearchEngine(listOf(Chunk("a","s","Diagnosis",1,"Error GT-3400 indicates a disconnected test gauge."),
            Chunk("b","s","Diagnosis",1,"Error GT-3401 indicates an overloaded gauge.")))
        assertEquals(listOf("a"),e.search("error code GT‑3400").map { it.chunk.id })
    }
    @Test fun `unrelated equipment identifiers and multiple requests are not guessed at`() {
        for(q in listOf("fuses F12 and F13", "DX100 fuse F12", "fuse F12-14", "fuse F12/14", "fuel pressure DX100", "GT-3400 gauge")) {
            assertNull(q,ExplicitCodeQuery.pattern(q))
        }
    }
    @Test fun `navigation descriptions cannot supply the requested code`() {
        val e=SearchEngine(listOf(rows[0].copy(searchContext="Fuse F13",sourcePage=SourcePage("s",4,"E4",listOf("Fuse F13"),"Fuse F13 location"))))
        assertTrue(e.search("fuse F13").isEmpty())
    }
    @Test fun `original section headings can associate the literal source`() {
        val e=SearchEngine(listOf(Chunk("a","s","Fault code P0462",8,"Check the fuel-level sensor wire.")))
        assertEquals("a",e.search("fault code P0462").first().chunk.id)
    }
    @Test fun `exact source can survive a crowded top K`() {
        val generic=(0 until 60).map { Chunk("g$it","s","Fuse rating",1,"Fuse rating fuel pump location diagram fuse rating.") }
        val exact=Chunk("exact","s","Electrical",12,"F12 supplies the fuel pump.")
        assertSame(exact,SearchEngine(generic+exact).search("fuse F12 rating",1).single().chunk)
    }
    @Test fun `unknown explicit code prevents a grounded model call`() {
        val responder=ChatResponder(RagEngine(rows,listOf(SourceInfo("s","Synthetic service reference","DataEater",2026))),"Test")
        val decision=responder.decide("What is the rating of fuse F13?",emptyList(),useDatabase=true,hasModel=true)
        assertTrue(decision.toString(),decision is ChatResponder.Decision.NoPassages)
    }
    @Test fun `supported code retains original passage and citation`() {
        val rag=RagEngine(rows,listOf(SourceInfo("s","Synthetic service reference","DataEater",2026)))
        val hit=rag.retrieve("fuse F12").single()
        assertSame(rows[0],hit.chunk)
        assertEquals("Synthetic service reference — Electrical protection — page 4",hit.citation)
        assertTrue(rag.buildPrompt("fuse F12",listOf(hit)).contains(rows[0].text))
    }
    @Test fun `Russian filler only query has no artificial evidence`() {
        val e=SearchEngine(listOf(Chunk("fillers","s","Вопросы",1,"Как где какой когда почему?")))
        assertTrue(e.search("Как где какой когда почему?").isEmpty())
    }
    @Test fun `Russian question wording focuses on the technical subject`() {
        val target=Chunk("target","s","Датчик давления",7,"Порог отключения датчика составляет 12 бар.")
        val filler=Chunk("filler","s","Информация",8,"Как и когда это происходит, какой результат ожидается, сколько времени это займёт?")
        assertSame(target,SearchEngine(listOf(filler,target)).search("Какой порог отключения датчика?").first().chunk)
    }
    @Test fun `Russian negation units and procedure conditions remain searchable`() {
        val e=SearchEngine(listOf(Chunk("keep","s","Процедура",1,"Не включать без масла. Нет давления. Нельзя запускать до проверки. После проверки 12 бар.")))
        for(q in listOf("не","без","нет","нельзя","до","после","бар")) assertTrue(q,e.search(q).isNotEmpty())
    }
}
