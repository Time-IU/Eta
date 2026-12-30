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
    fun bothKindsOfStreamingCloserRemainSourceOnly() {
        val parser = StreamingGfmParserSession()
        fun code(text: String, done: Boolean) = parser.parse(text, done).document.blocks.first() as MarkdownCode
        assertFalse(code(open, false).canPreviewSvg(true))
        // The table-tail projection can remove a line at an offset still inside the
        // original string. The replacement ticks are not a real closer (`|` follows).
        assertFalse(code(open + "```|", false).canPreviewSvg(true))
        val streaming = code(closed, false)
        assertTrue(streaming.hasRealCloser)
        assertFalse(streaming.canPreviewSvg(false))
        assertFalse(code("$closed\n\nmore", false).canPreviewSvg(false))
        val completed = code("$closed\n\nmore", true)
        assertTrue(completed.canPreviewSvg(true))
        assertEquals(body, completed.text.text)
    }

    @Test
    fun finalUnclosedFenceRecoversOnlyAnEntireSafeSvgBody() {
        val parser = StreamingGfmParserSession()
        fun code(text: String, done: Boolean = true) =
            parser.parse(text, done).document.blocks.last() as MarkdownCode

        assertFalse(code(open, false).canPreviewSvg(true))
        val recovered = code("Before\n\n$open")
        assertFalse(recovered.hasRealCloser)
        assertFalse(recovered.canPreviewSvg(false))
        assertTrue(recovered.canPreviewSvg(true))
        assertEquals(body, recovered.text.text)
        assertTrue(code(open.trimEnd()).canPreviewSvg(true))
        assertTrue(code(open.replace("\n", "\r\n")).canPreviewSvg(true))
        assertFalse(code(open, false).canPreviewSvg(true))

        for (rejected in listOf(
            body.substringBefore("</svg>"),
            "prefix\n$body", "$body\nAfter", "$body\n$body", "$body\n``",
            body.replace("<circle", "<script/><circle"),
            body.replace("<circle", "<use href='https://example.invalid/a.svg#id'/><circle"),
            body.replace("<circle", "<use href='file:///dummy.svg#id'/><circle"),
            body.replace("<circle", "<title>&amp;</title><circle"),
        )) {
            assertFalse(rejected, code("```svg\n$rejected").canPreviewSvg(true))
        }
        assertFalse(code(open.replaceFirst("svg", "svg extra")).canPreviewSvg(true))
    }

    @Test
    fun onlyHitsInsideTheSvgBodyRequireSourceView() {
        val source = "Before\n\n$closed\n\nAfter"
        val block = StreamingGfmParserSession().parse(source, true).document.blocks.filterIsInstance<MarkdownCode>().single()
        val outsideBefore = 0..5
        val outsideAfter = source.indexOf("After") until source.length
        val inside = source.indexOf("circle").let { it until it + 6 }
        assertTrue(block.canPreviewSvg(true, searchRange = outsideBefore))
        assertTrue(block.canPreviewSvg(true, speechRange = outsideAfter))
        assertTrue(block.canPreviewSvg(true, searchRange = outsideBefore, speechRange = outsideAfter))
        assertFalse(block.canPreviewSvg(true, searchRange = inside, speechRange = outsideAfter))
        assertFalse(block.canPreviewSvg(true, searchRange = outsideBefore, speechRange = inside))
        assertFalse(block.canPreviewSvg(false, searchRange = outsideBefore))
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
