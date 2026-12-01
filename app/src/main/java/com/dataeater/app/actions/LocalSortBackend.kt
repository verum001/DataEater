package com.dataeater.app.actions

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.BasicFileAttributes

/** Fixed-root file operations. Pack/model data can never select the filesystem root. */
internal class LocalSortBackend(base: File, private val permission: () -> Unit,
    private val journal: (String) -> Unit, val renameOnly: Boolean = false) : SortedExecution.Backend {
    private val directory = base.canonicalFile.toPath()
    val root: String = directory.toString()
    init { permission(); require(!Files.isSymbolicLink(base.toPath())) { "Linked Downloads folder is not supported." }; require(Files.isDirectory(directory, NOFOLLOW_LINKS)) { "Downloads is unavailable." } }
    private fun path(id: String): Path {
        permission()
        val value = Paths.get(id)
        require(value.isAbsolute && value.normalize() == value && value.startsWith(directory)) { "Outside Downloads." }
        require(directory.relativize(value).nameCount <= (if(renameOnly)SortedRenaming.MAX_DEPTH+1 else 3)) { "Unsupported folder depth." }
        var cursor = directory
        require(!Files.isSymbolicLink(cursor)) { "Linked folders are not supported." }
        if (value != directory) for (part in directory.relativize(value)) {
            cursor = cursor.resolve(part)
            require(!Files.isSymbolicLink(cursor)) { "Linked files or folders are not supported." }
        }
        return value
    }
    private fun parent(id: String): Path {
        val value = path(id)
        val parts = directory.relativize(value).map { it.toString() }
        require((renameOnly && parts.size <= SortedRenaming.MAX_DEPTH) || value == directory || (parts.size in 1..2 && ActionPacks.folded(parts[0]) == "sorted" &&
            (parts.size == 1 || RepeatSortPlanning.categories.any { ActionPacks.folded(it) == ActionPacks.folded(parts[1]) }))) { "Unsupported directory." }
        require(Files.isDirectory(value, NOFOLLOW_LINKS)) { "Folder is unavailable." }
        return value
    }
    private fun node(value: Path): SortedExecution.Node {
        path(value.toString())
        val attrs = Files.readAttributes(value, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        require(attrs.isDirectory || attrs.isRegularFile) { "Unsupported filesystem item." }
        return SortedExecution.Node(value.toString(),value.fileName.toString(),attrs.isDirectory,attrs.size(),attrs.lastModifiedTime().toMillis())
    }
    override fun children(parent: String): List<SortedExecution.Node> {
        val value = parent(parent); val result = mutableListOf<SortedExecution.Node>()
        Files.newDirectoryStream(value).use { entries -> for (entry in entries) {
            require(result.size < 10000) { "A folder contains more than 10,000 items." }
            result += node(entry)
        } }
        require(result.map { ActionPacks.folded(it.name) }.distinct().size == result.size) { "Ambiguous folder entries." }
        return result
    }
    override fun child(parent: String, id: String): SortedExecution.Node? {
        val directory = parent(parent); val value = path(id)
        require(value.parent == directory) { "Not a direct child." }
        return if (Files.exists(value, NOFOLLOW_LINKS)) node(value) else null
    }
    override fun create(parent: String, name: String): SortedExecution.Node {
        require(!renameOnly && ActionPacks.safeName(name))
        val directory = parent(parent)
        require((directory == this.directory && name == "Sorted") ||
            (directory.parent == this.directory && ActionPacks.folded(directory.fileName.toString()) == "sorted" && name in RepeatSortPlanning.categories))
        return node(Files.createDirectory(directory.resolve(name)))
    }
    override fun move(source: SortedExecution.Node, from: String, to: String): SortedExecution.Node = moveNamed(source,from,to,source.name)
    override fun moveNamed(source: SortedExecution.Node, from: String, to: String, name: String): SortedExecution.Node {
        require(ActionPacks.safeName(name) && (name == source.name || (source.name.endsWith(".pdf",true) && name.endsWith(".pdf",true))))
        require(!renameOnly && from == root && ActionPacks.safeName(source.name))
        val original = path(source.id); val destination = parent(to)
        require(original.parent == directory && node(original) == source && !source.directory)
        val parts = directory.relativize(destination).map { it.toString() }
        require(parts.size == 2 && ActionPacks.folded(parts[0]) == "sorted" &&
            RepeatSortPlanning.categories.any { ActionPacks.folded(it) == ActionPacks.folded(parts[1]) })
        val target = destination.resolve(name); path(target.toString())
        require(!Files.exists(target, NOFOLLOW_LINKS)) { "Destination already exists." }
        // No REPLACE_EXISTING, copy/delete fallback or alternate root.
        return node(Files.move(original,target))
    }
    fun current(source: SortedExecution.Node): SortedExecution.Node? {
        val p=path(source.id)
        return child(if(renameOnly)requireNotNull(p.parent).toString() else root,source.id)
    }
    fun renameReviewed(source: SortedExecution.Node, name: String, hash: String): SortedExecution.Node {
        require(renameOnly && source.name.endsWith(".pdf",true) && ActionPacks.safeName(name) && name.endsWith(".pdf",true))
        require(current(source)==source && verifyEvidence(source,hash)) { "PDF changed after review." }
        val original=path(source.id);val folder=parent(requireNotNull(original.parent).toString())
        require(children(folder.toString()).none { ActionPacks.folded(it.name)==ActionPacks.folded(name) }) { "Name already exists in this folder." }
        val target=folder.resolve(name);path(target.toString())
        return node(Files.move(original,target))
    }
    fun openPdf(source: SortedExecution.Node): java.io.InputStream {
        require(source.name.endsWith(".pdf",true) && source.size in 1..PdfNames.MAX_FILE_BYTES && current(source) == source && !source.directory)
        return Files.newInputStream(path(source.id), NOFOLLOW_LINKS)
    }
    override fun verifyEvidence(source: SortedExecution.Node, sha256: String?): Boolean {
        if (sha256 == null) return true
        val digest=java.security.MessageDigest.getInstance("SHA-256")
        openPdf(source).use { stream ->
            val buffer=ByteArray(65536);var total=0L
            while(true) { val count=stream.read(buffer);if(count<0)break;total+=count;require(total<=PdfNames.MAX_FILE_BYTES && total<=source.size);digest.update(buffer,0,count) }
            require(total==source.size)
        }
        return current(source)==source && digest.digest().joinToString(""){"%02x".format(it)}==sha256
    }
    override fun record(event: String) { permission(); journal(event) }
}
