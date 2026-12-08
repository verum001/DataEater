package com.dataeater.app.engine.experimental

import java.text.Normalizer
import java.util.Locale

/** BERT WordPiece for the two pinned experimental exports; not a general HF tokenizer. */
internal class WordPiece(vocabulary: List<String>, private val lowercase: Boolean) {
    private val vocabulary = vocabulary.withIndex().associate { it.value to it.index.toLong() }
    val start = this.vocabulary.getValue("[CLS]")
    val end = this.vocabulary.getValue("[SEP]")
    private val unknown = this.vocabulary.getValue("[UNK]")

    fun tokens(text: String): List<Long> {
        require(text.length <= 16_000)
        val cleaned = buildString {
            text.codePoints().forEach { cp ->
                val type = Character.getType(cp)
                when {
                    cp == 0 || cp == 0xfffd -> Unit
                    cp == 9 || cp == 10 || cp == 13 || Character.isWhitespace(cp) || type == Character.SPACE_SEPARATOR.toInt() -> append(' ')
                    type == Character.CONTROL.toInt() || type == Character.FORMAT.toInt() -> Unit
                    chinese(cp) -> { append(' '); appendCodePoint(cp); append(' ') }
                    else -> appendCodePoint(cp)
                }
            }
        }
        val basic = mutableListOf<String>()
        cleaned.split(Regex("\\s+")).filter { it.isNotBlank() }.forEach { word ->
            val normalized = if (lowercase) Normalizer.normalize(word.lowercase(Locale.ROOT), Normalizer.Form.NFD)
                .filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() } else word
            val token = StringBuilder()
            normalized.codePoints().forEach { cp ->
                if (punctuation(cp)) {
                    if (token.isNotEmpty()) { basic += token.toString(); token.setLength(0) }
                    basic += String(Character.toChars(cp))
                } else token.appendCodePoint(cp)
            }
            if (token.isNotEmpty()) basic += token.toString()
        }
        return basic.flatMap { word ->
            if (word.codePointCount(0, word.length) > 100) return@flatMap listOf(unknown)
            val result = mutableListOf<Long>()
            var start = 0
            while (start < word.length) {
                var end = word.length
                var found: Long? = null
                while (start < end) {
                    found = vocabulary[(if (start == 0) "" else "##") + word.substring(start, end)]
                    if (found != null) break
                    end = word.offsetByCodePoints(end, -1)
                }
                if (found == null) return@flatMap listOf(unknown)
                result += found; start = end
            }
            result
        }
    }
    private fun punctuation(cp: Int): Boolean = cp in 33..47 || cp in 58..64 || cp in 91..96 || cp in 123..126 ||
        Character.getType(cp) in setOf(20, 21, 22, 23, 24, 29, 30)
    private fun chinese(cp: Int): Boolean = cp in 0x4e00..0x9fff || cp in 0x3400..0x4dbf || cp in 0x20000..0x2a6df ||
        cp in 0x2a700..0x2b73f || cp in 0x2b740..0x2b81f || cp in 0x2b820..0x2ceaf || cp in 0xf900..0xfaff || cp in 0x2f800..0x2fa1f
}
