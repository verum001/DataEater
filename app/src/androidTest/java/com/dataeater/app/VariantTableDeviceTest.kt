package com.dataeater.app

import com.dataeater.app.chat.ChatResponder
import com.dataeater.app.chat.ChatMessage
import com.dataeater.app.chat.Session
import com.dataeater.app.chat.SessionCodec
import com.dataeater.app.engine.RagEngine
import com.dataeater.app.model.Chunk
import com.dataeater.app.model.SourceInfo
import org.junit.Assert.*
import org.junit.Test

class VariantTableDeviceTest {
    @Test fun comparisonKeepsDistinctModelsAndSurvivesReopening() {
        val table = Chunk("rows","catalog","Lighting",4,
            "Type R\nMode Lights selected\nFront Rear\n1st A,B C,D\n2nd A,C B,D\n" +
            "Type S\nMode Lights selected\nFront Rear\n1st B,D A,C\n2nd A,B C,D")
        val key = Chunk("labels","catalog","Legend",4,"A Left lamp\nB Right lamp\nC White lamp\nD Amber lamp")
        val engine = RagEngine(listOf(table,key), listOf(SourceInfo("catalog","Lighting guide","",0)))
        val answer = ChatResponder(engine,"Guide").decide("Which lamps in 1st mode?", emptyList(),true,true)
            as ChatResponder.Decision.FromDatabase
        assertTrue(answer.comparison.contains("Type R\nFront  A,B"))
        assertTrue(answer.comparison.contains("Type S\nFront  B,D"))
        assertTrue(answer.prompt.contains(key.text))
        val session = Session("s","Fixture",messages=listOf(ChatMessage("a",false,"Example",
            sources=answer.sources, comparison=answer.comparison)))
        val restored = SessionCodec.decodeSession(SessionCodec.encodeSession(session))!!
        assertEquals(answer.comparison,restored.messages.single().comparison)
    }
}
