package com.dataeater.app.builder

import com.dataeater.app.ai.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LocalPageCheckTest {
    private val page = BuilderCore.Page(8, "Sample\n\n1. Read the label.\n3. Note the size 1O mm.")
    private val section = LocalPageCheck.sections(page).single()

    @Test fun lineReferencesPreserveBlankLinesAndNeverAcceptEdits() {
        assertEquals("1 | Sample\n3 | 1. Read the label.\n4 | 3. Note the size 1O mm.", section.prompt())
        for (invalid in listOf("", "2 OCR", "0 OCR", "5 GAP", "4 FIX", "4 OCR\n3 do this",
            "4 OCR\n5 MIX", "NONE\n1 GAP", "1 OCR".repeat(300))) assertNull(section.parse(invalid))
        assertTrue(section.parse("NONE")!!.isEmpty())
        val result = LocalPageCheck.Reading(section, section.parse("4 OCR\n4 GAP\n4 OCR"))
        assertEquals(2, result.flags!!.size)
        assertTrue(result.summary().contains("1O mm"))
        assertFalse(result.metadata().toString().contains("mm"))
        assertFalse(LocalPageCheck.Reading(section, null).metadata().getBoolean("valid_response"))
    }

    @Test fun preservesAllNonblankLinesAndFailsBeforeTruncation() {
        val lines = List(45) { "Файл $it " + "с".repeat(50) }
        val sections = LocalPageCheck.sections(page.copy(text = lines.joinToString("\n")))
        assertTrue(sections.size > 1)
        assertEquals(lines, sections.flatMap { it.lines.values })
        assertTrue(sections.all { it.prompt().toByteArray().size <= 2400 })
        assertNull(sections.last().parse("1 MIX"))
        for (bad in listOf(" ", "с".repeat(1300), "x".repeat(2300).plus("\n").repeat(7))) {
            assertThrows(IllegalArgumentException::class.java) { LocalPageCheck.sections(page.copy(text = bad)) }
        }
    }

    @Test fun checkHasIsolatedInstructionsAndShortBudget() {
        val request = JSONObject(MoeProtocol.request(1, section.prompt(), emptyList(), AnswerMode.PAGE_CHECK, ReplyBehavior()))
        assertEquals(96, request.getInt("maxTokens"))
        assertEquals(AnswerMode.PAGE_CHECK.systemInstruction, request.getJSONArray("messages").getJSONObject(0).getString("content"))
        assertEquals(section.prompt(), request.getJSONArray("messages").getJSONObject(1).getString("content"))
    }
    @Test fun independentHintsSurviveMalformedModelOutput() {
        val sections = LocalPageCheck.sections(page)
        assertNull(sections.single().parse("invalid"))
        assertEquals(listOf(LocalPageCheck.Flag(4, LocalPageCheck.Reason.GAP),
            LocalPageCheck.Flag(4, LocalPageCheck.Reason.OCR)), LocalPageCheck.patternFlags(sections))
        val clean = page.copy(text = "1. Record 10 mm.\n2. Compare model A1O mm.\n1. New list.")
        assertTrue(LocalPageCheck.patternFlags(LocalPageCheck.sections(clean)).isEmpty())
    }
}
