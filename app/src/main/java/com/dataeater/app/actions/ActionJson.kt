package com.dataeater.app.actions

/** Syntax-only JSON gate: Android's JSONObject intentionally accepts non-JSON extensions. */
internal object ActionJson {
    fun check(text: String) { Parser(text).run() }
    private class Parser(val s: String) {
        var i = 0
        var tokens = 0
        fun whitespace() { while (i < s.length && s[i] in " \t\r\n") i++ }
        fun expect(c: Char) { whitespace(); require(i < s.length && s[i++] == c) { "Malformed action JSON." } }
        fun run() { value(0); whitespace(); require(i == s.length) { "Trailing action JSON data." } }
        fun value(depth: Int) {
            require(depth <= 24 && ++tokens <= 5000) { "Action JSON is too complex." }
            whitespace(); require(i < s.length)
            when (s[i]) {
                '{' -> {
                    i++; whitespace()
                    if (i < s.length && s[i] == '}') { i++; return }
                    while (true) {
                        string(); expect(':'); value(depth + 1); whitespace()
                        require(i < s.length)
                        if (s[i] == '}') { i++; break }
                        expect(',')
                    }
                }
                '[' -> {
                    i++; whitespace()
                    if (i < s.length && s[i] == ']') { i++; return }
                    while (true) {
                        value(depth + 1); whitespace(); require(i < s.length)
                        if (s[i] == ']') { i++; break }
                        expect(',')
                    }
                }
                '"' -> string()
                't', 'f', 'n' -> {
                    val word = when (s[i]) { 't' -> "true"; 'f' -> "false"; else -> "null" }
                    require(s.startsWith(word, i)); i += word.length
                }
                else -> {
                    val m = Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?").find(s, i)
                    require(m != null && m.range.first == i) { "Malformed JSON value." }; i = m.range.last + 1
                }
            }
        }
        fun string() {
            expect('"')
            while (i < s.length) {
                val c = s[i++]
                if (c == '"') return
                require(c.code >= 32) { "Unescaped control in JSON." }
                if (c == '\\') {
                    require(i < s.length)
                    val escape = s[i++]
                    if (escape == 'u') {
                        require(i + 4 <= s.length && s.substring(i, i + 4).all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }); i += 4
                    } else require(escape in "\"\\/bfnrt") { "Invalid JSON escape." }
                }
            }
            error("Unterminated JSON string.")
        }
    }
}
