package com.dataeater.app.builder

import com.dataeater.app.ai.*
import com.dataeater.app.chat.ChatMessage
import com.dataeater.app.data.DatabaseReader
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalIndexTest {
    @get:Rule val temp = TemporaryFolder()
    private class Fake(val reply: (String) -> String) : LocalAiEngine {
        override val modelName = "fake"
        var expectedMode = AnswerMode.PAGE_INDEX
        var calls = 0
        var loads = 0
        var closes = 0
        override suspend fun load() { loads++ }
        override fun close() { closes++ }
        override suspend fun generate(prompt: String, mode: AnswerMode, history: List<ChatMessage>,
            behavior: ReplyBehavior, onNewText: (String) -> Unit) {
            assertEquals(expectedMode, mode)
            assertTrue(history.isEmpty())
            calls++
            onNewText(reply(prompt))
        }
    }

    private fun choices(prompt: String) = Regex("""(?m)^Page (\d+)$""").findAll(prompt)
        .joinToString("\n") { "${it.groupValues[1]} 2" }
    private val manual = BuilderCore.Document("Manual", "manual.pdf", "c".repeat(64), 500, 0,
        (1..500).map { BuilderCore.Page(it, "Equipment handbook\nUnit $it fitting\nKeep this value at 123 kPa.") })

    @Test fun queuedHeadingsUseOneLoadAndResumeWithoutRewritingText() = runBlocking {
        val ai = Fake(::choices)
        val cache = temp.newFolder()
        val docs = listOf(manual)
        val result = LocalIndex.run(docs, "model", cache, {ai}, {}, {})
        assertEquals(500, result.titles.size)
        assertEquals(84, ai.calls)
        assertEquals(1, ai.loads)
        assertEquals(1, ai.closes)
        assertEquals(result, LocalIndex.run(docs, "model", cache, {error("Reloaded")}, {}, {}))
        assertTrue(cache.listFiles()!!.all { it.readText().all { c -> c.isDigit() || c.isWhitespace() } })
        val pack = temp.root.resolve("test.dataeater")
        BuilderCore.writeDatabase(docs, BuilderCore.Options("Manual"), pack, result.titles)
        val db = DatabaseReader.openFile(pack)
        assertEquals(BuilderCore.passages(manual.pages).map { it.text }, db.chunks.map { it.text })
        assertTrue(db.chunks.any { it.page == 500 && it.searchContext.contains("Unit 500 fitting") })
    }

    @Test fun interruptedJobReusesOnlyValidatedGroups() = runBlocking {
        val cache = temp.newFolder()
        val first = Fake { if (it.startsWith("Page 7\n")) throw InterruptedException() else choices(it) }
        try {
            LocalIndex.run(listOf(manual), "model", cache, {first}, {}, {})
            fail()
        } catch (_: InterruptedException) { assertEquals(1, first.closes) }
        val retry = Fake(::choices)
        LocalIndex.run(listOf(manual), "model", cache, {retry}, {}, {})
        assertEquals(83, retry.calls)
        val bad = Fake { "1 5\n2 1\n3 1\n4 1\n5 1\n6 1" }
        val invalid = LocalIndex.run(listOf(manual), "other", cache, {bad}, {}, {})
        assertEquals(500, invalid.rejected)
        assertTrue(invalid.titles.isEmpty())
    }

    @Test fun lfmAcceptsOnlyMatchingSourceLinesAndStoresNumbers() = runBlocking {
        val doc = manual.copy(totalPages = 2, pages = manual.pages.take(2))
        suspend fun runReply(raw: String): LocalIndex.Result {
            val engine = Fake { prompt ->
                assertFalse(prompt.contains("Equipment handbook"))
                raw
            }.apply { expectedMode = AnswerMode.PAGE_TITLE }
            val folder = temp.newFolder()
            val result = LocalIndex.run(listOf(doc), MoeModel.LFM2.filename, folder, { engine }, {}, {})
            assertTrue(folder.listFiles()!!.all { it.readText().all { c -> c.isDigit() || c.isWhitespace() } })
            return result
        }
        val result = runReply("Unit 1 Fitting  \nUnit 2 Fitting")
        assertEquals("Unit 1 fitting", result.titles[0 to 1])
        assertEquals("Unit 2 fitting", result.titles[0 to 2])
        assertEquals(2, runReply("Unit 2 fitting\nUnit 1 fitting").rejected)
        assertEquals(2, runReply("Unit 1 fitting\nInvented").rejected)
        assertEquals(2, runReply("Unit 1 fitting").rejected)
    }

    @Test fun cacheOnlyWithOptInAndEnoughFreeMemory() {
        val room = DeviceMemory.Info(16384, 7680, false)
        assertEquals(MoeProfile.BASELINE, MoeProfile.select(false, room))
        assertEquals(MoeProfile.BASELINE, MoeProfile.select(true, room.copy(availableMegabytes = 7679)))
        assertEquals(MoeProfile.BASELINE, MoeProfile.select(true, room.copy(isLowMemory = true)))
        assertEquals(MoeProfile.CACHE1536, MoeProfile.select(true, room))
    }
}
