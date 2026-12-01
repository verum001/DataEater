package com.dataeater.app.modules

import com.dataeater.app.chat.ChatMessage

/** Persisted cards describe a pack; they never persist grants or executable requests. */
object PackChatLog {
    fun startContext(fingerprint: String): String {
        require(Regex("[0-9a-f]{64}").matches(fingerprint))
        return "action-pack:start:$fingerprint"
    }
    fun start(module: Modules.Definition, id: String) = ChatMessage(id, false,
        "${module.displayName}\n${module.description}", contextKey = startContext(module.fingerprint))
    fun latestStart(messages: List<ChatMessage>, fingerprint: String): String? =
        messages.lastOrNull { !it.fromUser && it.contextKey == startContext(fingerprint) }?.id
}
