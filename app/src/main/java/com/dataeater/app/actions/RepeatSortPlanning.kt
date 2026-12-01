package com.dataeater.app.actions

/** Bounded batches share one review/approval. Existing Sorted contents are never model inputs. */
object RepeatSortPlanning {
    const val MAX_ITEMS = 2000
    const val BATCH_SIZE = ActionCandidates.MAX_SELECTED
    val categories = setOf("Documents", "Manuals", "Finance", "Study", "Work", "Photos", "Audio", "Videos", "Archives")
    data class Inventory(val roots: List<SortedExecution.Node>, val sorted: SortedExecution.Node?,
        val sortedChildren: List<SortedExecution.Node>, val contents: Map<String, List<SortedExecution.Node>>)
    data class Plan(val inventory: Inventory, val moves: List<SortedExecution.Move>, val kept: Map<String, String>, val modelCalls: Int, val batches: Int, val renameOnly: Boolean = false)

    fun inventory(root: String, io: SortedExecution.Backend): Inventory {
        val roots = io.children(root).sortedBy { it.id }
        require(roots.size <= MAX_ITEMS) { "This folder exceeds the 2,000-item limit." }
        val matching = roots.filter { ActionPacks.folded(it.name) == "sorted" }
        require(matching.size <= 1) { "More than one Sorted destination matches." }
        val sorted = matching.singleOrNull()
        require(sorted == null || sorted.directory) { "A file named Sorted blocks the destination. Rename that file and try again." }
        val children = sorted?.let { io.children(it.id).sortedBy { n -> n.id } }.orEmpty()
        val contents = children.filter { it.directory && categories.any { c -> ActionPacks.folded(c) == ActionPacks.folded(it.name) } }
            .associate { it.id to io.children(it.id).sortedBy { n -> n.id } }
        return Inventory(roots, sorted, children, contents)
    }
    /** Root sources must still match. Destination additions are checked/skipped per file. */
    fun validateCurrent(original: Inventory, current: Inventory) {
        fun rootIdentity(nodes: List<SortedExecution.Node>) = nodes.map {
            if (it.directory && ActionPacks.folded(it.name) == "sorted") it.copy(size = 0, modified = 0) else it
        }
        require(rootIdentity(original.roots) == rootIdentity(current.roots)) { "The working folder changed. Press Start for a new suggestion." }
        require(original.sorted?.id == current.sorted?.id) { "The Sorted destination changed." }
        original.sortedChildren.filter { it.directory }.forEach { previous ->
            require(current.sortedChildren.any { it.id == previous.id && it.name == previous.name && it.directory }) { "A destination folder changed." }
        }
    }
    suspend fun generate(pack: ActionPacks.Pack, inventory: Inventory, grants: Set<String>,
        progress: (Int, Int) -> Unit = { _, _ -> },
        useTypeModel: Boolean = true,
        infer: suspend (String, (String) -> Unit) -> Unit): Plan {
        require(inventory.roots.size <= MAX_ITEMS && inventory.roots.map { it.id }.distinct().size == inventory.roots.size)
        val capabilities = ActionPacks.capabilities(pack, grants)
        require("files.read_metadata" in capabilities && "files.move" in capabilities && "files.create_directory" in capabilities) { "Folder metadata and organisation permissions are required." }
        val kept = linkedMapOf<String, String>()
        val eligible = inventory.roots.filter { !it.directory }.filter { source ->
            val category = ActionCandidates.category(source.name)
            val destination = inventory.sortedChildren.singleOrNull { ActionPacks.folded(it.name) == ActionPacks.folded(category.orEmpty()) }
            val reason = when {
                !ActionPacks.safeName(source.name) -> "Name needs manual review"
                category == null -> "Unrecognised file type"
                destination != null && !destination.directory -> "Category name is occupied by a file"
                destination != null && inventory.contents[destination.id].orEmpty().any { ActionPacks.folded(it.name) == ActionPacks.folded(source.name) } -> "Filename already exists in Sorted"
                else -> null
            }
            if (reason != null) kept[source.name] = reason
            reason == null
        }
        if (!useTypeModel) return Plan(inventory, eligible.map { SortedExecution.Move(it, requireNotNull(ActionCandidates.category(it.name))) }, kept, 0, 0)
        val batches = eligible.chunked(BATCH_SIZE)
        val moves = mutableListOf<SortedExecution.Move>(); var calls = 0
        batches.forEachIndexed { index, files ->
            progress(index + 1, batches.size)
            val entries = files.mapIndexed { i, file -> ActionPacks.Entry("entry_${i + 1}", file.name, false, file.size, file.modified) }
            val result = ActionPlanning.generate(pack, entries, emptyMap(), grants, infer = { prompt, emit -> calls++; infer(prompt, emit) })
            val selected = if (result.proposals.isEmpty()) emptyList() else SortedExecution.moves(result.proposals, entries,
                entries.mapIndexed { i, e -> e.handle to files[i].id }.toMap())
            moves += selected
            val chosen = selected.map { it.source.id }.toSet()
            files.filter { it.id !in chosen }.forEach { kept[it.name] = "No move suggested" }
        }
        require(moves.size <= MAX_ITEMS && moves.map { it.source.id }.distinct().size == moves.size)
        return Plan(inventory, moves.toList(), kept.toMap(), calls, batches.size)
    }
}
