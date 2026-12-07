package io.github.mangi.eta.ui.markdown

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import io.github.mangi.eta.ui.components.withChatSearchHighlight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownCodeHighlightTest {
    @Test
    fun usesTheFirstInfoWordAndRecognizesLanguageAliases() {
        assertTokens("  KT file=/tmp/Main.kt", "val n = 42", CodeTokenKind.Keyword to "val", CodeTokenKind.Number to "42")
        assertTokens("java", "public class Test", CodeTokenKind.Keyword to "public", CodeTokenKind.Keyword to "class")
        assertTokens("tsx", "type X = null", CodeTokenKind.Keyword to "type", CodeTokenKind.Literal to "null")
        assertTokens("mjs", "const type = null", CodeTokenKind.Keyword to "const", CodeTokenKind.Literal to "null")
        assertTokens("PYTHON3", "return None", CodeTokenKind.Keyword to "return", CodeTokenKind.Literal to "None")
        assertTokens("bash", "if true; then # note", CodeTokenKind.Keyword to "if", CodeTokenKind.Keyword to "then", CodeTokenKind.Comment to "# note")
        assertTokens("JSON", "[-0.25e+2,true]", CodeTokenKind.Number to "-0.25e+2", CodeTokenKind.Literal to "true")
    }

    @Test
    fun leavesUnsupportedOrOversizedBlocksPlain() {
        val source = AnnotatedString("val n = 42")
        for (info in listOf(null, "", "   ", "text", "chart", "mermaid", "unknown py", " ".repeat(100) + "kt", "x".repeat(100))) {
            val tokens = tokenizeMarkdownCode(source.text, info)
            assertTrue(tokens.isEmpty())
            assertSame(source, source.withMarkdownCodeHighlight(tokens, isDark = false))
        }
        val maxLength = "val" + " ".repeat(MAX_HIGHLIGHT_CODE_LENGTH - 3)
        assertEquals(1, tokenizeMarkdownCode(maxLength, "kt").size)
        assertTrue(tokenizeMarkdownCode(maxLength + " ", "kt").isEmpty())
        val maxSpans = "0 ".repeat(MAX_HIGHLIGHT_CODE_SPANS)
        assertEquals(MAX_HIGHLIGHT_CODE_SPANS, tokenizeMarkdownCode(maxSpans, "json").size)
        assertTrue(tokenizeMarkdownCode(maxSpans + "0", "json").isEmpty())
    }

    @Test
    fun consumesStringsAndCommentsBeforeLookingForKeywords() {
        val escaped = "\"a\\\" // comment 3\""
        val raw = "\"\"\"first\r\n// return 4\"\"\""
        val comment = "/* try /* nested */ return */"
        assertTokens(
            "kt", "val x = $escaped\r\n$raw $comment 0xF_F",
            CodeTokenKind.Keyword to "val",
            CodeTokenKind.String to escaped,
            CodeTokenKind.String to raw,
            CodeTokenKind.Comment to comment,
            CodeTokenKind.Number to "0xF_F",
        )
        assertTokens(
            "py", "'''if True\n# return''' # 'quote'\r\nFalse",
            CodeTokenKind.String to "'''if True\n# return'''",
            CodeTokenKind.Comment to "# 'quote'",
            CodeTokenKind.Literal to "False",
        )
        assertTokens("js", "`if\n// return` true", CodeTokenKind.String to "`if\n// return`", CodeTokenKind.Literal to "true")
        assertTokens("sh", "echo foo#bar \"if\" # comment", CodeTokenKind.String to "\"if\"", CodeTokenKind.Comment to "# comment")
    }

    @Test
    fun handlesIncompleteStreamingInputAndRecoversAfterSingleLineStrings() {
        assertTokens("kt", "\"open\r\nreturn /* unfinished", CodeTokenKind.String to "\"open",
            CodeTokenKind.Keyword to "return", CodeTokenKind.Comment to "/* unfinished")
        assertTokens("json", "\"unterminated\\", CodeTokenKind.String to "\"unterminated\\")
        assertTokens("py", "'''still\nopen", CodeTokenKind.String to "'''still\nopen")
    }

    @Test
    fun preservesUtf16OffsetsTextAndAnnotationsWithSearchLayeredLast() {
        // U+10400 is a supplementary-plane letter; the first 'val' is part of its identifier.
        val source = "𐐀val 😀\tval name = \"汉😀\"\r\n"
        val valStart = source.lastIndexOf("val")
        val stringStart = source.indexOf('"')
        val tokens = tokenizeMarkdownCode(source, "kt")
        assertEquals(listOf(
            CodeToken(CodeTokenKind.Keyword, valStart, valStart + 3),
            CodeToken(CodeTokenKind.String, stringStart, source.lastIndexOf('"') + 1),
        ), tokens)

        val base = AnnotatedString.Builder(source).apply {
            addStringAnnotation("source", "keep", 0, 5)
        }.toAnnotatedString()
        val light = base.withMarkdownCodeHighlight(tokens, isDark = false)
        val dark = base.withMarkdownCodeHighlight(tokens, isDark = true)
        assertNotEquals(light.spanStyles.first().item.color, dark.spanStyles.first().item.color)
        assertEquals(tokens.map { it.start to it.end }, light.spanStyles.map { it.start to it.end })
        assertTrue(light.spanStyles.all { it.item == SpanStyle(color = it.item.color) })
        val selected = valStart until valStart + 3
        val searched = light.withChatSearchHighlight(listOf(selected))
        assertEquals(source, searched.text)
        assertEquals(base.getStringAnnotations(0, source.length), searched.getStringAnnotations(0, source.length))
        val hit = searched.spanStyles.last()
        assertEquals(selected.first to selected.last + 1, hit.start to hit.end)
        assertEquals(Color(0xFF251A00), hit.item.color)
        assertEquals(light.spanStyles, searched.spanStyles.dropLast(1))
    }

    private fun assertTokens(info: String, source: String, vararg expected: Pair<CodeTokenKind, String>) {
        val tokens = tokenizeMarkdownCode(source, info)
        assertTrue(tokens.zipWithNext().all { (a, b) -> a.end <= b.start })
        assertEquals(expected.toList(), tokens.map { it.kind to source.substring(it.start, it.end) })
    }
}
