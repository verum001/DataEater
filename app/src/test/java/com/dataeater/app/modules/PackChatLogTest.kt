package com.dataeater.app.modules

import com.dataeater.app.chat.*
import org.junit.Assert.*
import org.junit.Test

class PackChatLogTest {
    private fun action() = Modules.parse(java.io.File("src/main/assets/action-packs/download-folder-sorter.json").readText())
    @Test fun knowledgeAndActionPacksKeepOneConversationAndItsMessages() {
        val repo = InMemorySessionRepository(); val controller = SessionController(repo)
        val initial = controller.start()
        controller.append(ChatMessage("question", true, "Keep this existing question"))
        val action = action()
        val loaded = controller.activatePack(action.fingerprint, false, PackChatLog.start(action, "start"))!!
        assertEquals(initial.id, loaded.id); assertEquals(initial.title, loaded.title)
        assertEquals("question", loaded.messages.first().id); assertEquals(1, controller.sessions.size)
        val knowledge = Modules.knowledge("survival.dataeater")
        val switched = controller.activatePack(knowledge.fingerprint, true, ChatMessage("knowledge", false, knowledge.name))!!
        assertEquals(initial.id, switched.id); assertEquals(3, switched.messages.size)
        assertEquals(1, controller.sessions.size)
        assertEquals(switched, repo.find(initial.id))
    }
    @Test fun reloadAddsAStartCardWithoutClearingHistoryAndOnlyLatestIsInteractive() {
        val action = action(); val first = PackChatLog.start(action, "first"); val second = PackChatLog.start(action, "second")
        val messages = listOf(first, ChatMessage("reply", false, "No files changed"), second)
        assertEquals("second", PackChatLog.latestStart(messages, action.fingerprint))
        assertEquals(3, messages.size)
        assertNull(PackChatLog.latestStart(messages, "0".repeat(64)))
        assertNull(PackChatLog.latestStart(listOf(first.copy(fromUser = true)), action.fingerprint))
    }
    @Test fun startCardMarkersAndMessagesSurviveExistingSessionCodec() {
        val action = action()
        val session = Session("same-chat", "Same chat", messages = listOf(PackChatLog.start(action, "start")), moduleFingerprint = action.fingerprint, useDatabase = false)
        assertEquals(session, SessionCodec.decodeSession(SessionCodec.encodeSession(session)))
        assertEquals("start", PackChatLog.latestStart(SessionCodec.decodeSession(SessionCodec.encodeSession(session))!!.messages, action.fingerprint))
    }
    @Test fun failedPackSelectionSavePreservesSelectionAndConversation() {
        val base = InMemorySessionRepository(); var fail = false
        val repo = object : SessionRepository by base { override fun save(session: Session): Boolean = if (fail) false else base.save(session) }
        val controller = SessionController(repo); val before = controller.start(); fail = true
        val action = action()
        assertNull(controller.activatePack(action.fingerprint, false, PackChatLog.start(action, "start")))
        assertEquals(before, controller.active); assertEquals(listOf(before), controller.sessions)
        assertEquals(before, base.find(before.id))
    }
}
