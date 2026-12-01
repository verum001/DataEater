package com.dataeater.app.actions

import android.content.Context
import android.os.Build
import android.os.Environment
import java.io.File
import java.io.FileOutputStream

/** Defaults to Downloads; custom local roots come only from a user-granted Android tree URI. */
internal object DownloadsSortAccess {
    fun allowed(context: Context): Boolean = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else
        listOf(android.Manifest.permission.READ_EXTERNAL_STORAGE,android.Manifest.permission.WRITE_EXTERNAL_STORAGE).all {
            androidx.core.content.ContextCompat.checkSelfPermission(context,it) == android.content.pm.PackageManager.PERMISSION_GRANTED
        }
    @Suppress("DEPRECATION")
    fun open(context: Context, tree: android.net.Uri? = null): LocalSortBackend {
        val base = if (tree == null) Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) else {
            ScopedMetadata.checkTree(tree)
            require(tree.authority == "com.android.externalstorage.documents") { "Choose a folder in internal device storage." }
            FileSorterRoot.resolve(Environment.getExternalStorageDirectory(), android.provider.DocumentsContract.getTreeDocumentId(tree))
        }
        fun permission() {
            if (!allowed(context)) throw SecurityException("Allow file access to sort this folder.")
            if (tree != null) require(context.contentResolver.persistedUriPermissions.any {
                it.uri == tree && it.isReadPermission && it.isWritePermission
            }) { "Selected folder access was revoked. Choose it again." }
        }
        permission()
        val journal = File(File(context.filesDir,"sorter-results").apply { mkdirs() },"${java.util.UUID.randomUUID()}.txt")
        return LocalSortBackend(base,::permission, { event ->
            require(journal.length() < 2 * 1024 * 1024)
            FileOutputStream(journal,true).use { it.write((event+"\n").toByteArray());it.fd.sync() }
        }, renameOnly = tree != null && FileSorterRoot.isSorted(android.provider.DocumentsContract.getTreeDocumentId(tree)))
    }
}
