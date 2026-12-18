package com.dataeater.app.builder

import com.dataeater.app.ai.AnswerMode
import com.dataeater.app.ai.MoeModel
import com.dataeater.app.ai.LocalAiEngine
import kotlinx.coroutines.withTimeout
import java.io.File

/** The model votes for existing lines. Generated text never enters the database. */
internal object LocalIndex {
    data class Result(val titles: Map<Pair<Int, Int>, String>, val attempted: Int, val rejected: Int)
    private data class Candidate(val page: Int, val lines: List<String>) {
        val prompt = "Page $page\n" + lines.mapIndexed { i, line -> "${i+1} | $line" }.joinToString("\n")
    }

    private fun candidates(page: BuilderCore.Page): Candidate? {
        val lines = page.text.lineSequence().map { it.trim() }
            .filter { line -> line.length in 4..100 && line.count(Char::isLetter) >= 3 &&
                line.none(Char::isISOControl) && " > " !in line && !line.endsWith('.') }
            .distinct().take(5).toList()
        return if (lines.isEmpty()) null else Candidate(page.number, lines)
    }

    private fun parse(group: List<Candidate>, raw: String): List<Int>? {
        val rows = raw.trim().lines()
        if (rows.size != group.size) return null
        return rows.mapIndexed { i, line ->
            val cells = line.trim().split(Regex("""\s+"""))
            if (cells.size != 2 || cells[0] != group[i].page.toString()) return null
            cells[1].toIntOrNull()?.takeIf { it in 0..group[i].lines.size } ?: return null
        }
    }

    // LFM2 often drops page IDs. Accept copied titles only when each maps to a
    // unique original candidate on the corresponding page. Cache numeric votes only.
    private fun copiedVotes(group: List<Candidate>, raw: String): List<Int>? {
        val rows = raw.trim().lines()
        if (rows.size != group.size) return null
        return rows.mapIndexed { i, row ->
            val lines = group[i].lines
            val index = lines.indices.singleOrNull { lines[it].equals(row.trim(), ignoreCase = true) }
                ?: return null
            index + 1
        }
    }

    private fun withoutRunningHeader(group: List<Candidate>): List<Candidate> {
        if (group.size < 2 || group.any { it.lines.size < 2 } ||
            group.any { it.lines.first() != group.first().lines.first() } ||
            group.all { it.lines == group.first().lines }) return group
        return group.map { Candidate(it.page, it.lines.drop(1)) }
    }

    suspend fun run(docs: List<BuilderCore.Document>, model: String, cache: File,
                    create: () -> LocalAiEngine, check: () -> Unit, progress: (String) -> Unit): Result {
        val copyTitles = model == MoeModel.LFM2.filename
        val mode = if (copyTitles) AnswerMode.PAGE_TITLE else AnswerMode.PAGE_INDEX
        var active: LocalAiEngine? = null
        val titles = mutableMapOf<Pair<Int, Int>, String>()
        var attempted = 0
        var rejected = 0
        cache.mkdirs()
        try {
            docs.forEachIndexed { index, doc ->
                val queue = doc.pages.mapNotNull(::candidates)
                var start = 0
                while (start < queue.size) {
                    check()
                    var end = start + 1
                    var bytes = queue[start].prompt.toByteArray().size
                    while (end < minOf(start + 6, queue.size)) {
                        bytes += queue[end].prompt.toByteArray().size + 2
                        if (bytes > 2100) break
                        end++
                    }
                    val batch = queue.subList(start, end)
                    val group = if (copyTitles) withoutRunningHeader(batch) else batch
                    val prompt = group.joinToString("\n\n") {
                        if (copyTitles) "Page ${it.page}\n" + it.lines.joinToString("\n") else it.prompt
                    }
                    val key = BuilderCore.sha("$model\n${doc.fingerprint}\n${mode.systemInstruction}\n$prompt".toByteArray())
                    val saved = File(cache, key)
                    progress("Local AI · file ${index+1} of ${docs.size} · pages $end of ${queue.size} candidates")
                    val cached = if (saved.isFile && saved.length() in 1..256) parse(group, saved.readText()) else null
                    val votes = cached ?: run {
                        val engine = active ?: create().also {
                            active = it
                            progress("Loading local model…")
                            it.load()
                        }
                        val reply = StringBuilder()
                        withTimeout(600_000) {
                            engine.generate(prompt, mode) { chunk ->
                                if (reply.length < 1025) reply.append(chunk.take(1025 - reply.length))
                            }
                        }
                        check()
                        val parsed = when {
                            reply.length > (if (copyTitles) 1024 else 512) -> null
                            copyTitles -> copiedVotes(group, reply.toString())
                            else -> parse(group, reply.toString())
                        }
                        parsed?.also { choices ->
                            // Only validated number pairs are cached. An interrupted write is rechecked on retry.
                            val data = choices.mapIndexed { i, vote -> "${group[i].page} $vote" }.joinToString("\n")
                            try { saved.writeText(data) } catch (_: java.io.IOException) { /* caching is optional */ }
                        }
                    }
                    attempted += group.size
                    if (votes == null) rejected += group.size
                    else votes.forEachIndexed { i, choice ->
                        if (choice > 0) titles[index to group[i].page] = group[i].lines[choice-1]
                    }
                    start = end
                }
            }
        } finally { active?.close() }
        return Result(titles, attempted, rejected)
    }
}
