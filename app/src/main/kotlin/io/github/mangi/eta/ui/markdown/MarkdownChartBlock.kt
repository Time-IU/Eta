package io.github.mangi.eta.ui.markdown

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.chatHorizontalScrollRegion
import java.math.BigDecimal
import java.math.MathContext
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal class ChartGestureOwnership {
    var pointerSequenceOwned by mutableStateOf(false)
        private set

    fun beginPointerSequence() {
        pointerSequenceOwned = true
    }

    fun endPointerSequence() {
        pointerSequenceOwned = false
    }
}

internal val LocalChartGestureOwnership = compositionLocalOf<ChartGestureOwnership?> { null }

@Composable
internal fun MarkdownChartBlock(
    chart: MarkdownChart,
    style: MarkdownStyle,
    copyButton: @Composable () -> Unit,
    sourceControls: @Composable () -> Unit,
) {
    var showData by remember(chart) { mutableStateOf(false) }
    val type = stringResource(when (chart.type) {
        MarkdownChartType.Line -> R.string.markdown_chart_line
        MarkdownChartType.Bar -> R.string.markdown_chart_bar
        MarkdownChartType.Donut -> R.string.markdown_chart_donut
    })
    val accent = MiuixTheme.colorScheme.primary
    Column(
        modifier = Modifier.fillMaxWidth()
            .squircleSurface(color = style.codeBackground, cornerRadius = 12.dp)
            .squircleBorder(width = 0.5.dp, color = style.subtleBorderColor, cornerRadius = 12.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(chart.title ?: type, style = style.body, color = style.strongColor,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
                if (chart.title != null) Text(type, style = style.table, color = style.textColor)
                chart.unit?.let { Text(it, style = style.table, color = style.textColor) }
            }
            copyButton()
        }
        Text(
            text = stringResource(if (showData) R.string.markdown_chart_show_chart else R.string.markdown_chart_show_data),
            modifier = Modifier.clickable(role = Role.Button) { showData = !showData }
                .heightIn(min = 48.dp)
                .padding(horizontal = 8.dp, vertical = 12.dp),
            style = style.table,
            fontWeight = FontWeight.SemiBold,
            color = accent,
        )
        if (showData) {
            ChartDataTable(chart, style)
        } else {
            when (chart.type) {
                MarkdownChartType.Line -> LineChart(chart, style, accent, type)
                MarkdownChartType.Bar -> BarChart(chart, style, accent)
                MarkdownChartType.Donut -> DonutChart(chart, style, type)
            }
        }
        sourceControls()
    }
}

private fun seriesColor(index: Int, style: MarkdownStyle, accent: Color): Color =
    if (index == 0) accent else Color.hsl(index * 137.5f % 360f, 0.68f, if (style.isDark) 0.68f else 0.42f)

@Composable
private fun LineChart(chart: MarkdownChart, style: MarkdownStyle, accent: Color, description: String) {
    val count = chart.points.size
    val gestureOwnership = LocalChartGestureOwnership.current
    val allValues = remember(chart) { chart.series.flatMap { it.points }.map { it.value } }
    val range = remember(chart) {
        val min = allValues.minOrNull()!!
        val max = allValues.maxOrNull()!!
        if (min == max) { val pad = if (min == 0.0) 1.0 else kotlin.math.abs(min) * 0.1; (min - pad)..(max + pad) }
        else min..max
    }
    val inset = 6.dp
    var selected by remember(chart) { mutableStateOf<Int?>(null) }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.height(156.dp).widthIn(max = 96.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Text(chartAxisText(range.endInclusive), style = style.table, color = style.textColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(chartAxisText(range.start), style = style.table, color = style.textColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Canvas(Modifier.weight(1f).height(156.dp).semantics { contentDescription = description }
            .chatHorizontalScrollRegion()
            .pointerInput(chart, gestureOwnership) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    gestureOwnership?.beginPointerSequence()
                    try { do { val event = awaitPointerEvent(PointerEventPass.Initial) } while (event.changes.any { it.pressed }) }
                    finally { gestureOwnership?.endPointerSequence() }
                }
            }
            .pointerInput(chart) {
                fun select(x: Float) { val edge = inset.toPx().coerceAtMost(size.width / 4f); val width = (size.width - 2 * edge).coerceAtLeast(1f); selected = (((x - edge) / width).coerceIn(0f, 1f) * (count - 1)).roundToInt() }
                try { detectDragGesturesAfterLongPress(onDragStart = { select(it.x) }, onDragEnd = { selected = null }, onDragCancel = { selected = null }, onDrag = { change, _ -> select(change.position.x) }) }
                finally { selected = null }
            }) {
            val left = inset.toPx().coerceAtMost(size.width / 4f); val right = size.width - left
            val top = inset.toPx(); val bottom = size.height - top
            fun pointAt(point: MarkdownChartPoint, index: Int): Offset {
                val x = left + (right - left) * index / (count - 1)
                val fraction = ((point.value - range.start) / (range.endInclusive - range.start)).toFloat()
                return Offset(x, bottom - (bottom - top) * fraction)
            }
            for (y in listOf(top, (top + bottom) / 2, bottom)) drawLine(style.ruleColor, Offset(left, y), Offset(right, y), 1.dp.toPx())
            chart.series.forEachIndexed { seriesIndex, series ->
                val path = Path().apply { moveTo(pointAt(series.points.first(), 0).x, pointAt(series.points.first(), 0).y); for (i in 1 until count) { val p = pointAt(series.points[i], i); lineTo(p.x, p.y) } }
                val color = seriesColor(seriesIndex, style, accent)
                drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                selected?.let { i -> val p = pointAt(series.points[i], i); drawCircle(color, 3.dp.toPx(), p) }
            }
            selected?.let { i -> val x = pointAt(chart.points[i], i).x; drawLine(style.textColor, Offset(x, top), Offset(x, bottom), 1.dp.toPx()) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(chart.points.first().label, Modifier.weight(1f), style = style.table, color = style.textColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(chart.points.last().label, Modifier.weight(1f), style = style.table, color = style.textColor, textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (chart.series.size > 1) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        chart.series.forEachIndexed { i, series -> ChartLegend(series.name, seriesColor(i, style, accent), style) }
    }
    if (selected == null) Text(stringResource(R.string.markdown_chart_scrub), style = style.table, color = style.textColor)
    else Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        chart.series.forEachIndexed { i, series ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.size(8.dp).background(seriesColor(i, style, accent), CircleShape))
                Text(stringResource(R.string.markdown_chart_readout, series.name.ifBlank { series.points[selected!!].label }, chartPointValue(series.points[selected!!], chart.unit)), style = style.table, color = style.textColor)
            }
        }
    }
}

@Composable
private fun ChartLegend(name: String, color: Color, style: MarkdownStyle) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Spacer(Modifier.size(9.dp).background(color, CircleShape))
        Text(name, style = style.table, color = style.textColor)
    }
}

internal fun chartPointValue(point: MarkdownChartPoint, unit: String?): String =
    if (unit == null) point.numberText else "${point.numberText} $unit"

private fun chartAxisText(value: Double): String =
    BigDecimal.valueOf(value).round(MathContext(4)).stripTrailingZeros().toString()

@Composable
private fun BarChart(chart: MarkdownChart, style: MarkdownStyle, accent: Color) {
    val min = minOf(0.0, chart.series.flatMap { it.points }.minOf { it.value })
    val max = maxOf(0.0, chart.series.flatMap { it.points }.maxOf { it.value })
    val span = if (min == max) 1.0 else max - min
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        chart.series.forEachIndexed { seriesIndex, series ->
            if (chart.series.size > 1) ChartLegend(series.name, seriesColor(seriesIndex, style, accent), style)
            series.points.forEach { point ->
                ChartPointText(point, style)
                Canvas(Modifier.fillMaxWidth().height(10.dp)) {
                    val zero = ((-min / span) * size.width).toFloat()
                    val endpoint = (((point.value - min) / span) * size.width).toFloat()
                    drawRect(style.ruleColor)
                    drawRect(seriesColor(seriesIndex, style, accent), Offset(minOf(zero, endpoint), 0f), Size(kotlin.math.abs(endpoint - zero), size.height))
                    drawLine(style.textColor, Offset(zero, 0f), Offset(zero, size.height), 1.dp.toPx())
                }
            }
        }
    }
}

@Composable
private fun DonutChart(chart: MarkdownChart, style: MarkdownStyle, description: String) {
    val colors = remember(chart, style.isDark) {
        chart.points.indices.map { Color.hsl(it * 137.5f % 360f, 0.65f, if (style.isDark) 0.64f else 0.39f) }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(148.dp).semantics { contentDescription = description }) {
            val thickness = 24.dp.toPx().coerceAtMost(size.minDimension / 3)
            val diameter = size.minDimension - thickness
            val total = chart.points.sumOf { it.value }
            var running = 0.0
            var start = 0f
            chart.points.forEachIndexed { i, point ->
                running += point.value
                val end = (360 * running / total).toFloat()
                if (end > start) drawArc(colors[i], start - 90f, end - start, false,
                    topLeft = Offset((size.width - diameter) / 2, (size.height - diameter) / 2),
                    size = Size(diameter, diameter), style = Stroke(thickness))
                start = end
            }
        }
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            chart.points.forEachIndexed { i, point -> ChartPointText(point, style, colors[i]) }
        }
    }
}

@Composable
private fun ChartPointText(point: MarkdownChartPoint, style: MarkdownStyle, swatch: Color? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        if (swatch != null) Spacer(Modifier.size(10.dp).background(swatch, CircleShape))
        Text(point.label, modifier = Modifier.weight(1.25f), style = style.table, color = style.textColor)
        Text(point.numberText, modifier = Modifier.weight(1f), style = style.table, color = style.textColor,
            textAlign = TextAlign.End)
    }
}

@Composable
private fun ChartDataTable(chart: MarkdownChart, style: MarkdownStyle) {
    val label = stringResource(R.string.markdown_chart_label)
    val value = if (chart.unit == null) stringResource(R.string.markdown_chart_value)
        else stringResource(R.string.markdown_chart_value_with_unit, chart.unit)
    Column(Modifier.fillMaxWidth().semantics { collectionInfo = CollectionInfo(chart.points.size + 1, chart.series.size + 1) }) {
        Row(Modifier.fillMaxWidth().background(style.tableHeaderBackground).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, Modifier.weight(1f).semantics { heading() }, style = style.table, color = style.textColor)
            chart.series.forEachIndexed { i, series -> Text(series.name.ifBlank { value }, Modifier.weight(1f).semantics { heading() }, style = style.table, color = seriesColor(i, style, MiuixTheme.colorScheme.primary), textAlign = TextAlign.End) }
        }
        chart.points.indices.forEach { row ->
            Spacer(Modifier.fillMaxWidth().height(0.5.dp).background(style.subtleBorderColor))
            Row(Modifier.fillMaxWidth().padding(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(chart.points[row].label, Modifier.weight(1f), style = style.table, color = style.textColor)
                chart.series.forEachIndexed { i, series -> Text(series.points[row].numberText, Modifier.weight(1f), style = style.table, color = style.textColor, textAlign = TextAlign.End) }
            }
        }
    }
}

@Composable
private fun ChartTableRow(row: Int, label: String, value: String, style: MarkdownStyle) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .then(if (row == 0) Modifier.background(style.tableHeaderBackground) else Modifier)
            .padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(label, modifier = Modifier.weight(1.25f).semantics {
            collectionItemInfo = CollectionItemInfo(row, 1, 0, 1)
            if (row == 0) heading()
        }, style = style.table, color = style.textColor)
        Text(value, modifier = Modifier.weight(1f).semantics {
            collectionItemInfo = CollectionItemInfo(row, 1, 1, 1)
            if (row == 0) heading()
        }, style = style.table, color = style.textColor, textAlign = TextAlign.End)
    }
}
