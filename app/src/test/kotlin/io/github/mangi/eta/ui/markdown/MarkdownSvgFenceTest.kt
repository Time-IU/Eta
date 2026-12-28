package io.github.mangi.eta.ui.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownSvgFenceTest {
    private val body = "<svg viewBox='0 0 10 10'>\n  <circle r='2'/>\n</svg>"
    private val open = "```svg\n$body\n"
    private val closed = open + "```"

    @Test
    fun syntheticOrMissingCloserAndStreamingRealCloserRemainSourceOnly() {
        val parser = StreamingGfmParserSession()
        fun code(text: String, done: Boolean) = parser.parse(text, done).document.blocks.first() as MarkdownCode
        assertFalse(code(open, false).canPreviewSvg(true))
        assertFalse(code(open, true).canPreviewSvg(true))
        val streaming = code(closed, false)
        assertTrue(streaming.hasRealCloser)
        assertFalse(streaming.canPreviewSvg(false))
        assertFalse(code("$closed\n\nmore", false).canPreviewSvg(false))
        val completed = code("$closed\n\nmore", true)
        assertTrue(completed.canPreviewSvg(true))
        assertEquals(body, completed.text.text)
    }

    @Test
    fun historyUsesTheSameExactFenceAndKeepsOtherLanguagesUnchanged() {
        fun history(info: String) = StreamingGfmParserSession().parse(
            closed.replaceFirst("svg", info), true,
        ).document.blocks.single() as MarkdownCode
        assertTrue(history("svg").canPreviewSvg(true))
        assertTrue(history("SVG").canPreviewSvg(true))
        for (info in listOf("xml", "html", "svg file=x", "mermaid", "svgx")) {
            assertFalse(history(info).canPreviewSvg(true))
        }
        assertTrue(history("mermaid").hasMermaidPreview)
    }
}
