package io.github.mangi.eta.ui.markdown

/** Finds the source envelope, not safe XML. Only SafeSvg can authorize rendering or export. */
internal object StandaloneSvgSource {
    // Bound lookahead independently of SafeSvg. Allow some oversized candidates to show its error.
    private const val MAX_LOOKAHEAD = 256 * 1024

    fun rangeAt(source: String, offset: Int): IntRange? {
        val limit = offset + minOf(source.length - offset, MAX_LOOKAHEAD)
        fun matches(at: Int, token: String) = token.length <= limit - at && source.startsWith(token, at)
        fun skipSpace(from: Int): Int {
            var at = from
            while (at < limit && source[at].isWhitespace()) at++
            return at
        }
        fun endOf(from: Int, terminator: String): Int? {
            for (at in from..(limit - terminator.length)) {
                if (matches(at, terminator)) return at + terminator.length
            }
            return null
        }
        fun tagEnd(from: Int, declaration: Boolean = false): Int? {
            var quote = '\u0000'
            var brackets = 0
            for (at in from until limit) {
                val ch = source[at]
                if (quote != '\u0000') {
                    if (ch == quote) quote = '\u0000'
                    continue
                }
                when (ch) {
                    '\'', '"' -> quote = ch
                    '[' -> if (declaration) brackets++
                    ']' -> if (declaration && brackets > 0) brackets--
                    '>' -> if (brackets == 0) return at + 1
                }
            }
            return null
        }
        fun svgTag(at: Int, token: String): Boolean = matches(at, token) &&
            at + token.length < limit && source[at + token.length].let { it == '>' || it == '/' || it.isWhitespace() }

        val start = skipSpace(offset)
        var at = if (matches(start, "\uFEFF")) skipSpace(start + 1) else start
        while (at < limit) {
            val end = when {
                matches(at, "<?") -> endOf(at + 2, "?>")
                matches(at, "<!--") -> endOf(at + 4, "-->")
                matches(at, "<!DOCTYPE") -> tagEnd(at + 9, declaration = true)
                else -> break
            } ?: return null
            at = skipSpace(end)
        }
        if (!svgTag(at, "<svg")) return null
        var end = tagEnd(at + 4) ?: return null
        var depth = if (source[end - 2] == '/') 0 else 1
        while (depth > 0) {
            at = end
            while (at < limit && source[at] != '<') at++
            if (at == limit) return null
            end = when {
                matches(at, "<!--") -> endOf(at + 4, "-->")
                matches(at, "<![CDATA[") -> endOf(at + 9, "]]>")
                matches(at, "<?") -> endOf(at + 2, "?>")
                svgTag(at, "</svg") -> tagEnd(at + 5)?.also { depth-- }
                svgTag(at, "<svg") -> tagEnd(at + 4)?.also { if (source[it - 2] != '/') depth++ }
                else -> tagEnd(at + 1)
            } ?: return null
        }
        // Preserve trailing XML comments, but never include any Markdown outside the root.
        at = skipSpace(end)
        while (matches(at, "<!--")) {
            end = endOf(at + 4, "-->") ?: return null
            at = skipSpace(end)
        }
        return start until end
    }
}
