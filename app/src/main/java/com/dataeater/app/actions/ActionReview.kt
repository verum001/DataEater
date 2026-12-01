package com.dataeater.app.actions

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest

/** Read-only preflight. A check request is never authority to execute a file operation. */
class ActionReview(private val now: () -> Long) {
    companion object { const val MAX_AGE_MS = 120_000L }
    class Request internal constructor()
    data class Inventory(val entries: List<ActionPacks.Entry>, val destinations: Map<String, Set<String>>,
        val documents: Map<String, String>)
    data class Result(val actionsChecked: Int, val binding: String)
    private data class Pending(val request: Request, val scope: String, val packHash: String,
        val grants: Set<String>, val inventory: String, val actions: String, val issued: Long)
    private var pending: Pending? = null

    @Synchronized fun invalidate() { pending = null }

    /** Called by explicit review confirmation, with application-held scope and draft handles. */
    @Synchronized fun begin(packText: String, scope: String, inventory: Inventory,
        proposals: List<ActionPacks.Proposal>, selected: Set<String>, grants: Set<String>): Request {
        pending = null
        checkScope(scope)
        val pack = ActionPacks.parse(packText)
        val full = ActionPacks.validatePlan(actions(proposals), pack, inventory.entries, grants, inventory.destinations)
        require(selected.isNotEmpty() && full.map { it.id }.containsAll(selected)) { "Select at least one proposed change." }
        val chosen = full.filter { it.id in selected }
        // Revalidate after deselection: a move cannot retain an unchecked new parent.
        ActionPacks.validatePlan(actions(chosen), pack, inventory.entries, grants, inventory.destinations)
        val byHandle = inventory.entries.associateBy { it.handle }
        require(chosen.mapNotNull { it.source }.all { byHandle.getValue(it).let { entry -> entry.size >= 0 && entry.modified > 0 } }) {
            "File size or modification time is unavailable. This plan cannot be checked."
        }
        val frozen = fingerprint(inventory)
        return Request().also { request ->
            pending = Pending(request, scope, hash(packText), grants.toSet(), frozen, actions(chosen), now())
        }
    }

    /** Consumed once even on failure. The caller must obtain a fresh, authorised provider scan. */
    @Synchronized fun finish(request: Request, packText: String, scope: String,
        current: Inventory, grants: Set<String>): Result {
        val expected = pending
        pending = null
        require(expected != null && expected.request === request) { "This check is no longer active. Check the selected changes again." }
        require(now() - expected.issued in 0..MAX_AGE_MS) { "This check expired. Check the selected changes again." }
        require(expected.scope == scope && expected.packHash == hash(packText) && expected.grants == grants) {
            "Folder access or the plan context changed. Scan the folder again."
        }
        checkScope(scope)
        require(expected.inventory == fingerprint(current)) { "The folder changed since the proposal. Scan it again and review a new plan." }
        val validated = ActionPacks.validatePlan(expected.actions, ActionPacks.parse(packText), current.entries, grants, current.destinations)
        val binding = JSONObject().put("pack_sha256", expected.packHash).put("scope", scope)
            .put("permissions", JSONArray(grants.sorted())).put("inventory_sha256", expected.inventory)
            .put("selected_actions", JSONObject(expected.actions)).toString()
        return Result(validated.size, hash(binding))
    }

    private fun actions(proposals: List<ActionPacks.Proposal>): String = JSONObject().put("actions", JSONArray(proposals.map { p ->
        JSONObject().put("id", p.id).put("tool", p.tool).also { o ->
            p.source?.let { o.put("source", it) }; p.name?.let { o.put("name", it) }; p.parent?.let { o.put("destination_parent", it) }
        }
    })).toString()

    private fun checkScope(scope: String) {
        require(scope.length <= 4096)
        val uri = URI(scope)
        val path = uri.rawPath.orEmpty()
        require(uri.rawQuery == null && uri.rawFragment == null && path.startsWith("/tree/") && '/' !in path.removePrefix("/tree/")) { "Choose the folder again." }
        val tree = URLDecoder.decode(path.removePrefix("/tree/").replace("+", "%2B"), "UTF-8")
        require(ActionPacks.validScope(uri.scheme, uri.rawAuthority, tree)) { "Choose a local device-storage subfolder." }
    }

    private fun fingerprint(inventory: Inventory): String {
        val entries = inventory.entries
        require(entries.size <= 30 && entries.map { it.handle }.distinct().size == entries.size)
        require(inventory.documents.keys == entries.map { it.handle }.toSet() && inventory.documents.values.toSet().size == entries.size &&
            inventory.documents.values.all { it.isNotBlank() && it.length <= 4096 }) { "Incomplete document identity inventory." }
        require(inventory.destinations.keys == entries.filter { it.directory }.map { it.handle }.toSet()) { "Incomplete destination inventory." }
        require(inventory.destinations.values.all { it.size <= 100 } && entries.size + inventory.destinations.values.sumOf { it.size } <= 500)
        val rows = JSONArray(entries.sortedBy { it.handle }.map { e -> JSONObject().put("handle", e.handle).put("name", e.name)
            .put("directory", e.directory).put("size", e.size).put("modified", e.modified).put("mime", e.mimeType)
            .put("document", inventory.documents.getValue(e.handle)) })
        val folders = JSONArray(inventory.destinations.toSortedMap().map { (parent, names) ->
            JSONObject().put("parent", parent).put("names", JSONArray(names.sorted())) })
        return hash(JSONObject().put("entries", rows).put("destinations", folders).toString())
    }
    private fun hash(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 255) }
}
