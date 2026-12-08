package com.dataeater.app.engine.experimental

import com.dataeater.app.engine.SearchEngine
import com.dataeater.app.model.Chunk
import java.io.File
import java.security.MessageDigest
import kotlin.math.sqrt

/** Experimental candidate retrieval only. Not connected to chat or its evidence decisions. */
class HybridSearchEngine(
    private val chunks: List<Chunk>,
    private val embedder: LocalEmbedder,
    private val cacheDirectory: File? = null,
    private val allowDiskCache: Boolean = false,
    private val maxVectorBytes: Long = 8L * 1024 * 1024,
    private val maxChunks: Int = 4096,
    private val cancelled: () -> Boolean = { Thread.currentThread().isInterrupted },
) {
    interface LocalEmbedder {
        /** SHA-256 of model, tokenizer, pooling, windowing and numerical representation. */
        val identity: String
        val dimensions: Int
        fun embed(text: String): FloatArray
    }
    data class Hit(val chunk: Chunk, val score: Double, val lexicalRank: Int?, val semanticRank: Int?)
    data class Statistics(val state: String, val buildNanos: Long, val vectorBytes: Long)
    private val lexical by lazy { SearchEngine(chunks) }
    private var vectors: List<FloatArray>? = null
    var statistics = Statistics("not-built", 0, 0); private set
    private val corpusKey by lazy { fingerprint(chunks, embedder.identity) }

    init {
        require(embedder.identity.matches(Regex("[0-9a-f]{64}")))
        require(embedder.dimensions in 1..1024 && maxVectorBytes in 1..(64L * 1024 * 1024))
        require(maxChunks in 1..100_000)
        require(chunks.map { it.sourceId to it.id }.toSet().size == chunks.size)
    }

    /** A similarity/rank is not evidence that the question is answerable. */
    @Synchronized fun search(query: String, limit: Int = 10): List<Hit> {
        if (limit <= 0 || query.isBlank()) return emptyList()
        require(query.length <= 16_000)
        if (cancelled()) throw InterruptedException("Retrieval cancelled")
        val pool = maxOf(limit.coerceAtMost(100), 30)
        val sparse = lexical.search(query, pool)
        val dense = try {
            val rows = index() ?: return sparse.take(limit).mapIndexed { rank, row -> Hit(row.chunk, row.score, rank + 1, null) }
            val q = normalized(embedder.embed(query), embedder.dimensions)
            // Bounded heap; no N-sized list of scored objects.
            val best = java.util.PriorityQueue<Pair<Int, Double>>(compareBy<Pair<Int, Double>> { it.second }.thenByDescending { it.first })
            rows.forEachIndexed { id, row ->
                if (cancelled()) throw InterruptedException("Retrieval cancelled")
                var score = 0.0
                for (j in row.indices) score += row[j].toDouble() * q[j]
                val item = id to score
                if (best.size < pool) best.add(item)
                else if (score > best.element().second) { best.poll(); best.add(item) }
            }
            best.sortedWith(compareByDescending<Pair<Int, Double>> { it.second }.thenBy { it.first }).map { chunks[it.first] }
        } catch (stop: InterruptedException) { throw stop }
        catch (_: Exception) {
            statistics = statistics.copy(state = "unavailable")
            return sparse.take(limit).mapIndexed { rank, row -> Hit(row.chunk, row.score, rank + 1, null) }
        }
        val ranks = linkedMapOf<Pair<String, String>, Triple<Chunk, Int?, Int?>>()
        sparse.forEachIndexed { i, row -> ranks[row.chunk.sourceId to row.chunk.id] = Triple(row.chunk, i + 1, null) }
        dense.forEachIndexed { i, chunk ->
            val key = chunk.sourceId to chunk.id
            ranks[key] = Triple(chunk, ranks[key]?.second, i + 1)
        }
        return ranks.values.map { (chunk, l, d) ->
            Hit(chunk, (l?.let { 1.0 / (60 + it) } ?: 0.0) + (d?.let { 1.0 / (60 + it) } ?: 0.0), l, d)
        }.sortedWith(compareByDescending<Hit> { it.score }.thenBy { it.chunk.sourceId }.thenBy { it.chunk.id }).take(limit.coerceAtMost(100))
    }

    private fun index(): List<FloatArray>? {
        vectors?.let { return it }
        if (statistics.state == "unavailable" || statistics.state == "over-budget") return null
        val size = chunks.size.toLong() * embedder.dimensions * 4
        if (chunks.size > maxChunks || size > maxVectorBytes || chunks.any { it.text.length > 16_000 }) {
            statistics = Statistics("over-budget", 0, 0); return null
        }
        val start = System.nanoTime()
        val cache = if (allowDiskCache && cacheDirectory != null) VectorCache(cacheDirectory, maxVectorBytes) else null
        cache?.read(corpusKey, chunks.size, embedder.dimensions)?.let {
            vectors = it; statistics = Statistics("cache", System.nanoTime() - start, size); return it
        }
        val rows = chunks.map {
            if (cancelled()) throw InterruptedException("Indexing cancelled")
            // Navigation metadata is deliberately excluded: it is not answer evidence.
            normalized(embedder.embed(it.text), embedder.dimensions)
        }
        if (cancelled()) throw InterruptedException("Indexing cancelled")
        cache?.write(corpusKey, rows, embedder.dimensions)
        vectors = rows
        statistics = Statistics("built", System.nanoTime() - start, size)
        return rows
    }

    companion object {
        internal fun normalized(vector: FloatArray, dimensions: Int): FloatArray {
            require(vector.size == dimensions && vector.all { it.isFinite() })
            val norm = sqrt(vector.sumOf { it.toDouble() * it })
            require(norm.isFinite() && norm > 1e-12)
            return FloatArray(dimensions) { (vector[it] / norm).toFloat() }
        }
        internal fun fingerprint(chunks: List<Chunk>, model: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
            fun add(text: String) {
                val bytes = text.toByteArray(Charsets.UTF_8)
                digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array()); digest.update(bytes)
            }
            add("dataeater-semantic-v1"); add(model)
            chunks.forEach { add(it.sourceId); add(it.id); add(it.page.toString()); add(it.section); add(it.text); add(it.searchContext) }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
