package com.dataeater.app.actions

/** Compiled, bounded executor. AI selects a validated plan; only Confirm invokes this class. */
object SortedExecution {
    data class Node(val id: String, val name: String, val directory: Boolean, val size: Long, val modified: Long)
    interface Backend {
        fun children(parent: String): List<Node>
        fun create(parent: String, name: String): Node
        fun move(source: Node, from: String, to: String): Node
        fun moveNamed(source: Node, from: String, to: String, name: String): Node {
            require(name == source.name) { "Renaming is unavailable for this backend." }; return move(source, from, to)
        }
        fun verifyEvidence(source: Node, sha256: String?): Boolean = sha256 == null
        fun child(parent: String, id: String): Node? = children(parent).singleOrNull { it.id == id }
        fun named(parent: String, name: String): Node? = children(parent).filter { ActionPacks.folded(it.name) == ActionPacks.folded(name) }.also { require(it.size <= 1) }.singleOrNull()
        fun record(event: String)
    }
    data class Move(val source: Node, val folder: String, val name: String = source.name, val evidenceSha256: String? = null)
    data class Result(val moved: List<String>, val problem: String?, val uncertain: Boolean, val skipped: Map<String, String> = emptyMap(), val uncertainFile: String? = null)
    fun unfinished(moves: List<Move>, result: Result): Map<String, String> {
        if (result.problem == null) return emptyMap()
        val completed=result.moved.map(ActionPacks::folded).toSet()
        return moves.filter { ActionPacks.folded("Sorted/${it.folder}/${it.name}") !in completed && it.source.name !in result.skipped }.associate {
            it.source.name to if(it.source.name==result.uncertainFile) "Location not verified; check the original folder and Sorted" else "Not moved; sorting stopped"
        }
    }
    fun moves(plan: List<ActionPacks.Proposal>, entries: List<ActionPacks.Entry>, identities: Map<String, String>): List<Move> {
        require(plan.size <= 20)
        val folders = plan.filter { it.tool == "files.create_directory" }.associate { it.id to requireNotNull(it.name) }
        require(folders.values.all(ActionPacks::safeName))
        val byId = entries.associateBy { it.handle }
        require(plan.all { it.tool in setOf("files.create_directory", "files.move") })
        return plan.filter { it.tool == "files.move" }.map { p ->
            val e = requireNotNull(byId[p.source]); require(!e.directory && ActionPacks.safeName(e.name))
            Move(Node(requireNotNull(identities[e.handle]), e.name, false, e.size, e.modified), requireNotNull(folders[p.parent]))
        }.also { require(it.size in 1..ActionCandidates.MAX_SELECTED && it.map { m -> m.source.id }.distinct().size == it.size) }
    }
    /** Known collisions are skipped. Other discrepancies stop with an accurate partial result. */
    fun run(root: String, moves: List<Move>, io: Backend, cancelled: () -> Unit = {}): Result {
        require(moves.size in 1..RepeatSortPlanning.MAX_ITEMS)
        require(moves.all { it.folder in RepeatSortPlanning.categories && ActionPacks.safeName(it.source.name) && ActionPacks.safeName(it.name) && !it.source.directory &&
            (it.name == it.source.name || (it.source.name.endsWith(".pdf",true) && it.name.endsWith(".pdf",true) && it.evidenceSha256 != null)) &&
            (it.evidenceSha256 == null || Regex("[a-f0-9]{64}").matches(it.evidenceSha256)) })
        require(moves.map { it.source.id }.distinct().size == moves.size)
        val moved = mutableListOf<String>(); val skipped = linkedMapOf<String, String>(); var inFlight = false; var activeFile: String? = null
        fun directory(parent: String, name: String): Node? {
            cancelled()
            io.named(parent, name)?.let { return it.takeIf { node -> node.directory } }
            io.record("Creating folder: $name")
            val node = io.create(parent, name)
            require(node.directory && node.name == name && io.child(parent, node.id) == node) { "Folder creation could not be verified." }
            require(io.children(node.id).isEmpty()) { "The new folder is not empty." }
            return node
        }
        try {
            cancelled()
            moves.filter { it.evidenceSha256 != null }.forEach { cancelled();require(io.verifyEvidence(it.source,it.evidenceSha256)) { "PDF contents changed after review." } }
            val sorted = requireNotNull(directory(root, "Sorted")) { "Sorted is occupied by a file." }
            val folders = linkedMapOf<String, Node?>()
            for (move in moves) {
                cancelled()
                val destination = if (folders.containsKey(move.folder)) folders[move.folder] else directory(sorted.id, move.folder).also { folders[move.folder] = it }
                if (destination == null) {
                    skipped[move.source.name] = "Category name is occupied by a file"; io.record("Kept: ${move.source.name}; category blocked"); continue
                }
                require(io.child(root, move.source.id) == move.source && io.verifyEvidence(move.source, move.evidenceSha256)) { "A source file changed. Sorting stopped." }
                require(io.child(root, sorted.id)?.let { it.name == sorted.name && it.directory } == true) { "The destination changed." }
                require(io.child(sorted.id, destination.id)?.let { it.name == destination.name && it.directory } == true) { "The destination changed." }
                if (io.named(destination.id, move.name) != null) {
                    skipped[move.source.name] = "Filename already exists in Sorted"; io.record("Kept: ${move.source.name}; filename conflict"); continue
                }
                io.record("Moving: ${move.source.name} -> ${sorted.name}/${destination.name}/${move.name}")
                activeFile = move.source.name; inFlight = true
                val result = io.moveNamed(move.source, root, destination.id, move.name)
                require(result.name == move.name && !result.directory && result.size == move.source.size &&
                    io.child(destination.id, result.id) == result && io.child(root, move.source.id) == null) { "The move result could not be verified." }
                moved += "${sorted.name}/${destination.name}/${result.name}"
                inFlight = false
                io.record("Moved: ${moved.last()}")
            }
            io.record("Completed: ${moved.size} files; ${skipped.size} kept")
            return Result(moved.toList(), null, false, skipped.toMap())
        } catch (_: Exception) {
            val message = if (inFlight) "A move could not be verified. Check the original folder and Sorted before trying again." else "Sorting stopped because folder access or its contents changed."
            runCatching { io.record("Stopped: ${moved.size} verified moves; uncertain=$inFlight") }
            return Result(moved.toList(), message, inFlight, skipped.toMap(), if (inFlight) activeFile else null)
        }
    }
}
