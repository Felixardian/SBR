package com.sbr.nativeapp

/**
 * Re-indent JSON text without re-serializing it.
 *
 * JSONObject.toString(2) rewrites the document: it escapes "/" as "\/",
 * may reorder keys and normalizes numbers/strings, so tapping 格式化
 * visibly scrambled a hand-written config. This formatter only changes
 * whitespace between tokens: key order, string contents (including
 * escapes) and number spellings are preserved byte for byte.
 * Callers validate with strictObject first; this still rejects
 * unbalanced or trailing content rather than emitting a broken draft.
 */
internal fun prettyJson(text: String): String {
    val out = StringBuilder(text.length + 64)
    var i = 0
    var depth = 0
    fun fail(): Nothing = throw IllegalArgumentException("Invalid JSON")
    fun skipSpace() { while (i < text.length && text[i] in " \t\r\n") i++ }
    fun indent() { repeat(depth) { out.append("  ") } }
    fun string() {
        // Copy the literal verbatim, honouring backslash escapes. The one
        // exception is "\/", which JSONObject emits for every URL and
        // which is never needed in JSON.
        out.append('"')
        i++ // opening quote
        while (i < text.length) {
            when {
                text[i] == '\\' && i + 1 < text.length && text[i + 1] == '/' -> { out.append('/'); i += 2 }
                text[i] == '\\' && i + 1 < text.length -> { out.append(text, i, i + 2); i += 2 }
                text[i] == '"' -> { i++; out.append('"'); return }
                else -> out.append(text[i++])
            }
        }
        fail()
    }
    fun literal() {
        val start = i
        while (i < text.length && text[i] !in " \t\r\n,]}:") i++
        if (i == start) fail()
        out.append(text, start, i)
    }
    fun value() {
        if (depth > 128) fail()
        skipSpace()
        if (i >= text.length) fail()
        when (text[i]) {
            '{' -> {
                i++; skipSpace()
                if (i < text.length && text[i] == '}') { i++; out.append("{}"); return }
                out.append("{\n"); depth++
                while (true) {
                    skipSpace()
                    if (i >= text.length || text[i] != '"') fail()
                    indent(); string()
                    skipSpace()
                    if (i >= text.length || text[i] != ':') fail()
                    i++; out.append(": ")
                    value()
                    skipSpace()
                    when {
                        i < text.length && text[i] == ',' -> { i++; out.append(",\n") }
                        i < text.length && text[i] == '}' -> {
                            i++; depth--; out.append("\n"); indent(); out.append("}"); return
                        }
                        else -> fail()
                    }
                }
            }
            '[' -> {
                i++; skipSpace()
                if (i < text.length && text[i] == ']') { i++; out.append("[]"); return }
                out.append("[\n"); depth++
                while (true) {
                    indent(); value()
                    skipSpace()
                    when {
                        i < text.length && text[i] == ',' -> { i++; out.append(",\n") }
                        i < text.length && text[i] == ']' -> {
                            i++; depth--; out.append("\n"); indent(); out.append("]"); return
                        }
                        else -> fail()
                    }
                }
            }
            '"' -> string()
            else -> literal()
        }
    }
    value()
    skipSpace()
    if (i != text.length) fail()
    out.append('\n')
    return out.toString()
}
