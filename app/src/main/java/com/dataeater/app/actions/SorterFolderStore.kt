package com.dataeater.app.actions

import android.content.Context
import android.content.Intent
import android.net.Uri

/** Remembered scope is not execution approval. Every Start and Confirm rechecks access/content. */
class SorterFolderStore(private val context: Context, packId: String) {
    private val preferences = context.getSharedPreferences("sorter-folders", Context.MODE_PRIVATE)
    private val key = packId.also { require(it.length <= 100 && Regex("[a-z0-9]+(?:[.-][a-z0-9]+)*").matches(it)) }
    fun hasSavedScope():Boolean = preferences.contains(key)
    fun restore(): Uri? = runCatching {
        val value = preferences.getString(key, null) ?: return null
        val uri = Uri.parse(value); ScopedMetadata.checkTree(uri)
        uri.takeIf { context.contentResolver.persistedUriPermissions.any { grant -> grant.uri == uri && grant.isReadPermission && grant.isWritePermission } }
    }.getOrNull()
    fun remember(uri: Uri) {
        ScopedMetadata.checkTree(uri)
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        require(context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission && it.isWritePermission }) { "Persistent folder access was not granted." }
        require(preferences.edit().putString(key, uri.toString()).commit()) { "Could not remember the chosen folder. Please try again." }
    }
    fun forget() { require(preferences.edit().remove(key).commit()) { "Could not clear the saved folder." } }
}
