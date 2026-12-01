package com.dataeater.app.actions

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.os.Build
import android.provider.DocumentsContract

/** Metadata only. This adapter has no create, rename, move, delete or file-content method. */
object ScopedMetadata {
    data class Snapshot(val entries: List<ActionPacks.Entry>, val destinations: Map<String, Set<String>>, val documentUris: Map<String, Uri> = emptyMap())
    fun checkTree(uri: Uri) {
        require(DocumentsContract.isTreeUri(uri) && ActionPacks.validScope(uri.scheme, uri.authority, DocumentsContract.getTreeDocumentId(uri))) {
            "Choose a local device-storage subfolder, not Downloads or a storage root."
        }
    }
    fun scan(context: Context, tree: Uri): Snapshot {
        checkTree(tree)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) error("This experimental preview requires Android 10 or newer.")
        require(context.checkUriPermission(tree, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED) { "Folder read access was not granted." }
        val resolver = context.contentResolver
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        var count = 0
        val seen = mutableSetOf<String>()
        fun children(parentId: String, limit: Int): List<Pair<String, ActionPacks.Entry>> {
            val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
            val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            val result = mutableListOf<Pair<String, ActionPacks.Entry>>()
            resolver.query(uri, columns, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    require(++count <= 500 && result.size < limit) { "Folder too large for this preview. Choose a smaller subfolder." }
                    val id = c.getString(0); val name = c.getString(1); val mime = c.getString(2) ?: "application/octet-stream"
                    require(mime.length <= 160) { "Unsupported metadata." }
                    require(seen.add(id) && name.length <= 180 && name.isNotBlank()) { "Unsupported or ambiguous folder metadata." }
                    val child = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        require(DocumentsContract.isChildDocument(resolver, root, child)) { "A document is outside the granted folder." }
                    } else error("Safe folder checks need Android 10 or newer.")
                    result += id to ActionPacks.Entry("", name, mime == DocumentsContract.Document.MIME_TYPE_DIR,
                        if (c.isNull(3)) -1 else c.getLong(3), if (c.isNull(4)) -1 else c.getLong(4), mime)
                }
            } ?: error("Could not read this folder.")
            return result
        }
        val rows = children(DocumentsContract.getTreeDocumentId(tree), 30).sortedBy { it.first }
        val entries = rows.mapIndexed { index, row -> row.second.copy(handle = "entry_${index + 1}") }
        val destinations = linkedMapOf<String, Set<String>>()
        rows.forEachIndexed { i, row ->
            if (row.second.directory) destinations[entries[i].handle] = children(row.first, 100).map { it.second.name }.toSet()
        }
        return Snapshot(entries, destinations, rows.mapIndexed { i, row -> entries[i].handle to DocumentsContract.buildDocumentUriUsingTree(tree, row.first) }.toMap())
    }
}
