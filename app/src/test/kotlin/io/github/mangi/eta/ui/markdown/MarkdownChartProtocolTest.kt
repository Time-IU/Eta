package io.github.mangi.eta.ui.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class MarkdownChartProtocolTest {
    @Test
    fun acceptsAllTypesAndKeepsOrderAndExactNumberText() {
        val line = requireNotNull(parseMarkdownChart(
            """{"labels":["一月","二月"],"unit":"kg","title":"A\/B \"test\" \uD83D\uDE80","version":1,"values":[-1.25e+2,0.000],"type":"line"}""",
        ))
        assertEquals(MarkdownChartType.Line, line.type)
        assertEquals("A/B \"test\" 🚀", line.title)
        assertEquals("kg", line.unit)
        assertEquals(listOf("一月", "二月"), line.points.map { it.label })
        assertEquals(listOf(-125.0, 0.0), line.points.map { it.value })
        assertEquals(listOf("-1.25e+2", "0.000"), line.points.map { it.numberText })
        assertEquals(MarkdownChartType.Bar, parseMarkdownChart(payload("bar", "-1e12", "\"y\""))?.type)
        assertEquals(MarkdownChartType.Donut, parseMarkdownChart(payload("donut", "0,1", "\"x\",\"y\""))?.type)
        val multi = requireNotNull(parseMarkdownChart(
            """{"version":1,"type":"line","labels":["Mon","Tue"],"unit":"ms","series":[{"name":"API","values":[12,18]},{"name":"DB","values":[7,5]}]}""",
        ))
        assertEquals(listOf("API", "DB"), multi.series.map { it.name })
        assertEquals(listOf(listOf("12", "18"), listOf("7", "5")), multi.series.map { series -> series.points.map { it.numberText } })
        assertEquals(listOf("Mon", "Tue"), multi.points.map { it.label })
        val groupedBars = requireNotNull(parseMarkdownChart(
            """{"version":1,"type":"bar","labels":["A","B"],"series":[{"name":"2025","values":[-1,2]},{"name":"2026","values":[3,4]}]}""",
        ))
        assertEquals(2, groupedBars.series.size)
    }

    @Test
    fun rejectsMalformedJsonOrAnythingOutsideTheSchema() {
        val good = payload()
        val rejected = listOf(
            """{"version":1,"type":"line","labels":["x","y"],"series":[{"name":"A","values":[1,2]},{"name":"A","values":[3,4]}]}""",
            """{"version":1,"type":"line","labels":["x"],"series":[{"name":"A","values":[1]}]}""",
            """{"version":1,"type":"donut","labels":["x"],"series":[{"name":"A","values":[1]},{"name":"B","values":[2]}]}""",
            """{"version":1,"type":"line","labels":["x","y"],"series":[{"name":"A","values":[1,2]}],"values":[1,2]}""",
            "", "{}", "[]", "[$good]", "$good $good", "$good//comment", "\uFEFF$good", "$good\u00a0",
            good.dropLast(1), good.dropLast(1) + ",}", good.replace("[1]", "[1,]"),
            good.replace("\"version\":1,", ""), good.replace("\"version\":1", "\"version\":2"),
            good.replace("\"version\":1", "\"version\":1.0"), good.replace("\"version\":1", "\"version\":\"1\""),
            good.replace("\"version\":1", "\"version\":1,\"ver\\u0073ion\":1"),
            good.replace("\"bar\"", "\"BAR\""), good.replace("\"bar\"", "\"pie\""),
            good.replace("\"labels\":[\"x\"]", "\"labels\":null"), good.replace("\"labels\":[\"x\"],", ""),
            good.dropLast(1) + ",\"unit\":null}", good.dropLast(1) + ",\"foo\":true}",
        )
        rejected.forEach { assertNull(it, parseMarkdownChart(it)) }
    }

    @Test
    fun enforcesTextNumberBodyAndPointBounds() {
        for (text in listOf("", "  ", "\\n", "\\u0000", "\\u202E", "\\uD83D", "\\uDE80", "\\u１２３４", "x".repeat(65))) {
            assertNull(text, parseMarkdownChart(payload(labels = "\"$text\"")))
        }
        for (token in listOf("NaN", "Infinity", "+1", "01", "1.", ".1", "1e+", "'1'", "\"1\"", "true", "null", "[1]",
            "1e100", "0e-100", "1e-13", "-1000000000000.0000001", "0." + "0".repeat(31))) {
            assertNull(token, parseMarkdownChart(payload(values = token)))
        }
        for ((key, limit) in listOf("title" to 96, "unit" to 24)) {
            val atLimit = payload().dropLast(1) + ",\"$key\":\"${"x".repeat(limit)}\"}"
            assertNotNull(parseMarkdownChart(atLimit))
            assertNull(parseMarkdownChart(atLimit.dropLast(2) + "x\"}"))
        }
        val good = payload(values = "1e-12")
        val atLimit = good.padEnd(16_384)
        assertNotNull(parseMarkdownChart(atLimit))
        assertNull(parseMarkdownChart("$atLimit "))
        assertNull(parseMarkdownChart(payload("line")))
        assertNull(parseMarkdownChart(payload(values = "1,2")))
        assertNull(parseMarkdownChart(payload("donut", "-1,2", "\"a\",\"b\"")))
        assertNull(parseMarkdownChart(payload("donut", "0")))
        assertNull(parseMarkdownChart(payload(values = "", labels = "")))
        for (type in MarkdownChartType.entries) {
            assertNotNull(parseMarkdownChart(points(type.wireName, type.pointLimit)))
            assertNull(parseMarkdownChart(points(type.wireName, type.pointLimit + 1)))
        }
    }

    @Test
    fun lineReadoutKeepsExactNumberAndOptionalUnit() {
        val point = MarkdownChartPoint("周一", 1.2, "1.20e0")
        assertEquals("1.20e0", chartPointValue(point, null))
        assertEquals("1.20e0 ms", chartPointValue(point, "ms"))
    }

    @Test
    fun parsesOnlyRealClosedChartFencesEvenWhenStreamingSynthesizesACloser() {
        val parser = StreamingGfmParserSession()
        val body = payload()
        val unclosed = "```eta-chart\n$body\n"
        for (complete in listOf(false, true)) {
            val fallback = parser.parse(unclosed, isComplete = complete).document.blocks.single() as MarkdownCode
            assertNull(fallback.chart)
            assertEquals(body, fallback.text.text)
        }
        val closed = parser.parse("$unclosed```", isComplete = false).document.blocks.single() as MarkdownCode
        assertNotNull(closed.chart)
        val retracted = parser.parse(unclosed, isComplete = false).document.blocks.single() as MarkdownCode
        assertNull(retracted.chart)
        val tilde = parser.parse("~~~eta-chart\n$body\n~~~", isComplete = true).document.blocks.single() as MarkdownCode
        assertNotNull(tilde.chart)
        for ((info, content) in listOf("eta-chart" to "{}", "ETA-CHART" to body, "eta-chart option" to body)) {
            val code = parser.parse("```$info\n$content\n```", isComplete = true).document.blocks.single() as MarkdownCode
            assertNull(code.chart)
            assertEquals(content, code.text.text)
        }
    }

    private fun points(type: String, count: Int): String =
        payload(type, List(count) { "1" }.joinToString(","), List(count) { "\"x\"" }.joinToString(","))

    private fun payload(type: String = "bar", values: String = "1", labels: String = "\"x\""): String =
        """{"version":1,"type":"$type","labels":[$labels],"values":[$values]}"""
}
