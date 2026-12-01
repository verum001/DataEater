package com.dataeater.app.actions

import java.nio.file.Paths

/** Review names inside an explicitly selected Sorted tree; never create directories or relocate files. */
internal object SortedRenaming {
    const val MAX_DIRECTORIES=256
    const val MAX_DEPTH=16
    fun inventory(io:LocalSortBackend):RepeatSortPlanning.Inventory {
        require(io.renameOnly)
        val nodes=mutableListOf<SortedExecution.Node>();var directories=0
        fun visit(parent:String,depth:Int) {
            require(++directories<=MAX_DIRECTORIES) { "Too many subfolders. Choose a smaller source folder." }
            for(node in io.children(parent).sortedBy { it.id }) {
                require(nodes.size<RepeatSortPlanning.MAX_ITEMS) { "Too many files. Choose a smaller source folder." }
                nodes+=node
                if(node.directory){require(depth<MAX_DEPTH){"Source folder exceeds16subfolder levels. Choose a smaller source folder."};visit(node.id,depth+1)}
            }
        }
        visit(io.root,0)
        return RepeatSortPlanning.Inventory(nodes,null,emptyList(),emptyMap())
    }
    fun describe(inventory:RepeatSortPlanning.Inventory,candidates:Int,renameOnly:Boolean):String {
        val pdfs=inventory.roots.filter{!it.directory && it.name.endsWith(".pdf",true)}
        
        val excluded=pdfs.count{(it.size !in 1..PdfNames.MAX_FILE_BYTES || !ActionPacks.safeName(it.name))}
        return "PDFs found: ${pdfs.size} · outside file limits: $excluded" +
            if(renameOnly) " · PDFs eligible for review: $candidates" else " · files eligible for review: $candidates"
    }
    fun plan(io:LocalSortBackend):RepeatSortPlanning.Plan {
        val inventory=inventory(io)
        val candidates=inventory.roots.filter { !it.directory && it.name.endsWith(".pdf",true) && it.size in 1..PdfNames.MAX_FILE_BYTES && ActionPacks.safeName(it.name) }
        return RepeatSortPlanning.Plan(inventory,candidates.map { source ->
            val parent=Paths.get(source.id).parent
            SortedExecution.Move(source,Paths.get(io.root).relativize(parent).toString().ifEmpty { "." })
        },emptyMap(),0,0,true)
    }
    fun run(plan:RepeatSortPlanning.Plan,io:LocalSortBackend,check:()->Unit={}):SortedExecution.Result {
        require(plan.renameOnly && io.renameOnly && plan.moves.size in 1..RepeatSortPlanning.MAX_ITEMS)
        require(plan.moves.map{it.source.id}.distinct().size==plan.moves.size)
        require(plan.moves.all { it.name!=it.source.name && it.evidenceSha256?.matches(Regex("[a-f0-9]{64}"))==true })
        val moved=mutableListOf<String>();var inFlight=false
        try {
            check();require(inventory(io)==plan.inventory) { "Source folder changed. Review again." }
            plan.moves.forEach { check();require(io.verifyEvidence(it.source,it.evidenceSha256)) }
            for(move in plan.moves) {
                check();io.record("Renaming reviewed PDF in place: ${move.source.name} -> ${move.name}")
                inFlight=true
                val result=io.renameReviewed(move.source,move.name,requireNotNull(move.evidenceSha256))
                require(result.name==move.name && result.size==move.source.size && io.current(result)==result && io.current(move.source)==null)
                moved+=Paths.get(io.root).relativize(Paths.get(result.id)).toString();inFlight=false
            }
            return SortedExecution.Result(moved,null,false)
        } catch(_:Exception) {
            return SortedExecution.Result(moved,"Renaming stopped. Check the source folder before trying again.",inFlight)
        }
    }
}
