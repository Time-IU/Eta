package io.github.mangi.eta.ui.markdown

import org.junit.Test

class SafeSvgTest {
    private fun wrap(body: String) = "<svg viewBox='0 0 80 60'>$body</svg>"
    private val circle = "<circle cx='10' cy='10' r='4'/>"

    @Test
    fun canonicalSceneRetainsOnlyLocalReferencesAndPresentation() {
        val xml = """<?xml version="1.0" encoding="UTF-8"?>
            <svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" viewBox="0 0 80 60">
              <!-- ordinary comment -->
              <defs>
                <linearGradient id="ink" x2="100%"><stop offset="0" stop-color="#123"/><stop offset="100%" stop-color="white"/></linearGradient>
                <g id="mark"><path style="fill:url(#ink);stroke:black" d="M0,0L10 10Q2 2 4 5Z"/></g>
              </defs>
              <use xlink:href="#mark" transform="translate(3,5) rotate(30)"/>
              <text x="1" y="20">文</text>
            </svg>"""
        val doc = checkNotNull(SafeSvg.parse(xml))
        val canonical = doc.xml()
        check("style=" !in canonical && "<!--" !in canonical)
        check("xlink:href=\"#mark\"" in canonical && "fill=\"url(#ink)\"" in canonical)
        check(SafeSvg.parse(canonical)?.xml() == canonical)
    }

    @Test
    fun rejectsActiveContentAndResourceAccessEvenInUnusedDefinitions() {
        listOf(
            "<script/>", "<foreignObject/>", "<image href='data:image/png;base64,AA=='/>",
            "<g onload='alert(1)'/>", "<a href='javascript:void(0)'/>", "<animate/>",
            "<style>@import 'https://example.invalid/x';</style>", "<g style='fill:url(file:///x)'/>",
            "<use href='content://provider/x'/>", "<use href='//example.invalid/x'/>",
            "<use xlink:href='file:///x'/>", "<use href='data:image/svg+xml,x'/>",
            "<g xml:base='https://example.invalid/'/>", "<g xmlns='urn:other'/>",
            "<g fill='url(#a) url(https://example.invalid/x)'/>", "<text>&#65;</text>",
            "<text><![CDATA[text]]></text>", "<?xml-stylesheet href='file:///x'?>",
        ).forEach { check(SafeSvg.parse(wrap("$circle<defs>$it</defs>")) == null) { it } }
        check(SafeSvg.parse("<!DOCTYPE svg SYSTEM 'file:///x'>" + wrap(circle)) == null)
        check(SafeSvg.parse("<!DOCTYPE svg [<!ENTITY x 'text'>]>" + wrap("<text>&x;</text>")) == null)
    }

    @Test
    fun rejectsCyclesMissingIdsAndExcessiveExpansion() {
        listOf(
            "<use href='#missing'/>", "<g fill='url(#missing)'/>",
            "<g id='s'><use href='#s'/></g>", "<g id='s'/><g id='s'/>",
            "<g id='a'><use href='#b'/></g><g id='b'><use href='#a'/></g>",
            "<defs><g id='lot'>${circle.repeat(40)}</g></defs>" + "<use href='#lot'/>".repeat(30),
        ).forEach { check(SafeSvg.parse(wrap(circle + it)) == null) }
    }

    @Test
    fun rejectsMalformedOrExpensiveGeometryBeforeDrawing() {
        listOf(
            "<path d='M1 2L3'/>", "<path d='M1 2 A0 0 0 1 0 4 5'/>",
            "<path d='M1 2 L1e99 0'/>", "<path d='M1 2 ${"1 2 ".repeat(1100)}'/>",
            "<g transform='scale(20) scale(20)'/>", "<circle r='NaN'/>",
            "<g stroke-dasharray='0.00001 1'/>", "<g>".repeat(25) + "</g>".repeat(25),
            "<g/>".repeat(1201), "<!--${"汉".repeat(34000)}-->",
        ).forEach { check(SafeSvg.parse(wrap(circle + it)) == null) }
        check(SafeSvg.parse(wrap(circle).dropLast(1)) == null)
        check(SafeSvg.parse(wrap(circle).replace("80 60", "99999 60")) == null)
        check(SafeSvg.parse(wrap(circle).replace("80 60", "0 60")) == null)
    }

    @Test
    fun separatesPreviewAndExportPixelBudgets() {
        for (size in listOf("80 60", "8192 8192", "10 640", "640 10", "1 1")) {
            val doc = checkNotNull(SafeSvg.parse(wrap(circle).replace("80 60", size)))
            val (w, h) = doc.pixels(false)
            val (x, y) = doc.pixels(true)
            check(w in 1..1024 && h in 1..1024 && w * h <= 800_000)
            check(x in w + 1..3072 && y in h + 1..3072 && x * y <= 4_000_000)
        }
    }

    @Test
    fun responsiveRootColorsAndUserSpaceGradientRoundTripWithoutRawCss() {
        val source = """<svg width="100%" height="100%" viewBox="0 0 80 60" preserveAspectRatio="xMidYMid meet">
            <defs><linearGradient id="a" x2="80" gradientUnits="userSpaceOnUse">
                <stop offset="0" stop-color="rgb(255,0,0)"/><stop offset="1" stop-color="#abc8"/>
            </linearGradient></defs>
            <g color="rgba(0,100%,0,0.5)">
                <path style="stroke:url(#a);stroke-dasharray:4 6;stroke-dashoffset:-2px" d="M0 0L20 10"/>
                <text x="2px" dx="3" dy="12" font-family="sans-serif" font-weight="600" fill="currentColor">示例</text>
            </g></svg>"""
        val xml = checkNotNull(SafeSvg.parse(source)).xml()
        check("rgb(" !in xml && "rgba(" !in xml && "style=" !in xml)
        check("#00ff0080" in xml && "#ff0000" in xml && "#abc8" in xml)
        check(SafeSvg.parse(xml)?.xml() == xml)
    }

    @Test
    fun extendedPresentationStillRejectsUnboundedValuesAndResources() {
        listOf(
            "color='url(#x)'", "style='font-family:url(https://example.org)'", "color='rgb(256,0,0)'",
            "fill='rgba(0,0,0,1.1)'", "stroke='rgb(0,0,0) url(#x)'", "stroke-dashoffset='1e99'",
            "color='var(--paint)'", "font-weight='10000'", "gradientUnits='userSpaceOnUse'",
        ).forEach { check(SafeSvg.parse(wrap("<g $it>$circle</g>")) == null) { it } }
        val stops = "<stop offset='0'/><stop offset='1'/>"
        for (attrs in listOf("x2='80'", "x2='32769' gradientUnits='userSpaceOnUse'", "gradientUnits='url(#x)'")) {
            check(SafeSvg.parse(wrap("<linearGradient $attrs>$stops</linearGradient>$circle")) == null)
        }
        check(SafeSvg.parse("<svg width='100%' height='100%'>$circle</svg>") == null)
    }
}
