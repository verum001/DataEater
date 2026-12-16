package com.dataeater.app.ai

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Own the native candidate until load completes in a still-active coroutine.
 * Native initialization may be non-interruptible; release it when control returns.
 */
object ModelLoading {
    suspend fun <T : LocalAiEngine> load(candidate: T): T {
        try {
            currentCoroutineContext().ensureActive()
            candidate.load()
            currentCoroutineContext().ensureActive()
            return candidate
        } catch (problem: Throwable) {
            // Preserve the original cancellation/error if native cleanup also fails.
            runCatching { candidate.close() }
            throw problem
        }
    }
}
