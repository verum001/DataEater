package com.dataeater.app.builder

import android.content.Context
import com.dataeater.app.ai.*
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject

/** A read-only second opinion. Only the original extraction supplies display text. */
internal object LocalPageCheck {
    enum class Model(val label: String, val filename: String) {
        GEMMA("Gemma 4 E2B", "gemma-4-E2B-it-gpu.litertlm"),
        SMALL("Qwen 2.5 1.5B", ModelCatalog.entries.first { it.id == "qwen15" }.fileName),
        MEDIUM("Qwen 3 1.7B", ModelCatalog.entries.first { it.id == "qwen17" }.fileName),
        LARGE("Qwen 3 4B", ModelCatalog.entries.first { it.id == "qwen4" }.fileName),
        LFM("LFM2 8B · MoE (experimental)", MoeModel.LFM2.filename),
        QWEN("Qwen4 35B · MoE", StreamedMoeAiEngine.FILE_NAME)
    }

    enum class Reason(val hint: String) {
        REVIEW("Check this line"),
        OCR("Check characters and digits"),
        GAP("Check for a missing step above"),
        MIX("Check column order"),
        CONFLICT("Compare values and conditions")
    }
    data class Flag(val line: Int, val reason: Reason)
    data class Section(val lines: Map<Int, String>) {
        fun prompt() = lines.entries.joinToString("\n") { (number, text) -> "$number | $text" }

        fun parse(answer: String): List<Flag>? {
            if (answer.length > 1024) return null
            if (answer.trim() == "NONE") return emptyList()
            val flags = answer.trim().lines().map { row ->
                val match = response.matchEntire(row.trim()) ?: return null
                val number = match.groupValues[1].toInt()
                if (lines[number].isNullOrBlank()) return null
                Flag(number, Reason.valueOf(match.groupValues[2].ifBlank { "REVIEW" }))
            }
            return flags.distinct().sortedBy { it.line }
        }
    }
    private val response = Regex("""([1-9][0-9]{0,4})(?:\s+(OCR|GAP|MIX|CONFLICT))?""")

    fun sections(page: BuilderCore.Page): List<Section> {
        val result = mutableListOf<Section>()
        var lines = linkedMapOf<Int, String>()
        var bytes = 0
        fun flush() {
            if (lines.isEmpty()) return
            require(result.size < 6) { "This page needs more than six checks. Split the source into smaller pages." }
            result += Section(lines)
            lines = linkedMapOf()
            bytes = 0
        }
        page.text.lineSequence().forEachIndexed { index, text ->
            BuilderCore.checkpoint()
            if (text.isBlank()) return@forEachIndexed
            val number = index + 1
            require(number <= 99999 && text.length <= 2400) { "Use shorter lines or split the page for local review." }
            val size = "$number | $text\n".toByteArray().size
            require(size <= 2400) { "One extracted line is too long to check intact." }
            if (bytes + size > 2400) flush()
            lines[number] = text
            bytes += size
        }
        flush()
        require(result.isNotEmpty()) { "No extracted text on this page. Try OCR for a scan." }
        return result
    }

    // Independent, conservative hints. Keep the two sources separate even when they agree.
    private val step = Regex("""^\s*([1-9][0-9]{0,2})[.)]\s+""")
    private val suspectNumber = Regex("""(?<![\p{L}\p{N}])(?:[0-9]+[OОIl][0-9]*|[OОIl][0-9]+)\s*(?:mm|cm|kg|mA|kPa|мм|см|кг)(?![\p{L}\p{N}])""")

    private val measurement = Regex("""^(.{1,100}?)(?: holds |: )([0-9]+(?:[.,][0-9]+)?) ([A-Za-zА-Яа-я]+)\.?$""")
    fun patternFlags(sections: List<Section>): List<Flag> = buildList {
        val values = mutableMapOf<Pair<String, String>, Pair<String, Int>>()
        val flagged = mutableSetOf<Int>()
        var previous: Int? = null
        for (section in sections) for ((line, text) in section.lines) {
            val current = step.find(text)?.groupValues?.get(1)?.toInt()
            if (previous != null && current != null && current > previous + 1) add(Flag(line, Reason.GAP))
            previous = current
            measurement.matchEntire(text.trim())?.let { match ->
                val (label, amount, unit) = match.destructured
                val first = values.getOrPut(label to unit) { amount to line }
                if (first.first != amount) {
                    if (flagged.add(first.second)) add(Flag(first.second, Reason.CONFLICT))
                    if (flagged.add(line)) add(Flag(line, Reason.CONFLICT))
                }
            }
            if ('\uFFFD' in text || suspectNumber.containsMatchIn(text)) add(Flag(line, Reason.OCR))
        }
    }

    data class Reading(val section: Section, val flags: List<Flag>?) {
        fun summary(): String {
            val range = "Lines ${section.lines.keys.first()}–${section.lines.keys.last()}"
            if (flags == null) return "$range · Unreadable model response. Review manually."
            if (flags.isEmpty()) return "$range · No issue suggested."
            return flags.joinToString("\n") { flag ->
                "Line ${flag.line} · ${flag.reason.hint}\n${section.lines.getValue(flag.line)}"
            }
        }

        fun metadata() = JSONObject().put("first_line", section.lines.keys.first())
            .put("last_line", section.lines.keys.last()).put("valid_response", flags != null)
            .put("flags", JSONArray(flags.orEmpty().map {
                JSONObject().put("line", it.line).put("code", it.reason.name)
            }))
    }

    fun engine(context: Context, model: Model): LocalAiEngine {
        val file = requireNotNull(ModelFiles.existingModel(model.filename)) { "Install ${model.label} in Settings first." }
        if (!StreamedMoeAiEngine.isModel(file)) {
            val entry = requireNotNull(ModelCatalog.forFile(file.name))
            require(file.length() == entry.bytes && BuilderReview.fingerprint(file) == entry.sha256) {
                "${model.label} verification failed. Check the downloaded model."
            }
            val size = (entry.bytes / 1048576).toInt()
            require(DeviceMemory.verdict(size, DeviceMemory.read(context)) == DeviceMemory.Verdict.COMFORTABLE) {
                "Close other apps or unload the chat model before checking a page."
            }
        }
        return LocalEngineFactory.create(context, file, preferGpu = true)
    }

    suspend fun read(engine: LocalAiEngine, section: Section): Reading = withTimeout(600_000) {
        val answer = StringBuilder()
        engine.generate(section.prompt(), AnswerMode.PAGE_CHECK) { delta ->
            if (answer.length <= 1024) answer.append(delta.take(1025 - answer.length))
        }
        Reading(section, section.parse(answer.toString()))
    }
}
