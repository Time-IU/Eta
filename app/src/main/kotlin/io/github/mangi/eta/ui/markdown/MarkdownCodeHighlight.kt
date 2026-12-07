package io.github.mangi.eta.ui.markdown

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle

internal const val MAX_HIGHLIGHT_CODE_LENGTH = 16_384
internal const val MAX_HIGHLIGHT_CODE_SPANS = 1_024
private const val MAX_LANGUAGE_LABEL_LENGTH = 16
private const val MAX_LANGUAGE_PREFIX_LENGTH = 64
private const val MAX_KEYWORD_LENGTH = 16

internal enum class CodeTokenKind { Keyword, Literal, String, Number, Comment }

/** Half-open UTF-16 offsets into the exact rendered code body. */
internal data class CodeToken(val kind: CodeTokenKind, val start: Int, val end: Int)

/** Best-effort lexical highlighting, not a parser. Oversized or unsupported blocks stay plain. */
internal fun tokenizeMarkdownCode(source: String, info: String?): List<CodeToken> {
    if (source.isEmpty() || source.length > MAX_HIGHLIGHT_CODE_LENGTH) return emptyList()
    val language = CodeLanguage.fromInfo(info) ?: return emptyList()
    val tokens = mutableListOf<CodeToken>()
    var i = 0
    while (i < source.length) {
        val start = i
        val c = source[i]
        val kind = when {
            language.lineComment?.let { source.startsWith(it, i) } == true &&
                (language != CodeLanguage.Shell || source.isShellCommentStart(i)) -> {
                do { i++ } while (i < source.length && !source[i].isCodeLineBreak())
                CodeTokenKind.Comment
            }
            language.cStyleComments && source.startsWith("/*", i) -> {
                i = source.blockCommentEnd(i, nested = language == CodeLanguage.Kotlin)
                CodeTokenKind.Comment
            }
            language.isQuote(c) -> {
                i = source.quotedEnd(i, language)
                CodeTokenKind.String
            }
            c in '0'..'9' || (language == CodeLanguage.Json && c == '-' &&
                i + 1 < source.length && source[i + 1] in '0'..'9') -> {
                i = source.numberEnd(i, language)
                CodeTokenKind.Number
            }
            else -> {
                val cp = source.codePointAt(i)
                i += Character.charCount(cp)
                if (!isCodeIdentifierStart(cp) && !(language == CodeLanguage.Shell && c == '-')) continue
                while (i < source.length) {
                    val next = source.codePointAt(i)
                    if (!isCodeIdentifierPart(next) && !(language == CodeLanguage.Shell && next == '-'.code)) break
                    i += Character.charCount(next)
                }
                // No language table contains long identifiers; avoid allocating slices for them.
                if (i - start > MAX_KEYWORD_LENGTH) continue
                val word = source.substring(start, i)
                when (word) {
                    in language.literals -> CodeTokenKind.Literal
                    in language.keywords -> CodeTokenKind.Keyword
                    else -> continue
                }
            }
        }
        if (tokens.size == MAX_HIGHLIGHT_CODE_SPANS) return emptyList()
        tokens += CodeToken(kind, start, i)
    }
    return tokens
}

private fun isCodeIdentifierStart(cp: Int): Boolean =
    cp == '_'.code || cp == '$'.code || Character.isUnicodeIdentifierStart(cp)

private fun isCodeIdentifierPart(cp: Int): Boolean =
    cp == '$'.code || Character.isUnicodeIdentifierPart(cp)

private fun Char.isCodeLineBreak(): Boolean = this == '\n' || this == '\r'

private fun String.isShellCommentStart(index: Int): Boolean =
    index == 0 || this[index - 1].isWhitespace() || this[index - 1] in ";|&()<>"

private fun String.blockCommentEnd(start: Int, nested: Boolean): Int {
    var depth = 1
    var i = start + 2
    while (i < length) {
        when {
            startsWith("*/", i) -> {
                i += 2
                if (--depth == 0) return i
            }
            nested && startsWith("/*", i) -> {
                depth++
                i += 2
            }
            else -> i++
        }
    }
    return i
}

private fun String.quotedEnd(start: Int, language: CodeLanguage): Int {
    val quote = this[start]
    val triple = when (language) {
        CodeLanguage.Kotlin, CodeLanguage.Java -> quote == '"' && startsWith("\"\"\"", start)
        CodeLanguage.Python -> startsWith(if (quote == '"') "\"\"\"" else "'''", start)
        else -> false
    }
    val multiline = triple || quote == '`' || language == CodeLanguage.Shell
    val escapes = !(language == CodeLanguage.Kotlin && (triple || quote == '`')) &&
        !(language == CodeLanguage.Shell && quote == '\'')
    var i = start + if (triple) 3 else 1
    while (i < length) {
        val c = this[i]
        if (!multiline && c.isCodeLineBreak()) break
        if (escapes && c == '\\' && i + 1 < length) {
            // Keep a CRLF escape together. JSON and JVM single-line literals cannot continue.
            val next = this[i + 1]
            if (multiline || !next.isCodeLineBreak() || language.allowsLineContinuation) {
                i += if (next == '\r' && i + 2 < length && this[i + 2] == '\n') 3 else 2
                continue
            }
        }
        if (c == quote) {
            if (!triple) return i + 1
            if (i + 2 < length && this[i + 1] == quote && this[i + 2] == quote) return i + 3
        }
        i++
    }
    return i
}

private fun String.numberEnd(start: Int, language: CodeLanguage): Int {
    val json = language == CodeLanguage.Json
    var i = if (this[start] == '-') start + 1 else start
    if (!json && getOrNull(i) == '0') {
        val radix = when (getOrNull(i + 1)) {
            'x', 'X' -> 16
            'o', 'O' -> 8
            'b', 'B' -> 2
            else -> 0
        }
        if (radix != 0 && getOrNull(i + 2)?.digitToIntOrNull(radix) != null) {
            return digitsEnd(i + 2, radix, separators = true)
        }
    }
    i = digitsEnd(i, radix = 10, separators = !json)
    if (getOrNull(i) == '.' && getOrNull(i + 1)?.let { it in '0'..'9' } == true) {
        i = digitsEnd(i + 1, radix = 10, separators = !json)
    }
    if (getOrNull(i) == 'e' || getOrNull(i) == 'E') {
        var exponent = i + 1
        if (getOrNull(exponent) == '+' || getOrNull(exponent) == '-') exponent++
        if (getOrNull(exponent)?.let { it in '0'..'9' } == true) {
            i = digitsEnd(exponent, radix = 10, separators = !json)
        }
    }
    return i
}

private fun String.digitsEnd(start: Int, radix: Int, separators: Boolean): Int {
    var i = start
    while (i < length) {
        val c = this[i]
        if (c.digitToIntOrNull(radix) == null && !(separators && c == '_')) break
        i++
    }
    return i
}

private enum class CodeLanguage(
    val lineComment: String?,
    val cStyleComments: Boolean = false,
    val keywords: Set<String> = emptySet(),
    val literals: Set<String> = setOf("true", "false", "null"),
) {
    Kotlin("//", true, words(
        "as break catch class companion constructor continue data do else enum finally for fun if import in " +
            "init interface internal is object open out override package private protected public reified return " +
            "sealed suspend super this throw try typealias val var when where while",
    )),
    Java("//", true, words(
        "abstract assert boolean break byte case catch char class const continue default do double else enum " +
            "extends final finally float for if implements import instanceof int interface long native new " +
            "package private protected public record return sealed short static super switch synchronized " +
            "this throw throws try var void volatile while yield",
    )),
    JavaScript("//", true, jsKeywords, jsLiterals),
    TypeScript("//", true, jsKeywords + words(
        "abstract declare enum implements infer interface is keyof namespace private protected public " +
            "readonly satisfies type",
    ), jsLiterals),
    Python("#", keywords = words(
        "and as assert async await break case class continue def del elif else except finally for from global " +
            "if import in is lambda match nonlocal not or pass raise return try while with yield",
    ), literals = words("True False None")),
    Shell("#", keywords = words("case do done elif else esac fi for function if in select then time until while"),
        literals = emptySet()),
    Json(null);

    fun isQuote(c: Char): Boolean = c == '"' || (c == '\'' && this != Json) ||
        (c == '`' && (this == Kotlin || this == JavaScript || this == TypeScript || this == Shell))

    val allowsLineContinuation: Boolean get() = this == Python || this == JavaScript || this == TypeScript

    companion object {
        /** Only the leading info-string word identifies the language; metadata is ignored. */
        fun fromInfo(info: String?): CodeLanguage? {
            if (info == null) return null
            var start = 0
            val prefixLimit = minOf(info.length, MAX_LANGUAGE_PREFIX_LENGTH)
            while (start < prefixLimit && info[start].isWhitespace()) start++
            if (start == prefixLimit) return null
            var end = start
            while (end < info.length && !info[end].isWhitespace()) {
                if (end - start == MAX_LANGUAGE_LABEL_LENGTH) return null
                end++
            }
            val syntax = RichReplyCapabilities.syntaxForLabel(info.substring(start, end)) ?: return null
            return valueOf(syntax.name)
        }
    }
}

private fun words(text: String): Set<String> = text.split(' ').toSet()

private val jsKeywords = words(
    "as async await break case catch class const continue debugger default delete do else export extends " +
        "finally for from function if import in instanceof let new of return static super switch this throw " +
        "try typeof var void while with yield",
)
private val jsLiterals = words("true false null undefined NaN Infinity")

// Foreground color only: no font metrics, substitutions, or changes to offsets/annotations.
internal fun AnnotatedString.withMarkdownCodeHighlight(tokens: List<CodeToken>, isDark: Boolean): AnnotatedString {
    if (tokens.isEmpty()) return this
    return AnnotatedString.Builder(this).apply {
        for (token in tokens) {
            val color = when (token.kind) {
                CodeTokenKind.Keyword -> if (isDark) Color(0xFFD2AEFF) else Color(0xFF7040A3)
                CodeTokenKind.Literal -> if (isDark) Color(0xFF9CCBFF) else Color(0xFF1B578E)
                CodeTokenKind.String -> if (isDark) Color(0xFFAAD79C) else Color(0xFF286225)
                CodeTokenKind.Number -> if (isDark) Color(0xFFFFC794) else Color(0xFF8D481C)
                CodeTokenKind.Comment -> if (isDark) Color(0xFFADB9C6) else Color(0xFF53616F)
            }
            addStyle(SpanStyle(color = color), token.start, token.end)
        }
    }.toAnnotatedString()
}

@Composable
internal fun rememberMarkdownCodeHighlight(block: MarkdownCode, isDark: Boolean): AnnotatedString {
    val tokens = remember(block.text.text, block.language) { tokenizeMarkdownCode(block.text.text, block.language) }
    return remember(block.text, tokens, isDark) { block.text.withMarkdownCodeHighlight(tokens, isDark) }
}
