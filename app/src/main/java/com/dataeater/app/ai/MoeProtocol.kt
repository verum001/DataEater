package com.dataeater.app.ai

import com.dataeater.app.chat.ChatMessage
import org.json.JSONArray
import org.json.JSONObject

/** Text-only protocol; full history and reference passages are never silently cut. */
object MoeProtocol {
    const val CONTEXT = 4096
    const val MAX_OUTPUT = 768
    const val MAX_LINE = 262144
    fun request(id: Long, prompt: String, history: List<ChatMessage>, mode: AnswerMode, behavior: ReplyBehavior): String {
        require(id > 0)
        require(history.size <= 62) { "Conversation is too long for this experimental model." }
        val messages = JSONArray()
        fun add(role: String, content: String) { messages.put(JSONObject().put("role", role).put("content", content)) }
        add("system", behavior.instruction(mode))
        history.forEach { add(if (it.fromUser) "user" else "assistant", it.text) }
        add("user", prompt)
        val json = JSONObject().put("op", "generate").put("id", id).put("maxTokens", if (mode == AnswerMode.PAGE_TITLE || mode == AnswerMode.PAGE_INDEX || mode == AnswerMode.PAGE_CHECK) 96 else MAX_OUTPUT).put("messages", messages).toString()
        require(json.toByteArray(Charsets.UTF_8).size < MAX_LINE) { "Conversation is too large for this experimental model." }
        return json
    }
    class Reply(private val id: Long) {
        var terminal = false; private set
        var receivedText = false; private set
        fun accept(event: JSONObject): String? {
            check(!terminal) { "Unexpected data after native completion." }
            check(event.getLong("id") == id || (event.getLong("id") == -1L && event.optString("event") == "error" && event.optBoolean("fatal"))) { "Native response belongs to another request." }
            return when (event.getString("event")) {
                "text" -> event.getString("text").also { if (it.isNotEmpty()) receivedText = true }
                "prefill" -> null
                "done" -> { terminal = true; if (event.optBoolean("cancelled")) throw kotlinx.coroutines.CancellationException("Model stopped"); check(receivedText) { "The model returned no answer." }; null }
                "error" -> { terminal = true; throw IllegalStateException(event.optString("message", "Native inference failed.")) }
                else -> error("Unknown native response.")
            }
        }
    }
}

/** Qwen4 caching remains opt-in. LFM2 uses its measured 64-token prompt batch. */
internal enum class MoeProfile(val argument: String, val width: Int, val cacheMiB: Int, val minimumMiB: Int) {
    BASELINE("baseline", 4, 0, StreamedMoeAiEngine.MIN_FREE_MIB),
    BATCH8("batch8", 8, 0, 6656),
    CACHE1536("cache1536", 4, 1536, 7680),
    LFM_STREAM("lfm-stream", 64, 0, 3072),
    LFM_AUTO("lfm-auto", 64, 1536, 4135),
    ADAPTIVE("adaptive", 64, 0, 2048);

    companion object {
        fun select(cache: Boolean, info: DeviceMemory.Info): MoeProfile =
            if (cache && !info.isLowMemory && info.availableMegabytes >= CACHE1536.minimumMiB) CACHE1536 else BASELINE
    }

    fun admit(info: DeviceMemory.Info) {
        require(!info.isLowMemory && info.availableMegabytes >= minimumMiB) {
            "Close other apps. This MoE configuration needs at least $minimumMiB MiB available."
        }
    }

    fun verifyReady(event: JSONObject) {
        check(event.getInt("microbatch") == width && event.getInt("cacheMiB") == cacheMiB) {
            "Unexpected native MoE profile."
        }
    }
}

/** Copy numeric counters only. Never retain a native event, prompt or answer for diagnostics. */
internal fun moeCounters(done: JSONObject): Map<String, Number> {
    check(done.getString("event") == "done" && !done.optBoolean("cancelled"))
    return listOf(
        "promptTokens", "prefillSeconds", "prefillCpuSeconds", "prefillReadMiB",
        "prefillIoSeconds", "prefillStallSeconds", "tokens", "decodeSeconds",
        "tokensPerSecond", "decodeReadMiB", "decodeWaitSecondsPerToken",
        "decodeCacheHitPct", "cacheResidentMiB", "cacheBudgetMiB", "peakRssKiB",
    ).associateWith { key ->
        val value = done.get(key) as Number
        check(value.toDouble().isFinite() && (if (key == "decodeCacheHitPct")
            value.toDouble() == -1.0 || value.toDouble() in 0.0..100.0 else value.toDouble() >= 0))
        value
    }
}
