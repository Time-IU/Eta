package io.github.mangi.eta.ui.markdown

import java.math.BigDecimal

internal enum class MarkdownChartType(val wireName: String, val minPoints: Int, val pointLimit: Int) {
    Line("line", 2, 120), Bar("bar", 1, 32), Donut("donut", 1, 12),
}

internal data class MarkdownChartPoint(val label: String, val value: Double, val numberText: String)
internal data class MarkdownChartSeries(val name: String, val points: List<MarkdownChartPoint>)
internal data class MarkdownChart(
    val type: MarkdownChartType,
    val title: String?,
    val unit: String?,
    val series: List<MarkdownChartSeries>,
) {
    // Kept as a convenience for v1 single-series consumers (notably donut charts).
    val points: List<MarkdownChartPoint> get() = series.first().points
}

/** Strict, bounded JSON reader for the backward-compatible v1 and named multi-series forms. */
internal fun parseMarkdownChart(source: String): MarkdownChart? {
    if (source.length > 16_384) return null
    return try { ChartJsonReader(source).readChart() } catch (_: InvalidChartJson) { null }
}

private class InvalidChartJson : RuntimeException(null, null, false, false)
private val chartNumber = Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")
private val chartMaxMagnitude = BigDecimal("1e12")
private val chartMinMagnitude = BigDecimal("1e-12")
private data class RawSeries(val name: String, val values: List<Pair<Double, String>>)

private class ChartJsonReader(private val source: String) {
    private var index = 0

    fun readChart(): MarkdownChart {
        expect('{')
        val seen = HashSet<String>()
        var type: MarkdownChartType? = null
        var title: String? = null
        var unit: String? = null
        var labels: List<String>? = null
        var values: List<Pair<Double, String>>? = null
        var series: List<RawSeries>? = null
        do {
            val key = readString(16)
            if (!seen.add(key)) invalid()
            expect(':')
            when (key) {
                "version" -> if (numberToken() != "1") invalid()
                "type" -> {
                    val wireName = readString(5)
                    type = MarkdownChartType.entries.firstOrNull { it.wireName == wireName } ?: invalid()
                }
                "title" -> title = readString(96)
                "unit" -> unit = readString(24)
                "labels" -> labels = readStringArray(MarkdownChartType.Line.pointLimit)
                "values" -> values = readNumberArray(MarkdownChartType.Line.pointLimit)
                "series" -> series = readSeriesArray()
                else -> invalid()
            }
        } while (take(','))
        expect('}')
        skipSpace()
        if (index != source.length || "version" !in seen) invalid()
        val chartType = type ?: invalid()
        val chartLabels = labels ?: invalid()
        if (chartLabels.size !in chartType.minPoints..chartType.pointLimit) invalid()
        val rawSeries = when {
            series != null && values == null -> series
            series == null && values != null -> listOf(RawSeries("", values))
            else -> invalid()
        }
        if (rawSeries.isEmpty() || rawSeries.size > MAX_SERIES) invalid()
        if (chartType == MarkdownChartType.Donut && rawSeries.size != 1) invalid()
        if (rawSeries.any { it.values.size != chartLabels.size }) invalid()
        val names = rawSeries.map { it.name }
        if (names.any { it.isBlank() } && rawSeries.size > 1) invalid()
        if (names.filter { it.isNotEmpty() }.distinct().size != names.count { it.isNotEmpty() }) invalid()
        val parsed = rawSeries.map { raw ->
            val points = chartLabels.mapIndexed { i, label ->
                val (value, token) = raw.values[i]
                MarkdownChartPoint(label, value, token)
            }
            if (chartType == MarkdownChartType.Donut &&
                (points.any { it.value < 0 } || points.none { it.value > 0 })
            ) invalid()
            MarkdownChartSeries(raw.name, points)
        }
        return MarkdownChart(chartType, title, unit, parsed)
    }

    private fun readSeriesArray(): List<RawSeries> {
        expect('[')
        val result = ArrayList<RawSeries>()
        if (take(']')) return result
        do {
            if (result.size == MAX_SERIES) invalid()
            expect('{')
            var name: String? = null
            var values: List<Pair<Double, String>>? = null
            val keys = HashSet<String>()
            do {
                val key = readString(8)
                if (!keys.add(key)) invalid()
                expect(':')
                when (key) {
                    "name" -> name = readString(48)
                    "values" -> values = readNumberArray(MarkdownChartType.Line.pointLimit)
                    else -> invalid()
                }
            } while (take(','))
            expect('}')
            result += RawSeries(name ?: invalid(), values ?: invalid())
        } while (take(','))
        expect(']')
        return result
    }

    private fun readStringArray(limit: Int) = readArray(limit) { readString(64) }
    private fun readNumberArray(limit: Int) = readArray(limit) { readValue() }
    private fun <T> readArray(limit: Int, item: () -> T): List<T> {
        expect('[')
        val result = ArrayList<T>()
        if (take(']')) return result
        do {
            if (result.size == limit) invalid()
            result += item()
        } while (take(','))
        expect(']')
        return result
    }

    private fun readValue(): Pair<Double, String> {
        val token = numberToken()
        val exponent = token.indexOfAny(charArrayOf('e', 'E'))
        if (exponent >= 0 && (token.substring(exponent + 1).toIntOrNull() ?: invalid()) !in -99..99) invalid()
        val decimal = token.toBigDecimalOrNull() ?: invalid()
        val magnitude = decimal.abs()
        if (magnitude > chartMaxMagnitude || (decimal.signum() != 0 && magnitude < chartMinMagnitude)) invalid()
        return (if (decimal.signum() == 0) 0.0 else decimal.toDouble()) to token
    }

    private fun readString(limit: Int): String {
        expect('"')
        val text = StringBuilder()
        while (true) {
            val raw = source.getOrNull(index++) ?: invalid()
            if (raw == '"') break
            val decoded = if (raw == '\\') when (val escape = source.getOrNull(index++)) {
                '"', '\\', '/' -> escape
                'u' -> readHexChar()
                else -> invalid()
            } else raw
            if (decoded in '\u0000'..'\u001f' || decoded in '\u007f'..'\u009f' ||
                decoded in '\u2028'..'\u202e' || decoded in '\u2066'..'\u2069' || text.length == limit) invalid()
            text.append(decoded)
        }
        val result = text.toString()
        if (result.isBlank()) invalid()
        var i = 0
        while (i < result.length) {
            val ch = result[i++]
            if (ch.isHighSurrogate()) { if (result.getOrNull(i++)?.isLowSurrogate() != true) invalid() }
            else if (ch.isLowSurrogate()) invalid()
        }
        return result
    }

    private fun readHexChar(): Char {
        var value = 0
        repeat(4) {
            val ch = source.getOrNull(index++) ?: invalid()
            val digit = when (ch) { in '0'..'9' -> ch - '0'; in 'a'..'f' -> ch - 'a' + 10; in 'A'..'F' -> ch - 'A' + 10; else -> invalid() }
            value = value * 16 + digit
        }
        return value.toChar()
    }
    private fun numberToken(): String {
        skipSpace(); val start = index
        while (index < source.length && (source[index] in '0'..'9' || source[index] in "-+.eE")) {
            if (++index - start > 32) invalid()
        }
        return source.substring(start, index).also { if (!chartNumber.matches(it)) invalid() }
    }
    private fun expect(ch: Char) { if (!take(ch)) invalid() }
    private fun take(ch: Char): Boolean { skipSpace(); if (source.getOrNull(index) != ch) return false; index++; return true }
    private fun skipSpace() { while (index < source.length && source[index] in " \t\r\n") index++ }
    private fun invalid(): Nothing = throw InvalidChartJson()
    companion object { private const val MAX_SERIES = 8 }
}
