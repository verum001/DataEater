package com.dataeater.app.ai

import com.dataeater.app.chat.ChatMessage
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class ModelLoadingTest {
    private class Fake(val loading: suspend () -> Unit = {}) : LocalAiEngine {
        override val modelName="invented";var closed=0;var closeFails=false
        override suspend fun load()=loading()
        override fun close() { closed++;if(closeFails)error("cleanup failed") }
        override suspend fun generate(prompt:String,mode:AnswerMode,history:List<ChatMessage>,behavior:ReplyBehavior,onNewText:(String)->Unit) {}
    }
    @Test fun successfulCandidateIsTransferredWithoutClosing()=runBlocking {
        val f=Fake();assertSame(f,ModelLoading.load(f));assertEquals(0,f.closed);f.close()
    }
    @Test fun failedLoadClosesCandidateAndPreservesOriginalError()=runBlocking {
        val f=Fake { error("load failed") };f.closeFails=true
        try { ModelLoading.load(f);fail() } catch(e:IllegalStateException) { assertEquals("load failed",e.message) }
        assertEquals(1,f.closed)
    }
    @Test fun cancelledLoadClosesCandidateAndNeverPublishes()=runBlocking {
        val started=CompletableDeferred<Unit>();val f=Fake { started.complete(Unit);awaitCancellation() };var published=false
        val job=launch { ModelLoading.load(f);published=true };started.await();job.cancelAndJoin()
        assertEquals(1,f.closed);assertFalse(published)
    }
    @Test fun nonInterruptibleInitializationFinishingAfterCancellationStillCloses()=runBlocking {
        val started=CompletableDeferred<Unit>();val finish=CompletableDeferred<Unit>()
        val f=Fake { withContext(NonCancellable) { started.complete(Unit);finish.await() } };var published=false
        val job=launch { ModelLoading.load(f);published=true };started.await();job.cancel();finish.complete(Unit);job.join()
        assertEquals(1,f.closed);assertFalse(published)
    }
}
