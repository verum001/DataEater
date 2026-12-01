package com.dataeater.app.actions

import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/** A bounded local proposal/correction loop. It never grants approval or executes tools. */
object ActionPlanning {
    data class Result(val proposals: List<ActionPacks.Proposal>, val attempts: Int, val elapsedMs: Long, val availableChoices: Int)

    suspend fun generate(
        pack: ActionPacks.Pack,
        entries: List<ActionPacks.Entry>,
        destinations: Map<String, Set<String>>,
        grants: Set<String>,
        onAttempt: (Int) -> Unit = {},
        infer: suspend (String, (String) -> Unit) -> Unit,
    ): Result {
        val start = System.nanoTime()
        val board = ActionCandidates.prepare(pack, entries, destinations, grants)
        fun result(proposals: List<ActionPacks.Proposal>, attempts: Int) =
            Result(proposals, attempts, (System.nanoTime() - start) / 1_000_000, board.choices.size)
        if (board.choices.isEmpty()) return result(emptyList(), 0)
        val prompt = ActionCandidates.prompt(pack, board)
        var rejection: String? = null
        repeat(2) { index ->
            onAttempt(index + 1)
            val request = prompt + (rejection?.let {
                "\nThe previous selection was rejected. Reason (quoted data): ${JSONObject.quote(it)}. Return only {\"choices\":[...]} using the same listed choice IDs. An empty choices array is valid."
            } ?: "")
            require(request.length <= 12000) { "Metadata is too large for this prototype. Choose a smaller folder." }
            val output = StringBuilder()
            var bytes = 0
            var overflow = false
            // Generation failures/cancellation are not validation failures and must not retry.
            infer(request) { chunk ->
                synchronized(output) {
                    if (!overflow) {
                        val size = if (chunk.length > ActionPacks.MAX_BYTES) ActionPacks.MAX_BYTES + 1 else chunk.toByteArray(Charsets.UTF_8).size
                        if (size > ActionPacks.MAX_BYTES - bytes) overflow = true
                        else { output.append(chunk); bytes += size }
                    }
                }
            }
            val raw = synchronized(output) {
                require(!overflow) { "The model response was too large. Nothing was changed." }
                output.toString()
            }
            try {
                return result(ActionCandidates.resolve(raw, board, pack, entries, destinations, grants), index + 1)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (invalid: Exception) {
                if (index == 1) throw invalid
                // Never echo the model's untrusted response or arbitrary exception text.
                rejection = "Select only listed choice IDs, no duplicates, at most one per file. Return the single choices field; do not return actions, tools, names or paths."
            }
        }
        error("No valid plan.")
    }
}
