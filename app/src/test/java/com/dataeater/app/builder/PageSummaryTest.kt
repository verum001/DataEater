package com.dataeater.app.builder

import org.junit.Assert.*
import org.junit.Test

class PageSummaryTest {
    @Test fun preserveShortText() {
        for (text in listOf("Do not fold.", "Не сгибать", "STORAGE", "Figure 2. Bins",
            "Width: 12 mm", "1. Open the box.", "12 кг", "Не", "Catalog of sleeves")) {
            assertTrue(text, PageSummary.keep(text))
        }
        for (text in listOf("", "Page 3 of 5", "Стр. 4", "X04\nZ05", "© Demo Archive", "45")) {
            assertFalse(text, PageSummary.keep(text))
        }
    }

    @Test fun skippedPagesFirstAndSourcesStayDistinct() {
        val doc = BuilderCore.Document("Guide", "file.pdf", "a".repeat(64), 2, 1,
            listOf(BuilderCore.Page(1,"1. Start\n3. End")), pageMetrics=listOf(BuilderQuality.Metric(2,0,0)))
        val summary = PageSummary.from(listOf(doc,doc.copy(fingerprint="b".repeat(64))))
        assertEquals(4, summary.total)
        assertEquals(2, summary.kept)
        assertEquals(listOf(2,2,1,1), summary.rows.map { it.page })
        assertEquals(listOf(0,1,0,1), summary.rows.map { it.source })
        assertEquals("b".repeat(64),summary.rows[1].fingerprint)
        assertTrue(summary.rows.last().reasons.contains(LocalPageCheck.Reason.GAP.hint))
        assertFalse(summary.toString().contains("Start"))
    }

    @Test fun conflictsAndModelReferences() {
        val section = LocalPageCheck.Section(mapOf(1 to "A holds 12 cards.", 2 to "B holds 15 cards.",
            3 to "A holds 18 cards.", 4 to "A holds 12 boxes."))
        assertEquals(listOf(1,3), LocalPageCheck.patternFlags(listOf(section)).map { it.line })
        assertEquals(LocalPageCheck.Reason.REVIEW,section.parse("2")!!.single().reason)
        assertNull(section.parse("999"))
        assertNull(section.parse("2 replace with 5"))
    }

    @Test fun shortPagesKeepOriginalNumbersThroughDatabaseReader() {
        val samples = listOf("Blue carton guide\n1. Open the carton.\n3. Attach the label.\nWidth: 1O mm.",
            "Page 2", "Storage conditions\nDo not place carton A outdoors.", "X04\nZ05", "12 кг")
        val pages = samples.mapIndexedNotNull { i, text ->
            if (PageSummary.keep(text)) BuilderCore.Page(i+1, text) else null
        }
        val doc = BuilderCore.Document("Guide", "guide.pdf", "c".repeat(64), samples.size, 2, pages)
        val file = java.io.File.createTempFile("summary", ".dataeater")
        try {
            BuilderCore.writeDatabase(listOf(doc), BuilderCore.Options("Guide"), file)
            val chunks = com.dataeater.app.data.DatabaseReader.openFile(file).chunks
            assertEquals(listOf(1,3,5), chunks.map { it.page }.distinct())
            assertTrue(chunks.any { it.text.contains("12 кг") })
        } finally { file.delete() }
    }
}
