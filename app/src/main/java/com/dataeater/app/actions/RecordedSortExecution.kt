package com.dataeater.app.actions

/** Called only by the one-use native Confirm flow, never by pack/model text or a restored journal. */
internal object RecordedSortExecution {
    fun run(plan: RepeatSortPlanning.Plan, io: LocalSortBackend, journal: SortOperationJournal,
        memory: SorterBatchMemory, cancelled: () -> Unit, progress: (Int,Int) -> Unit): SortedExecution.Result {
        require(io.observer==null)
        if(plan.moves.isEmpty())return SortedExecution.Result(emptyList(),null,false)
        val batch=journal.begin(io,plan.moves)
        io.observer=journal.observer(batch,io,{ step -> memory.recordRecovered(step.source,requireNotNull(step.result),false) },progress,cancelled)
        val result=try {
            if(plan.renameOnly)SortedRenaming.run(plan,io,cancelled) else SortedExecution.run(io.root,plan.moves,io,cancelled)
        } finally { io.observer=null }
        journal.finish(batch.id,result)
        memory.record(plan.moves.filter { it.source.name in result.skipped }.map { it.source },"kept")
        return result
    }
}
