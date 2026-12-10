package com.dataeater.app.engine

/** Literal identity for a single explicitly labelled fuse/fault/error code, not answer verification. */
internal object ExplicitCodeQuery {
    private const val CODE = "[\\p{L}]{1,4}[-‐‑–]?[0-9]{1,6}"
    private const val LEFT = "(?<![\\p{L}\\p{N}_])"
    private const val RIGHT = "(?![\\p{L}\\p{N}_])"
    private const val LABEL = "(?:fuses?|(?:(?:fault|error)\\s+)?codes?|dtc|предохранител[\\p{L}]*|код(?:а|у|ом|е|ы|ов|ах)?(?:\\s+(?:ошиб[\\p{L}]*|неисправност[\\p{L}]*))?)"
    private val codes = Regex(LEFT + CODE + RIGHT)
    private val forward = Regex(LEFT + LABEL + RIGHT + "\\s*[:#№]?\\s*(?:(?:is|are|number|no|номер|номером|под|это)\\s+){0,3}" + CODE + RIGHT, RegexOption.IGNORE_CASE)
    private val backward = Regex(LEFT + CODE + RIGHT + "\\s+" + LABEL + RIGHT, RegexOption.IGNORE_CASE)
    private val shorthandRange = Regex(LEFT + CODE + "\\s*[-–/]\\s*[0-9]")

    fun pattern(query: String): Regex? {
        // Do not guess at multi-code comparisons, ranges, part/model combinations or aliases.
        val found = codes.findAll(query).toList()
        if (found.size != 1 || shorthandRange.containsMatchIn(query)) return null
        val code = found.single()
        val labelled = forward.findAll(query).any { code.range.first in it.range } ||
            backward.findAll(query).any { code.range.first in it.range }
        if (!labelled) return null
        val literal = code.value.map { if (it in "‐‑–") '-' else it }.joinToString("")
        val escaped = Regex.escape(literal).replace("-", "\\E[-‐‑–]\\Q")
        return Regex(LEFT + escaped + RIGHT, RegexOption.IGNORE_CASE)
    }
}
