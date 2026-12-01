package com.dataeater.app.actions

import java.io.File
import java.nio.file.Files

/** Only Android primary-storage tree IDs selected by the user can establish a custom local root. */
internal object FileSorterRoot {
    fun isSorted(documentId: String): Boolean = documentId.removePrefix("primary:").split('/').any { ActionPacks.folded(it) == "sorted" }
    fun resolve(storage: File, documentId: String): File {
        require(documentId.startsWith("primary:")) { "Choose a folder in internal device storage." }
        val relative = documentId.removePrefix("primary:")
        val parts = relative.split('/')
        require(parts.isNotEmpty() && parts.all { ActionPacks.safeName(it) && it !in setOf(".", "..") }) { "Choose a local subfolder, not a storage root." }
        require(parts.first().lowercase(java.util.Locale.ROOT) != "android") { "Android app-storage folders are not supported." }
        var selected = storage.canonicalFile
        for (part in parts) { selected = File(selected, part); require(!Files.isSymbolicLink(selected.toPath())) { "Linked folders are not supported." } }
        require(selected.canonicalFile.toPath().startsWith(storage.canonicalFile.toPath()) && selected.isDirectory) { "Selected folder is unavailable." }
        return selected
    }
}
