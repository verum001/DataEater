package com.dataeater.app.builder

import com.dataeater.app.ai.LocalAiEngine
import org.json.JSONArray
import org.json.JSONObject

/** Reuse the model, never the conversation. Only identifiers and flags leave this loop. */
internal object PageBatch {
    enum class Status { QUIET, FLAGGED, UNREADABLE, EMPTY, TOO_LONG }

    suspend fun run(
        rows: List<PageSummary.Row>,
        extract: (Int, Set<Int>) -> BuilderCore.Document,
        create: () -> LocalAiEngine,
        checkpoint: () -> Unit,
        progress: (String) -> Unit,
        record: (PageSummary.Row, Status, String, JSONObject) -> Unit
    ) {
        var engine: LocalAiEngine? = null
        var done = 0
        try {
            for ((source, group) in rows.groupBy { it.source }) {
                checkpoint()
                progress("Reading file ${source + 1} · $done of ${rows.size} pages done")
                val doc = extract(source, group.map { it.page }.toSet())
                require(group.all { it.fingerprint == doc.fingerprint }) {
                    "File ${source + 1} changed. Build the pack again before checking it."
                }
                val pages = doc.pages.associateBy { it.number }
                for (row in group) {
                    checkpoint()
                    val label = "Page ${done + 1} of ${rows.size} · file ${source + 1}, page ${row.page}"
                    progress(label)
                    val page = pages[row.page]
                    val data = JSONObject().put("source_sha256", doc.fingerprint)
                        .put("file", source + 1).put("page", row.page)
                    fun finish(status: Status, message: String) {
                        checkpoint()
                        record(row, status, message, data.put("status", status.name))
                        done++
                    }
                    if (page == null || page.text.isBlank()) {
                        finish(Status.EMPTY, "No readable text. Try scanning the page with OCR.")
                        continue
                    }
                    data.put("extracted_sha256", BuilderCore.sha(page.text.toByteArray()))
                    val sections = try { LocalPageCheck.sections(page) } catch (_: IllegalArgumentException) {
                        finish(Status.TOO_LONG, "Too much text. Check the original page.")
                        continue
                    }
                    val hints = LocalPageCheck.patternFlags(sections)
                    data.put("pattern_flags", JSONArray(hints.map {
                        JSONObject().put("line", it.line).put("code", it.reason.name)
                    }))
                    val active = engine ?: create().also {
                        engine = it
                        progress("Loading the model on this phone…")
                        it.load()
                    }
                    val readings = sections.mapIndexed { i, section ->
                        checkpoint()
                        progress("$label · part ${i + 1} of ${sections.size}")
                        LocalPageCheck.read(active, section)
                    }
                    data.put("sections", JSONArray(readings.map { it.metadata() }))
                    val flags = readings.flatMap { it.flags.orEmpty() }
                    val status = when {
                        readings.any { it.flags == null } -> Status.UNREADABLE
                        hints.isNotEmpty() || flags.isNotEmpty() -> Status.FLAGGED
                        else -> Status.QUIET
                    }
                    val message = buildList {
                        if (status == Status.UNREADABLE) add("AI reply unclear. Check manually.")
                        if (status == Status.QUIET) add("No issue suggested.")
                        for (flag in flags.take(4)) add("AI · line ${flag.line} · ${flag.reason.hint}")
                        if (flags.size > 4) add("More suggestions in the report.")
                        if (hints.isNotEmpty()) add("Pattern checks · lines " + hints.map { it.line }.distinct().take(6).joinToString())
                    }.joinToString("\n")
                    finish(status, message)
                }
            }
        } finally {
            engine?.close()
        }
    }
}
