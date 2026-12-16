package com.dataeater.app.builder

import com.dataeater.app.ai.*
import com.dataeater.app.chat.ChatMessage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PageBatchTest {
    private class Fake : LocalAiEngine {
        override val modelName = "fake"
        var loads = 0
        var closes = 0
        val prompts = mutableListOf<String>()
        override suspend fun load() { loads++ }
        override fun close() { closes++ }
        override suspend fun generate(prompt: String, mode: AnswerMode, history: List<ChatMessage>,
            behavior: ReplyBehavior, onNewText: (String) -> Unit) {
            assertEquals(AnswerMode.PAGE_CHECK, mode)
            assertTrue(history.isEmpty())
            prompts += prompt
            onNewText(listOf("1 OCR", "private nonsense", "NONE")[prompts.lastIndex])
        }
    }

    private val engine = Fake()
    private fun row(source: Int, page: Int) =
        PageSummary.Row(source, "same.pdf", "hash$source", page, true, listOf("check"))
    private fun doc(source: Int, vararg pages: BuilderCore.Page) =
        BuilderCore.Document("test", "same.pdf", "hash$source", 3, 0, pages.toList())

    @Test fun groupedFilesShareOneModelAndIsolatePageText() = runBlocking {
        val calls = mutableListOf<Pair<Int, Set<Int>>>()
        val results = mutableMapOf<PageSummary.Row, PageBatch.Status>()
        PageBatch.run(listOf(row(0, 1), row(1, 1), row(0, 3)), { source, numbers ->
            calls.add(source to numbers)
            doc(source, *numbers.map { BuilderCore.Page(it, "private$source-$it") }.toTypedArray())
        }, { engine }, {}, {}) { row, status, _, data ->
            assertFalse(data.toString().contains("private"))
            assertEquals(row.page, data.getInt("page"))
            results[row] = status
        }
        assertEquals(listOf(0 to setOf(1,3), 1 to setOf(1)), calls)
        assertEquals(listOf("1 | private0-1", "1 | private0-3", "1 | private1-1"), engine.prompts)
        assertEquals(PageBatch.Status.FLAGGED, results[row(0,1)])
        assertEquals(PageBatch.Status.UNREADABLE, results[row(0,3)])
        assertEquals(PageBatch.Status.QUIET, results[row(1,1)])
        assertEquals(1, engine.loads)
        assertEquals(1, engine.closes)
    }

    @Test fun skipsWithoutLoading() = runBlocking {
        val statuses = mutableListOf<PageBatch.Status>()
        PageBatch.run(listOf(row(0,1), row(0,2)), { _, _ ->
            doc(0, BuilderCore.Page(2, "x".repeat(2500)))
        }, { error("unexpected load") }, {}, {}) { _, status, _, _ -> statuses.add(status) }
        assertEquals(listOf(PageBatch.Status.EMPTY, PageBatch.Status.TOO_LONG), statuses)
    }

    @Test fun changedSourceStopsBeforeInference() {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                PageBatch.run(listOf(row(0,1)), { _, _ -> doc(1) }, { error("unexpected load") },
                    {}, {}) { _,_,_,_ -> fail() }
            }
        }
    }

    @Test fun cancellationReleasesEngineBeforeRecording() {
        assertThrows(InterruptedException::class.java) {
            runBlocking {
                PageBatch.run(listOf(row(0,1)), { _, _ -> doc(0, BuilderCore.Page(1,"private")) },
                    { engine }, { if (engine.prompts.isNotEmpty()) throw InterruptedException() },
                    {}) { _,_,_,_ -> fail() }
            }
        }
        assertEquals(1, engine.closes)
    }
}
