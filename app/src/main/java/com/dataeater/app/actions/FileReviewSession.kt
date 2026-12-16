package com.dataeater.app.actions

import java.io.File
import java.security.MessageDigest

/** New chats have independent review checkpoints; no global decisions or approvals are inherited. */
internal class FileReviewSession(files: File, sessionId: String) {
    init { require(sessionId.isNotBlank()) }
    private val id = MessageDigest.getInstance("SHA-256").digest(sessionId.toByteArray()).joinToString("") { "%02x".format(it) }
    private val root = File(files, "session-file-review/$id")
    val progress = File(root, "progress")
    val checkpoints = File(root, "checkpoints")
    val operations = File(root, "operations")
}
