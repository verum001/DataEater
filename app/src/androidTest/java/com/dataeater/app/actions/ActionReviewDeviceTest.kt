package com.dataeater.app.actions

import android.provider.DocumentsContract
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

/** Native JSON/URI compatibility only; actual SAF permission is checked separately in the app. */
class ActionReviewDeviceTest {
    @Test fun androidTreeEncodingAndOneUseMetadataCheck() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val packText = context.assets.open("action-packs/download-folder-sorter.json").bufferedReader().use { it.readText() }
        val tree = DocumentsContract.buildTreeDocumentUri("com.android.externalstorage.documents", "primary:Download/Synthetic + папка")
        val file = ActionPacks.Entry("file1", "invoice.pdf", false, 100, 10)
        val dir = ActionPacks.Entry("dir1", "Documents", true, 0, 9)
        val original = ActionReview.Inventory(listOf(file, dir), mapOf("dir1" to emptySet()), mapOf("file1" to "opaque-file", "dir1" to "opaque-dir"))
        val plan = listOf(ActionPacks.Proposal("a1", "files.move", "file1", null, "dir1"))
        val grants = setOf("folder.read_metadata", "folder.organise")
        val review = ActionReview { android.os.SystemClock.elapsedRealtime() }
        val request = review.begin(packText, tree.toString(), original, plan, setOf("a1"), grants)
        assertEquals(1, review.finish(request, packText, tree.toString(), original, grants).actionsChecked)
        try { review.finish(request, packText, tree.toString(), original, grants); fail("Replay accepted") } catch (_: IllegalArgumentException) { }
        val stale = review.begin(packText, tree.toString(), original, plan, setOf("a1"), grants)
        try {
            review.finish(stale, packText, tree.toString(), original.copy(entries = listOf(file.copy(modified = 11), dir)), grants)
            fail("Changed metadata accepted")
        } catch (_: IllegalArgumentException) { }
        try { ActionPacks.requireWriteBackend(); fail("Mutation gate opened") } catch (_: IllegalArgumentException) { }
    }
}
