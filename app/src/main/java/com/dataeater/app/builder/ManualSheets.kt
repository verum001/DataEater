package com.dataeater.app.builder

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Select physical pages for image review only. All extracted passages stay in the local job. */
internal object ManualSheets {
    private val drawing = Regex("""(?i)\b(?:schematics?|diagrams?|wiring|exploded view|circuit layout|схема|чертёж|schaltplan|schéma)\b""")
    private val figure = Regex("""(?im)^\s*(?:fig(?:ure)?\.?|рис\.?|abb\.?|table|legend|key to figure|parts list)\s*\d*""")
    private val label = Regex("""(?m)^\s*(?:[A-Z]{1,2}|\d{1,3})[.)-]?\s+\p{L}""")
    fun choose(doc: BuilderCore.Document, allPages: Boolean = false): List<BuilderCore.Page> {
        val pages = doc.pages.filter {
            BuilderCore.checkpoint()
            it.text.isNotBlank() && it.text.length <= 32000 && BuilderCore.passages(listOf(it)).size in 1..64
        }
        if (allPages || pages.size <= MobileBatches.SIZE) return pages
        val marked = pages.filter { p ->
            val t = p.text
            drawing.containsMatchIn(t) || figure.containsMatchIn(t) || label.findAll(t).take(4).count() >= 4
        }.mapTo(hashSetOf()) { it.number }
        // Keep every matching sheet and its neighbours (often a key or continuation).
        // Without reliable titles the entire readable document is safer than a random sample.
        return if (marked.isEmpty()) pages else pages.filter {
            it.number in marked || it.number - 1 in marked || it.number + 1 in marked
        }
    }

    fun zip(review: File, output: File, selected: List<BuilderCore.Page>) {
        ZipOutputStream(output.outputStream().buffered()).use { zip ->
            fun add(path: String, data: ByteArray) {
                BuilderCore.checkpoint()
                zip.putNextEntry(ZipEntry(path))
                zip.write(data)
                zip.closeEntry()
            }
            for (file in listOf("LLM_PROMPT.txt", "template.json")) add(file, File(review, file).readBytes())
            zip.putNextEntry(ZipEntry("original/pages.txt"))
            for (p in selected) {
                BuilderCore.checkpoint()
                zip.write(BuilderReview.render(listOf(p)).toByteArray())
            }
            zip.closeEntry()
            for (p in selected) {
                val path = "media/page-${p.number}.png"
                File(review, path).inputStream().use { input ->
                    zip.putNextEntry(ZipEntry(path))
                    input.copyTo(zip, 65536)
                    zip.closeEntry()
                }
            }
        }
    }
}
