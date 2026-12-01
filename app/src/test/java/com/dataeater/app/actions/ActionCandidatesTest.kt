package com.dataeater.app.actions

import org.junit.Assert.*
import org.junit.Test

class ActionCandidatesTest {
    private val pack get() = ActionPacks.parse(javaClass.classLoader!!.getResourceAsStream("download-folder-sorter.action.json")!!.bufferedReader().use { it.readText() })
    private val grants = setOf("folder.read_metadata", "folder.organise")
    private fun file(id: String, name: String) = ActionPacks.Entry(id, name, false, 10, 1)
    private fun dir(id: String, name: String) = ActionPacks.Entry(id, name, true, 0, 1)
    private fun reject(block: () -> Unit) { try { block(); fail("Must reject") } catch (_: Exception) {} }
    private fun board(entries: List<ActionPacks.Entry>, occupied: Map<String, Set<String>> = emptyMap()) = ActionCandidates.prepare(pack, entries, occupied, grants)
    private fun resolve(raw: String, entries: List<ActionPacks.Entry>, occupied: Map<String, Set<String>> = emptyMap()) = ActionCandidates.resolve(raw, board(entries, occupied), pack, entries, occupied, grants)

    @Test fun reuseExistingFolderWithoutCreatingDuplicate() {
        val e = listOf(file("f1", "invoice.pdf"), dir("d1", "Documents")); val o = mapOf("d1" to emptySet<String>())
        assertEquals(1, board(e, o).choices.size)
        val p = resolve("""{"choices":["c1"]}""", e, o)
        assertEquals(1, p.size); assertEquals("d1", p.single().parent)
    }
    @Test fun deduplicatesNewDirectoryAndUsesAppOrder() {
        val e = listOf(file("f1", "one.jpg"), file("f2", "two.png"))
        val p = resolve("""{"choices":["c2","c1"]}""", e)
        assertEquals(listOf("files.create_directory", "files.move", "files.move"), p.map { it.tool })
        assertEquals("Photos", p.first().name); assertEquals(listOf("f1", "f2"), p.drop(1).map { it.source })
        assertTrue(p.drop(1).all { it.parent == "a1" })
    }
    @Test fun excludesCaseAndCompatibilityCollisions() {
        val e = listOf(file("f1", "invoice.pdf"), dir("d1", "Documents"))
        for (name in listOf("INVOICE.PDF", "ｉｎｖｏｉｃｅ.pdf")) assertTrue(board(e, mapOf("d1" to setOf(name))).choices.isEmpty())
        reject { resolve("""{"choices":["c1"]}""", e, mapOf("d1" to setOf("invoice.pdf"))) }
    }
    @Test fun unscannedDirectoryAndRootFileCannotBeDestinations() {
        assertTrue(board(listOf(file("f1", "invoice.pdf"), dir("d1", "Documents"))).choices.isEmpty())
        assertTrue(board(listOf(file("f1", "invoice.pdf"), file("f2", "Documents"))).choices.isEmpty())
    }
    @Test fun duplicateUnknownAndConflictingSelectionsFail() {
        val e = listOf(file("f1", "invoice.pdf"), dir("d1", "Invoices")); val o = mapOf("d1" to emptySet<String>())
        for (raw in listOf("""{"choices":["c1","c1"]}""", """{"choices":["c1","c2"]}""", """{"choices":["c999"]}""",
            """{"choices":["c1"],"approve":true}""", """{"choices":[1]}""", """{"choices":null}""")) reject { resolve(raw, e, o) }
    }
    @Test fun strictSyntaxAndDuplicateKeyProtectionRemain() {
        val e = listOf(file("f1", "invoice.pdf"))
        for (raw in listOf("{choices:[]}", "{'choices':[]}", """{"choices":[],"choices":[]}""", "```json\n{\"choices\":[]}\n```", """{"choices":[]} trailing""")) reject { resolve(raw, e) }
    }
    @Test fun pathsToolsAndApprovalStringsAreNotChoices() {
        val e = listOf(file("f1", "invoice.pdf"))
        for (id in listOf("../outside", "/sdcard/other", "shell.run", "files.delete", "content://other", "approve")) reject {
            resolve(org.json.JSONObject().put("choices", listOf(id)).toString(), e)
        }
        assertTrue(resolve("""{"choices":[]}""", e).isEmpty())
    }
    @Test fun unsafeAndUnknownNamesHaveNoChoices() {
        for (name in listOf("x9.bin", "line\n.txt", ".hidden.pdf", "a:b.pdf")) assertTrue(board(listOf(file("f1", name))).choices.isEmpty())
    }
    @Test fun sizeLimitsRejectInsteadOfSilentlyTruncating() {
        val e = List(15) { file("f$it", "$it.pdf") } + List(15) { dir("d$it", "Folder$it") }
        reject { board(e, (0..14).associate { "d$it" to emptySet<String>() }) }
        reject { resolve(org.json.JSONObject().put("choices", (1..11).map { "c$it" }).toString(), List(11) { file("f$it", "$it.pdf") }) }
    }
    @Test fun finalValidatorStillEnforcesPermissionsAndPaths() {
        val e = listOf(file("f1", "invoice.pdf")); val b = board(e)
        reject { ActionCandidates.resolve("""{"choices":["c1"]}""", b, pack, e, emptyMap(), setOf("folder.read_metadata")) }
        reject { ActionCandidates.resolve("""{"choices":["c1"]}""", b.copy(destinations = listOf(ActionCandidates.Destination("d1", "../outside", null))), pack, e, emptyMap(), grants) }
    }
    @Test fun ambiguousNamesAndHandlesStillRejected() {
        reject { board(listOf(file("f1", "invoice.pdf"), file("f2", "INVOICE.PDF"))) }
        reject { board(listOf(file("same", "one.pdf"), file("same", "two.pdf"))) }
    }
    @Test fun standardFolderTypeMismatchIsNotOfferedButCustomFoldersRemainChoices() {
        val e = listOf(file("f1", "IMG_8291.jpg"), dir("d1", "DOCUMENTS"), dir("d2", "Manuals"))
        val b = board(e, mapOf("d1" to emptySet(), "d2" to emptySet()))
        val destinationIds = b.choices.map { it.destination }.toSet()
        val offered = b.destinations.filter { it.id in destinationIds }.map { it.name }.toSet()
        assertEquals(setOf("Photos", "Manuals"), offered)
        assertFalse(offered.contains("DOCUMENTS"))
    }
}
