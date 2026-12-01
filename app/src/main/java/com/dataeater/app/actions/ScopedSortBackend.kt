package com.dataeater.app.actions

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.DocumentsContract as D
import java.io.File
import java.io.FileOutputStream

/** Local DocumentsProvider only. The selected tree is the complete authority boundary. */
class ScopedSortBackend(private val context: Context, private val tree: Uri) : SortedExecution.Backend {
    private val resolver = context.contentResolver
    val root: String = D.getTreeDocumentId(tree)
    private val rootUri = D.buildDocumentUriUsingTree(tree, root)
    private val journal = File(File(context.filesDir, "sorter-results").apply { mkdirs() }, "${java.util.UUID.randomUUID()}.txt")
    init {
        ScopedMetadata.checkTree(tree); permission()
        val node = read(rootUri)
        if (node.id != root || !node.directory) throw java.io.FileNotFoundException("The working folder is unavailable.")
    }
    private fun permission() {
        for (flag in listOf(Intent.FLAG_GRANT_READ_URI_PERMISSION, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)) {
            require(context.checkUriPermission(tree, Process.myPid(), Process.myUid(), flag) == PackageManager.PERMISSION_GRANTED) { "Choose a folder with read and write access." }
        }
    }
    private fun uri(id: String): Uri {
        permission()
        val value = D.buildDocumentUriUsingTree(tree, id)
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            require(id == root || D.isChildDocument(resolver, rootUri, value)) { "Document is outside the selected folder." }
        } else error("Folder sorting requires Android 10 or newer.")
        return value
    }
    private fun returned(value: Uri): SortedExecution.Node {
        require(value.scheme == tree.scheme && value.authority == tree.authority)
        return read(uri(D.getDocumentId(value)))
    }
    private fun read(value: Uri): SortedExecution.Node {
        val columns = arrayOf(D.Document.COLUMN_DOCUMENT_ID, D.Document.COLUMN_DISPLAY_NAME, D.Document.COLUMN_MIME_TYPE, D.Document.COLUMN_SIZE, D.Document.COLUMN_LAST_MODIFIED)
        return (resolver.query(value, columns, null, null, null) ?: throw java.io.FileNotFoundException("Document unavailable.")).use { c ->
            if (!c.moveToFirst()) throw java.io.FileNotFoundException("Document unavailable.")
            SortedExecution.Node(c.getString(0), c.getString(1), c.getString(2) == D.Document.MIME_TYPE_DIR,
                if (c.isNull(3)) -1 else c.getLong(3), if (c.isNull(4)) -1 else c.getLong(4))
        }
    }
    override fun child(parent: String, id: String): SortedExecution.Node? {
        uri(parent)
        // Query direct membership first: providers may throw when finding the path of
        // the old document ID after a successful move. Absence is a valid outcome.
        var found = false; var count = 0
        requireNotNull(resolver.query(D.buildChildDocumentsUriUsingTree(tree, parent),
            arrayOf(D.Document.COLUMN_DOCUMENT_ID), null, null, null)).use { c ->
            while (c.moveToNext()) {
                require(++count <= 10000) { "A folder contains more than 10,000 items." }
                if (c.getString(0) == id) { require(!found) { "Ambiguous document identity." }; found = true }
            }
        }
        return if (found) read(uri(id)) else null
    }
    override fun named(parent: String, name: String): SortedExecution.Node? {
        uri(parent)
        var match: String? = null; var count = 0
        requireNotNull(resolver.query(D.buildChildDocumentsUriUsingTree(tree, parent), arrayOf(D.Document.COLUMN_DOCUMENT_ID, D.Document.COLUMN_DISPLAY_NAME), null, null, null)).use { c ->
            while (c.moveToNext()) {
                require(++count <= 10000) { "A category contains more than 10,000 items." }
                if (ActionPacks.folded(c.getString(1)) == ActionPacks.folded(name)) { require(match == null) { "Ambiguous destination names." }; match = c.getString(0) }
            }
        }
        return match?.let { read(uri(it)) }
    }
    override fun children(parent: String): List<SortedExecution.Node> {
        uri(parent)
        val result = mutableListOf<SortedExecution.Node>()
        val columns = arrayOf(D.Document.COLUMN_DOCUMENT_ID, D.Document.COLUMN_DISPLAY_NAME, D.Document.COLUMN_MIME_TYPE, D.Document.COLUMN_SIZE, D.Document.COLUMN_LAST_MODIFIED)
        requireNotNull(resolver.query(D.buildChildDocumentsUriUsingTree(tree, parent), columns, null, null, null)).use { c ->
            while (c.moveToNext()) {
                require(result.size < 10000) { "A folder contains more than 10,000 items." }
                val id = c.getString(0); val name = c.getString(1)
                require(name.isNotBlank() && name.length <= 255); uri(id)
                result += SortedExecution.Node(id, name, c.getString(2) == D.Document.MIME_TYPE_DIR,
                    if (c.isNull(3)) -1 else c.getLong(3), if (c.isNull(4)) -1 else c.getLong(4))
            }
        }
        require(result.map { it.id }.distinct().size == result.size && result.map { ActionPacks.folded(it.name) }.distinct().size == result.size) { "Ambiguous folder entries." }
        return result
    }
    override fun create(parent: String, name: String): SortedExecution.Node {
        require(ActionPacks.safeName(name))
        return returned(requireNotNull(D.createDocument(resolver, uri(parent), D.Document.MIME_TYPE_DIR, name)))
            .also { uri(it.id) }
    }
    override fun move(source: SortedExecution.Node, from: String, to: String): SortedExecution.Node =
        returned(requireNotNull(D.moveDocument(resolver, uri(source.id), uri(from), uri(to)))).also { uri(it.id) }
    override fun record(event: String) {
        require(journal.length() < 2 * 1024 * 1024)
        FileOutputStream(journal, true).use { stream -> stream.write((event + "\n").toByteArray()); stream.fd.sync() }
    }
}
