package com.dataeater.app.builder

/** Keep references and hints only. Re-open the matching source on explicit request. */
data class PageSummary(val total: Int, val kept: Int, val rows: List<Row>) {
    data class Row(val source: Int, val filename: String, val fingerprint: String, val page: Int,
                   val included: Boolean, val reasons: List<String>)

    companion object {
        private val warning = Regex("""(?<![\p{L}\p{N}])(warning|danger|caution|important|not|never|must|внимание|опасно|осторожно|не|нельзя|запрещено)(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)
        private val caption = Regex("""(?m)^\s*(fig(?:ure)?\.?|table|рис\.?|таблица)\s*\d+\b""", RegexOption.IGNORE_CASE)
        private val words = Regex("""\p{L}{2,}""")
        private val measure = Regex("""\d\s*(mm|cm|kg|ml|мм|см|кг|мл)(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)
        private val folio = Regex("""(?:page|стр\.?)?\s*\d+(?:\s*(?:/|of|из|-)\s*\d+)?""", RegexOption.IGNORE_CASE)

        fun keep(text: String): Boolean {
            if (text.length >= 100) return true
            if (warning.containsMatchIn(text) || caption.containsMatchIn(text)) return true
            return text.lineSequence().map { it.trim() }.any { line ->
                line.isNotEmpty() && !folio.matches(line) && !line.startsWith("©") &&
                    (measure.containsMatchIn(line) || words.findAll(line).take(2).count() == 2 ||
                        (line.length >= 5 && line.all { it.isUpperCase() }))
            }
        }

        fun from(docs: List<BuilderCore.Document>): PageSummary {
            val rows = mutableListOf<Row>()
            var total = 0
            var kept = 0
            docs.forEachIndexed { index, doc ->
                val pages = doc.pages.associateBy { it.number }
                val metrics = doc.pageMetrics.associateBy { it.page }
                val changes = doc.reviewChanges.associateBy { it.page }
                val count = maxOf(doc.totalPages, pages.keys.maxOrNull() ?: 0)
                total += count
                kept += pages.size
                for (n in 1..count) {
                    BuilderCore.checkpoint()
                    val page = pages[n]
                    val metric = metrics[n]
                    val reasons = buildList {
                        if (page == null) add(if (metric?.characters == 0) "Skipped · no readable text" else "Skipped · check the original")
                        else if (page.text.length < 200) add("Short text")
                        if (metric?.ocr?.status == "used") add("Read from an image · check names and numbers")
                        if (changes[n]?.flags?.isNotEmpty() == true) add("Text changed during review")
                        if (page != null && page.text.length <= 12000) {
                            val hints = LocalPageCheck.patternFlags(listOf(LocalPageCheck.Section(
                                page.text.lines().mapIndexed { i, line -> i + 1 to line }.filter { it.second.isNotBlank() }.toMap())))
                            addAll(hints.map { it.reason.hint }.distinct())
                        }
                    }
                    if (reasons.isNotEmpty()) rows.add(Row(index, doc.filename, doc.fingerprint, n, page != null, reasons))
                }
            }
            return PageSummary(total, kept, rows.sortedBy { it.included })
        }
    }
}
