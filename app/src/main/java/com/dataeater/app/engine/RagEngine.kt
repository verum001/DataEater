package com.dataeater.app.engine

import com.dataeater.app.model.Chunk
import com.dataeater.app.model.SourceInfo

/**
 * Joins the database to the AI: finds the relevant text, then builds a prompt
 * that tells the model to answer only from that text.
 *
 * This is the "RAG" step - Retrieval Augmented Generation.
 *
 * Why this is the most important class in the app:
 *
 * A language model on its own will happily invent a plausible number. For a
 * diagnostic tool that is dangerous - a wrong pressure or a wrong torque
 * value destroys hardware. So we never let the model answer from memory.
 * We look up the text first, and we tell the model to use nothing else.
 *
 * This file is deliberately free of Android code, so it can be tested on the
 * computer without a phone. That is where its behaviour is proven.
 */
class RagEngine(
    chunks: List<Chunk>,
    private val sources: List<SourceInfo>,
) {

    private val searchEngine = SearchEngine(chunks)
    private val hierarchy by lazy { HierarchyNavigation(sources, chunks) }
    private val titlesById = sources.associate { it.id to it.title }

    /**
     * How many pieces of text this database holds.
     *
     * Needed when a question matches nothing: the honest answer is "nothing
     * here matches", but the useful answer also says what *was* searched, or
     * the user cannot tell a missing answer from the wrong database.
     */
    val chunkCount: Int get() = searchEngine.chunkCount

    /** How many documents the text came from. */
    val documentCount: Int get() = sources.size

    /** One chunk that was found in the database, with its citation ready. */
    data class RetrievedChunk(
        val chunk: Chunk,
        val sourceTitle: String,
        val score: Double,
        val requiredContext: List<RetrievedChunk> = emptyList(),
        val primary: Boolean = true,
        val requiredFor: List<String> = emptyList(),
    ) {
        /** For example: "HF-4500 Service Manual - 3.1 Fuel Pressure Testing - page 11" */
        val citation: String
            get() = "$sourceTitle — ${chunk.section} — page ${chunk.page}"
    }

    /**
     * Finds the passages in the database that best answer [question].
     * An empty result means the database has nothing about this question.
     */
    fun retrieve(question: String, limit: Int = DEFAULT_CHUNK_COUNT): List<RetrievedChunk> {
        val primary = searchEngine.search(question, limit = if (limit == DEFAULT_CHUNK_COUNT && Regex("(?i)\\b(strokes|stages|steps|components|types)\\b").containsMatchIn(question)) 6 else limit)
        val identities = primary.map { it.chunk.id }.toSet()
        fun item(c: Chunk, score: Double, primary: Boolean) = RetrievedChunk(c, titlesById[c.sourceId] ?: c.sourceId, score, primary = primary)
        return hierarchy.expand(primary, question).map { match ->
            item(match.chunk, match.score, match.chunk.id in identities).copy(
                requiredContext = hierarchy.required(match.chunk).map { item(it, match.score, false) })
        }
    }

    /** Fit complete source units. A fact is never retained without its required originals. */
    fun fitContext(retrieved: List<RetrievedChunk>, budget: Int, textCost: (String) -> Int = { it.length }): List<RetrievedChunk> {
        fun cost(row: RetrievedChunk) = textCost(row.chunk.text) + textCost(row.sourceTitle) + textCost(row.chunk.section) + 60 +
            if (row.requiredFor.isEmpty()) 0 else textCost("Required source context for " + row.requiredFor.joinToString(", ") { "[000000]" })
        val groups = mutableListOf<RetrievedChunk>()
        fun entries(heads: List<RetrievedChunk>): List<RetrievedChunk> {
            val rows = (heads + heads.flatMap { it.requiredContext }).distinctBy { it.chunk.id }
            return rows.map { row -> row.copy(requiredFor = heads.filter { h -> h.requiredContext.any { it.chunk.id == row.chunk.id } }.map { it.chunk.id }) }
        }
        for (head in retrieved.distinctBy { it.chunk.id }) {
            if (!head.primary && entries(groups).any { it.chunk.id == head.chunk.id }) continue
            val candidate = entries(groups + head)
            if (candidate.sumOf(::cost) <= budget) groups += head
            else if (groups.isEmpty()) return emptyList()
        }
        return entries(groups)
    }

    /** Main image follows the highest-ranked retained primary match; support pages are folded. */
    fun diagrams(retrieved: List<RetrievedChunk>): List<com.dataeater.app.model.SourceDiagram> {
        val main = retrieved.firstOrNull { it.primary && it.chunk.diagrams.isNotEmpty() }?.chunk?.diagrams.orEmpty().map { it.identity }.toSet()
        return retrieved.flatMap { it.chunk.diagrams }.distinctBy { it.identity }
            .map { it.copy(role = if (it.identity in main) "primary" else "support") }
            .sortedBy { it.role != "primary" }.take(com.dataeater.app.data.SourceDiagramCodec.MAX_PER_MESSAGE)
    }

    /** Reference passages precede the question; grounding instructions use the native system role. */
    fun buildPrompt(question: String, retrieved: List<RetrievedChunk>, previousQuestion: String? = null): String =
        buildString {
            appendLine("REFERENCE TEXT:")
            retrieved.forEachIndexed { index, item ->
                appendLine()
                appendLine("[${index + 1}] ${item.sourceTitle}")
                appendLine("    Section ${item.chunk.section}, page ${item.chunk.page}")
                if (item.requiredFor.isNotEmpty()) appendLine("    Required source context for " + item.requiredFor.mapNotNull { id -> retrieved.indexOfFirst { it.chunk.id == id }.takeIf { it >= 0 }?.let { "[${it + 1}]" } }.joinToString(", "))
                appendLine("    ${item.chunk.text}")
            }
            appendLine()
            if (previousQuestion != null) appendLine("Previous user question (subject only): $previousQuestion")
            appendLine("QUESTION: $question")

        }

    private companion object {
        /**
         * Three passages, not five. A small model gets confused by extra
         * text that does not help, so we give it only what is most useful.
         */
        const val DEFAULT_CHUNK_COUNT = 3

    }
}
