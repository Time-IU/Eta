package io.github.mangi.eta.ui.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StandaloneSvgSourceTest {
    private val splitSvg = """
        <svg viewBox="0 0 10 10">
          <title>图形</title>

            <g><circle cx="5" cy="5" r="2"/></g>

        </svg>
    """.trimIndent()

    @Test
    fun completeSnapshotCoalescesTheOriginalSourceAcrossGfmBlocks() {
        val prefix = "**Before**\n\n"
        val content = "$prefix$splitSvg\n\n**After**"
        val parser = StreamingGfmParserSession()
        val streaming = parser.parse(content, false).document.blocks
        assertTrue(streaming.any { it is MarkdownCode && it.language == null })
        assertTrue(streaming.none { it is MarkdownCode && it.canPreviewSvg(true) })
        val (before, svg, after) = parser.parse(content, true).document.blocks.also { assertEquals(3, it.size) }
        assertEquals("Before", (before as MarkdownParagraph).text.text)
        assertEquals("After", (after as MarkdownParagraph).text.text)
        svg as MarkdownCode
        assertTrue(svg.canPreviewSvg(true))
        assertFalse(svg.canPreviewSvg(false))
        assertEquals(prefix.length, svg.offset)
        assertEquals(splitSvg, svg.text.text)
        assertEquals(listOf(MarkdownSourceRun(prefix.length, prefix.length + splitSvg.length, 0, splitSvg.length)), svg.sourceRuns)
        assertNotNull(SafeSvg.parse(svg.text.text))
        assertEquals(svg, StreamingGfmParserSession().parse(content, true).document.blocks[1])
    }

    @Test
    fun rangePreservesXmlDeclarationCommentsAndSelfClosingRoot() {
        val svg = "<?xml version='1.0'?>\n<!-- > </svg> -->\n<svg viewBox='0 0 10 10'/>"
        val code = StreamingGfmParserSession().parse("\n$svg\n", true).document.blocks.single() as MarkdownCode
        assertEquals(svg, code.text.text)
        assertEquals(1, code.offset)
        assertTrue(code.canPreviewSvg(true))
        // A self-closing root is recognizable, but it has no drawable shapes.
        assertNull(SafeSvg.parse(code.text.text))
    }

    @Test
    fun unsafeOrUnsupportedBareSvgRetainsSourceWithoutReachingAnyRenderer() {
        val bad = listOf(
            "<svg viewBox='0 0 10 10'><script>bad</script></svg>" to SvgRejection.SafetyPolicy,
            "<svg viewBox='0 0 10 10'><use href='https://example.invalid/a.svg#shape'/></svg>" to SvgRejection.SafetyPolicy,
            "<?xml-stylesheet href='https://example.invalid/style.css'?>\n<svg viewBox='0 0 10 10'><circle r='2'/></svg>" to SvgRejection.SafetyPolicy,
            "<!DOCTYPE svg [<!ENTITY bad 'text'>]>\n<svg viewBox='0 0 10 10'><title>&bad;</title></svg>" to SvgRejection.SafetyPolicy,
            "<svg viewBox='0 0 10 10' data-example='unsupported'><circle r='2'/></svg>" to SvgRejection.UnsupportedAttribute,
            "<svg viewBox='0 0 10 10'>${"<g>".repeat(25)}${"</g>".repeat(25)}</svg>" to SvgRejection.SafetyPolicy,
            "<svg viewBox='0 0 10 10'><g></svg>" to SvgRejection.MalformedXml,
            "<svg viewBox='0 0 10 10'>${" ".repeat(96 * 1024)}<circle r='2'/></svg>" to SvgRejection.SizeLimit,
        )
        for ((source, reason) in bad) {
            val code = StreamingGfmParserSession().parse(source, true).document.blocks.single() as MarkdownCode
            assertTrue(code.canPreviewSvg(true))
            assertEquals(source, code.text.text)
            var rejection: SvgRejection? = null
            var draws = 0
            assertNull(SvgPreview.prepare(code.text.text, onRejected = { rejection = it }) { draws++ })
            assertEquals(reason, rejection)
            assertEquals(0, draws)
        }
    }

    @Test
    fun nonStandaloneSvgAndNonSvgMarkdownAreNotPromoted() {
        for (source in listOf(
            "<svgx></svgx>",
            "before <svg></svg>",
            "<svg></svg> after",
            "<svg></svg><svg></svg>",
            "<svg>\n<circle r='2'/>",
            "`<svg></svg>`",
            "```xml\n<svg></svg>\n```",
        )) {
            val document = StreamingGfmParserSession().parse(source, true).document
            assertTrue(source, document.blocks.none { it is MarkdownCode && it.canPreviewSvg(true) })
        }
    }
}
