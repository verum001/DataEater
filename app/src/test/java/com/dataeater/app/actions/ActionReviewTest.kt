package com.dataeater.app.actions

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

class ActionReviewTest {
    private val packText get() = javaClass.classLoader!!.getResourceAsStream("download-folder-sorter.action.json")!!.bufferedReader().use { it.readText() }
    private val scope = "content://com.android.externalstorage.documents/tree/primary%3ADownload%2FTest"
    private val grants = setOf("folder.read_metadata", "folder.organise")
    private val file = ActionPacks.Entry("file1", "invoice28371.pdf", false, 100, 10)
    private val dir = ActionPacks.Entry("dir1", "Documents", true, 0, 9)
    private val inventory get() = ActionReview.Inventory(listOf(file, dir), mapOf("dir1" to setOf("old.pdf")), mapOf("file1" to "file-id", "dir1" to "dir-id"))
    private val move = ActionPacks.Proposal("a1", "files.move", "file1", null, "dir1")
    private fun reject(block: () -> Unit) { try { block(); fail("Must reject") } catch (_: IllegalArgumentException) { } }
    private fun begin(session: ActionReview, source: ActionReview.Inventory = inventory, plan: List<ActionPacks.Proposal> = listOf(move), selected: Set<String> = plan.map { it.id }.toSet()) =
        session.begin(packText, scope, source, plan, selected, grants)

    @Test fun matchingInventoryChecksExactlyOnceWithoutEnablingWrites() {
        val session = ActionReview { 1000 }
        val request = begin(session)
        val result = session.finish(request, packText, scope, inventory, grants)
        assertEquals(1, result.actionsChecked); assertEquals(64, result.binding.length)
        reject { session.finish(request, packText, scope, inventory, grants) }
        reject { ActionPacks.requireWriteBackend() }
    }
    @Test fun metadataDestinationsAndDocumentIdentitiesAreBound() {
        val original = inventory
        val changed = listOf(
            original.copy(entries = listOf(file.copy(size = 101), dir)),
            original.copy(entries = listOf(file.copy(modified = 11), dir)),
            original.copy(entries = listOf(file.copy(name = "different.pdf"), dir)),
            original.copy(entries = listOf(file.copy(mimeType = "text/plain"), dir)),
            original.copy(entries = listOf(file, dir.copy(modified = 12))),
            original.copy(destinations = mapOf("dir1" to setOf("old.pdf", file.name))),
            original.copy(documents = original.documents + ("file1" to "replacement-id")),
            original.copy(documents = original.documents + ("dir1" to "replacement-dir")),
        )
        for (current in changed) {
            val session = ActionReview { 1000 }; val request = begin(session)
            reject { session.finish(request, packText, scope, current, grants) }
            reject { session.finish(request, packText, scope, original, grants) }
        }
    }
    @Test fun revokedPermissionChangedPackAndChangedScopeConsumeTheRequest() {
        for (change in 0..2) {
            val session = ActionReview { 1 }; val request = begin(session)
            reject { session.finish(request, if (change == 0) "$packText " else packText,
                if (change == 1) scope.replace("Test", "Other") else scope, inventory,
                if (change == 2) setOf("folder.read_metadata") else grants) }
            reject { session.finish(request, packText, scope, inventory, grants) }
        }
    }
    @Test fun expiryClockRollbackAndExplicitInvalidationAreRejected() {
        for (time in listOf(1L + ActionReview.MAX_AGE_MS + 1, 0L)) {
            var clock = 1L; val session = ActionReview { clock }; val request = begin(session)
            clock = time; reject { session.finish(request, packText, scope, inventory, grants) }
        }
        val session = ActionReview { 1 }; val request = begin(session); session.invalidate()
        reject { session.finish(request, packText, scope, inventory, grants) }
    }
    @Test fun newCheckProcessOrForgedRequestCannotReplayAnOldOne() {
        val session = ActionReview { 1 }; val first = begin(session); begin(session)
        reject { session.finish(first, packText, scope, inventory, grants) }
        val fresh = begin(session)
        reject { ActionReview { 1 }.finish(fresh, packText, scope, inventory, grants) }
        reject { session.finish(ActionReview.Request(), packText, scope, inventory, grants) }
    }
    @Test fun deselectionCannotKeepAnOrphanMoveOrUnknownAction() {
        val create = ActionPacks.Proposal("a1", "files.create_directory", null, "Invoices", null)
        val child = move.copy(id = "a2", parent = "a1")
        val session = ActionReview { 1 }
        reject { begin(session, plan = listOf(create, child), selected = setOf("a2")) }
        reject { begin(session, selected = emptySet()) }
        reject { begin(session, selected = setOf("unknown")) }
        val request = begin(session, plan = listOf(create, child), selected = setOf("a1"))
        assertEquals(1, session.finish(request, packText, scope, inventory, grants).actionsChecked)
        reject { begin(session, plan = listOf(move.copy(name = "extra.pdf"))) }
    }
    @Test fun scopeAndMissingInventoriesFailClosed() {
        val session = ActionReview { 1 }
        for (uri in listOf(scope.replace("%2FTest", ""), scope.replace("content:", "file:"), scope.replace("com.android.externalstorage.documents", "cloud.provider"), "$scope?extra=true", scope.replace("Test", "%2E%2E"))) {
            reject { session.begin(packText, uri, inventory, listOf(move), setOf("a1"), grants) }
        }
        reject { begin(session, inventory.copy(documents = emptyMap())) }
        reject { begin(session, inventory.copy(destinations = emptyMap())) }
        reject { begin(session, inventory.copy(entries = listOf(file.copy(size = -1), dir))) }
        reject { begin(session, inventory.copy(entries = listOf(file.copy(modified = -1), dir))) }
    }
    @Test fun mutableCallerObjectsCannotRewriteTheRecordedSelection() {
        val entries = inventory.entries.toMutableList(); val names = inventory.destinations.getValue("dir1").toMutableSet()
        val docs = inventory.documents.toMutableMap(); val chosen = mutableSetOf("a1"); val plan = mutableListOf(move)
        val session = ActionReview { 1 }
        val request = session.begin(packText, scope, ActionReview.Inventory(entries, mapOf("dir1" to names), docs), plan, chosen, grants)
        entries.clear(); names.add(file.name); docs.clear(); chosen.clear(); plan.clear()
        assertEquals(1, session.finish(request, packText, scope, inventory, grants).actionsChecked)
    }
    @Test fun equivalentQueryOrderingHasTheSameBinding() {
        val first = ActionReview { 1 }; val a = first.finish(begin(first), packText, scope, inventory, grants)
        val second = ActionReview { 1 }; val reordered = inventory.copy(entries = inventory.entries.reversed())
        val b = second.finish(begin(second, reordered), packText, scope, inventory, grants)
        assertEquals(a.binding, b.binding)
    }
    @Test fun concurrentDoubleCheckProducesOneResult() {
        val session = ActionReview { 1 }; val request = begin(session)
        val start = CountDownLatch(1); val successes = AtomicInteger(); val failures = AtomicInteger()
        val threads = List(2) { Thread {
            start.await()
            try { session.finish(request, packText, scope, inventory, grants); successes.incrementAndGet() }
            catch (_: IllegalArgumentException) { failures.incrementAndGet() }
        }.also { it.start() } }
        start.countDown(); threads.forEach { it.join() }
        assertEquals(1, successes.get()); assertEquals(1, failures.get())
    }
}
