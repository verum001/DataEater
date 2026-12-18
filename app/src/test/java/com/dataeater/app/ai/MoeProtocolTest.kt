package com.dataeater.app.ai

import com.dataeater.app.chat.ChatMessage
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MoeProtocolTest {
    @Test fun preservesCompleteSourceHistoryAndRoles() {
        val source = "REFERENCE TEXT: F7 — 10 A.\n".repeat(40)
        val history = listOf(ChatMessage("old", true, "Which assembly?"), ChatMessage("reply", false, "Electrical."))
        val req = JSONObject(MoeProtocol.request(7, source, history, AnswerMode.DATABASE, ReplyBehavior()))
        val messages = req.getJSONArray("messages")
        assertEquals(4, messages.length()); assertEquals("system", messages.getJSONObject(0).getString("role"))
        assertEquals("user", messages.getJSONObject(1).getString("role")); assertEquals("assistant", messages.getJSONObject(2).getString("role"))
        assertEquals(source, messages.getJSONObject(3).getString("content")); assertEquals(768, req.getInt("maxTokens"))
    }
    @Test fun overLimitFailsRatherThanDroppingHistory() {
        try { MoeProtocol.request(1, "q", List(63) { ChatMessage("$it",true,"x") }, AnswerMode.DATABASE, ReplyBehavior()); fail() } catch (_: IllegalArgumentException) { }
        try { MoeProtocol.request(1, "x".repeat(300000), emptyList(), AnswerMode.DATABASE, ReplyBehavior()); fail() } catch (_: IllegalArgumentException) { }
    }
    @Test fun streamsDeltasAndRejectsCrossRequestOrLateCallbacks() {
        val reply = MoeProtocol.Reply(3)
        assertEquals("F7", reply.accept(JSONObject("{id:3,event:text,text:F7}")))
        reply.accept(JSONObject("{id:3,event:done,cancelled:false}")); assertTrue(reply.terminal)
        try { reply.accept(JSONObject("{id:3,event:text,text:x}")); fail() } catch (_: IllegalStateException) { }
        try { MoeProtocol.Reply(4).accept(JSONObject("{id:3,event:text,text:x}")); fail() } catch (_: IllegalStateException) { }
    }
    @Test fun overflowRemainsReplannableAndEmptySuccessFails() {
        try { MoeProtocol.Reply(1).accept(JSONObject().put("id",1).put("event","error").put("message","Input token ids are too long: 4000 >= 3320")); fail() }
        catch (e: IllegalStateException) { assertEquals(BoundedGeneration.Overflow(4000,3320), BoundedGeneration.overflow(e)) }
        try { MoeProtocol.Reply(1).accept(JSONObject("{id:1,event:done}")); fail() } catch (_: IllegalStateException) { }
    }
    @Test fun onlyFatalGlobalErrorsMayUseTheGlobalId() {
        try { MoeProtocol.Reply(3).accept(JSONObject("{id:-1,event:text,text:wrong}")); fail() } catch (_: IllegalStateException) { }
        try { MoeProtocol.Reply(3).accept(JSONObject("{id:-1,event:error,fatal:false,message:wrong}")); fail() } catch (_: IllegalStateException) { }
        try { MoeProtocol.Reply(3).accept(JSONObject("{id:-1,event:error,fatal:true,message:Memory}")); fail() } catch (e: IllegalStateException) { assertEquals("Memory",e.message) }
    }

    @Test fun profilesRequireHeadroomAndMatchingNativeSettings() {
        for (profile in MoeProfile.values()) {
            val info = DeviceMemory.Info(12000, profile.minimumMiB, false)
            profile.admit(info)
            assertThrows(IllegalArgumentException::class.java) { profile.admit(info.copy(isLowMemory = true)) }
            assertThrows(IllegalArgumentException::class.java) {
                profile.admit(info.copy(availableMegabytes = profile.minimumMiB - 1))
            }
            val ready = JSONObject().put("microbatch", profile.width).put("cacheMiB", profile.cacheMiB)
            profile.verifyReady(ready)
            assertThrows(IllegalStateException::class.java) { profile.verifyReady(ready.put("cacheMiB", 4000)) }
        }
        assertEquals(4, MoeProfile.BASELINE.width)
        assertEquals(0, MoeProfile.BASELINE.cacheMiB)
        assertTrue(MoeProfile.CACHE1536.minimumMiB >= MoeProfile.BASELINE.minimumMiB + 1536)
    }

    @Test fun countersExcludeTextAndRefuseInvalidOrCancelledMeasurements() {
        val done = JSONObject("""{"event":"done","text":"private","promptTokens":211,"prefillSeconds":160.2,
            "prefillCpuSeconds":90,"prefillReadMiB":1800,"prefillIoSeconds":140,"prefillStallSeconds":72,
            "tokens":8,"decodeSeconds":24,"tokensPerSecond":0.333,"decodeReadMiB":200,
            "decodeWaitSecondsPerToken":1.1,"decodeCacheHitPct":-1,"cacheResidentMiB":0,
            "cacheBudgetMiB":0,"peakRssKiB":3000000}""")
        val metrics = moeCounters(done)
        assertEquals(211, metrics["promptTokens"])
        assertEquals(160.2, metrics.getValue("prefillSeconds").toDouble(), 0.0001)
        assertFalse(metrics.containsKey("text"))
        assertThrows(IllegalStateException::class.java) { moeCounters(done.put("decodeCacheHitPct", 101)) }
        done.put("decodeCacheHitPct", 75)
        assertThrows(IllegalStateException::class.java) { moeCounters(done.put("cancelled", true)) }
        done.put("cancelled", false).remove("tokens")
        assertThrows(org.json.JSONException::class.java) { moeCounters(done) }
    }
}
