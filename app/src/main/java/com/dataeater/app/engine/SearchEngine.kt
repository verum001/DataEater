package com.dataeater.app.engine
import com.dataeater.app.model.Chunk
import kotlin.math.ln

/** Cached lexical index. Rare terms and matching headings outrank common repeated words. */
class SearchEngine(private val chunks: List<Chunk>) {
    val chunkCount: Int get() = chunks.size
    data class SearchResult(val chunk: Chunk, val score: Double, val matchedTerms: List<String>, val schematic: Boolean = false)
    private class MetadataGroup(val terms: Set<String>, val members: MutableList<Int> = mutableListOf())
    private data class Indexed(val chunk: Chunk, val terms: Map<String, Int>, val headings: Set<String>,
                               val metadata: List<MetadataGroup>, val length: Int)
    private val groups = mutableMapOf<Any, MetadataGroup>()
    // Contents pages remain in the pack but do not displace factual passages.
    private val index = chunks.filterNot { CONTENTS_LINE.findAll(it.text).count() >= 2 }.map { chunk ->
        val words = tokenize(chunk.text)
        val metadata = buildList {
            chunk.sourcePage?.let { page -> add(groups.getOrPut(page) {
                MetadataGroup(tokenize(page.sectionPath.joinToString(" ") + " " + page.description).toSet())
            }) }
            chunk.diagrams.forEach { diagram -> add(groups.getOrPut("figure:" + diagram.identity) {
                MetadataGroup(tokenize(diagram.caption + " " + diagram.description).toSet())
            }) }
        }
        Indexed(chunk, words.groupingBy { it }.eachCount(), tokenize(chunk.section + " " + chunk.searchContext).toSet(), metadata, words.size)
    }
    private val schematics by lazy { SchematicIndex(index.map { it.chunk }, ::tokenize) }
    private val illustrations = IllustrationRanking(index.asSequence().map { it.chunk }, ::tokenize)
    private val postings: Map<String, List<Int>> = buildMap {
        val mutable = mutableMapOf<String, MutableList<Int>>()
        index.forEachIndexed { id, row ->
            (row.terms.keys + row.headings).forEach { word -> mutable.getOrPut(word) { mutableListOf() }.add(id) }
            row.metadata.forEach { it.members.add(id) }
        }
        putAll(mutable)
    }
    // Page/figure terms point to shared groups, avoiding a copy of every metadata word per passage.
    private val metadataPostings: Map<String, List<MetadataGroup>> = buildMap {
        val mutable = mutableMapOf<String, MutableList<MetadataGroup>>()
        groups.values.forEach { group -> group.terms.forEach { mutable.getOrPut(it) { mutableListOf() }.add(group) } }
        putAll(mutable)
    }
    private val vocabularyOrder = (postings.keys + metadataPostings.keys).withIndex().associate { it.value to it.index }
    private val vocabulary = vocabularyOrder.keys.sorted()
    private fun prefixWords(term: String): List<String> {
        var low = 0; var high = vocabulary.size
        while (low < high) {
            val mid = (low + high).ushr(1)
            if (vocabulary[mid] < term) low = mid + 1 else high = mid
        }
        val matches = mutableListOf<String>()
        while (low < vocabulary.size && vocabulary[low].startsWith(term)) matches += vocabulary[low++]
        return matches.sortedBy { vocabularyOrder.getValue(it) }
    }
    private val averageLength = index.map { it.length }.average().takeIf { it.isFinite() && it > 0 } ?: 1.0
    fun search(query: String, limit: Int = 10): List<SearchResult> {
        if (limit <= 0) return emptyList()
        illustrations.numbered(query)?.let { ids ->
            return ids.take(limit).map { SearchResult(index[it].chunk, 1.0, listOf(query.trim())) }
        }
        val original = tokenize(query).distinct()
        val requiredCode = ExplicitCodeQuery.pattern(query)
        val electrical = requiredCode == null && SchematicIndex.requested(original)
        if (electrical) {
            val sheets = schematics.find(original)
            if (sheets.isNotEmpty()) return sheets.take(limit).mapIndexed { i, chunk ->
                SearchResult(chunk, (sheets.size - i).toDouble(), original, schematic = true)
            }
        }
        val subject = if (electrical) SchematicIndex.subject(original) else emptyList()
        val focus = if (requiredCode == null) illustrations.focus(original) else null
        val terms = focus?.terms ?: original
        if (terms.isEmpty()) return emptyList()
        val scores = mutableMapOf<Int, Double>()
        val matched = mutableMapOf<Int, MutableList<String>>()
        for (term in terms) {
            val words = if (vocabularyOrder.containsKey(term)) listOf(term) else if (term.length >= 4 && term.all { it.isLetter() }) prefixWords(term) else emptyList()
            val frequencies = linkedMapOf<Int, Int>()
            val headingMatches = mutableSetOf<Int>()
            for (word in words) {
                for (id in postings[word].orEmpty()) {
                    val row = index[id]
                    frequencies[id] = (frequencies[id] ?: 0) + (row.terms[word] ?: 0)
                    if (word in row.headings) headingMatches += id
                }
                for (group in metadataPostings[word].orEmpty()) for (id in group.members) {
                    frequencies.putIfAbsent(id, 0); headingMatches += id
                }
            }
            val candidates = frequencies.keys
            val rarity = ln(1.0 + (index.size - candidates.size + 0.5) / (candidates.size + 0.5))
            for (id in candidates) {
                val row = index[id]
                val frequency = frequencies.getValue(id).toDouble()
                val norm = 1.2 * (0.25 + 0.75 * row.length / averageLength)
                val body = if (frequency > 0) frequency * 2.2 / (frequency + norm) else 0.0
                val heading = if (id in headingMatches) 0.65 else 0.0
                scores[id] = (scores[id] ?: 0.0) + rarity * (body + heading)
                matched.getOrPut(id) { mutableListOf() }.add(term)
            }
        }
        data class Ranked(val id: Int, val score: Double, val order: Int)
        val bestFirst = compareByDescending<Ranked> { it.score }.thenBy { it.order }
        // Bound result selection to K instead of sorting every matching passage.
        val best = java.util.PriorityQueue(bestFirst.reversed())
        scores.entries.forEachIndexed { order, (id, score) ->
            // A nearby topic or descriptive page metadata cannot establish a requested code.
            // Filter before top-K so an exact passage is not displaced by generic matches.
            val chunk = index[id].chunk
            if (requiredCode != null && !requiredCode.containsMatchIn(chunk.text) && !requiredCode.containsMatchIn(chunk.section)) return@forEachIndexed
            if (subject.isNotEmpty() && !matched.getValue(id).containsAll(subject)) return@forEachIndexed
            val coverage = matched.getValue(id).size.toDouble() / terms.size
            val phrase = if (terms.size > 1 && index[id].chunk.text.lowercase().contains(query.trim().lowercase())) 1.25 else 1.0
            // Only a complete visual topic match can lift a caption over a textual reference.
            val visual = if (focus != null && id in focus.ids) 3.0 else 1.0
            val item = Ranked(id, score * (0.5 + coverage) * phrase * visual, order)
            if (best.size < limit) best.add(item)
            else if (bestFirst.compare(item, best.peek()) < 0) { best.poll(); best.add(item) }
        }
        return best.sortedWith(bestFirst).map { SearchResult(index[it.id].chunk, it.score, matched.getValue(it.id)) }
    }
    internal fun symptomDrawing(question: String, key: Chunk): Chunk? {
        if (!FAILURE.containsMatchIn(question) || key.diagrams.isEmpty()) return null
        return schematics.drawingFor(key, tokenize(FAILURE.replace(question, " ")))
    }

    internal fun matchesComponent(question: String, names: String, evidence: String): Boolean {
        val terms = tokenize(question).toSet()
        val source = tokenize(evidence).toSet()
        return names.split(" · ").any { name ->
            val words = tokenize(name).filter { it.length > 2 }.toSet()
            val hits = words.count { it in terms && it in source }
            words.isNotEmpty() && hits >= minOf(2, words.size)
        }
    }

    private fun tokenize(text: String): List<String> = text.lowercase().split(WORD_SEPARATOR)
        .filter { it.length >= 2 && it !in STOP_WORDS }
        .map { if (it.length >= 5 && it.endsWith("s") && !it.endsWith("ss") && !it.endsWith("us") && !it.endsWith("is") && it.all { c -> c in 'a'..'z' }) it.dropLast(1) else it }
    private companion object {
        val FAILURE = Regex("""(?i)\b(?:not working|doesn’t work|doesn't work|не работает)\b""")
        val WORD_SEPARATOR = Regex("[^\\p{L}\\p{N}]+")
        val CONTENTS_LINE = Regex("[.·…]{3,}\\s*\\d+(?:-\\d+)?\\s*(?:\\n|$)")
        val STOP_WORDS = setOf(
            // Russian question fillers. Keep negation, units and procedure conditions searchable.
            "что", "кто", "где", "когда", "как", "почему", "зачем", "сколько",
            "какой", "какая", "какое", "какие", "какого", "какую", "каком", "каким", "каких",
            "каков", "какова", "каково", "каковы", "чего", "чему", "чем", "кого", "кому", "кем",
            // articles, pronouns and the verb "to be"
            "the", "a", "an", "it", "its", "they", "them", "their", "we", "us",
            "you", "your", "i", "he", "she", "his", "her",
            "is", "are", "was", "were", "be", "been", "being", "am",
            // prepositions and conjunctions
            "of", "to", "in", "on", "at", "by", "for", "with", "from", "as",
            "and", "or", "but", "if", "so", "than", "then", "that", "this",
            "these", "those", "there", "here", "into", "about", "after",
            "before", "over", "under", "up", "down", "out", "off",
            // question words - very common in our search box
            "what", "which", "when", "where", "how", "why", "who", "whose",
            "does", "do", "did", "can", "will", "would", "should", "could",
            // very common verbs and filler words
            "have", "has", "had", "not", "no", "yes", "get", "got", "make",
            "use", "using", "used", "one", "two", "may", "must", "shall",
            "all", "any", "some", "more", "most", "such", "also", "just",
            "very", "more", "most", "many", "much", "such",
        )
    }
}
