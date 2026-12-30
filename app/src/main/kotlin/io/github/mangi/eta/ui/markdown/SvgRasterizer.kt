package io.github.mangi.eta.ui.markdown

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.graphics.PathParser
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers

// Serialize parsing, software drawing and PNG compression across messages. Never paint untrusted
// paths directly on a hardware canvas, nor allocate a new bitmap during pinch gestures.
internal val svgWorker = Dispatchers.Default.limitedParallelism(1)

internal fun SafeSvg.rasterize(hd: Boolean): Bitmap {
    val (width, height) = pixels(hd)
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    try {
        val canvas = Canvas(bitmap)
        canvas.scale(width / viewBox[2], height / viewBox[3])
        canvas.translate(-viewBox[0], -viewBox[1])
        SvgPainter(this, canvas).draw(root)
        requireVisibleSvgPixels(width, height) { y, row ->
            bitmap.getPixels(row, 0, width, 0, y, width, 1)
        }
        return bitmap
    } catch (failure: Throwable) {
        bitmap.recycle()
        throw failure
    }
}

/** Scan the bounded raster on the worker with one row of scratch space. */
internal fun requireVisibleSvgPixels(width: Int, height: Int, readRow: (Int, IntArray) -> Unit) {
    val row = IntArray(width)
    for (y in 0 until height) {
        readRow(y, row)
        if (row.any { it ushr 24 != 0 }) return
    }
    error("Native SVG raster contains no visible pixels")
}

private class SvgPainter(private val svg: SafeSvg, private val canvas: Canvas) {
    private var dashBudget = 24_000f
    private var pixelBudget = 160_000_000.0
    private val started = System.nanoTime()

    fun draw(node: SvgNode, inherited: Map<String, String> = emptyMap(), parentAlpha: Float = 1f) {
        checkDeadline()
        if (node.tag in setOf("defs", "clipPath", "title", "desc", "linearGradient", "radialGradient")) return
        canvas.save()
        for ((kind, v) in node["transform"]?.let(::svgTransforms).orEmpty()) {
            when (kind) {
                "translate" -> canvas.translate(v[0], v.getOrElse(1) { 0f })
                "rotate" -> if (v.size == 1) canvas.rotate(v[0]) else canvas.rotate(v[0], v[1], v[2])
                "scale" -> canvas.scale(v[0], v.last())
                "matrix" -> canvas.concat(Matrix().apply {
                    setValues(floatArrayOf(v[0], v[2], v[4], v[1], v[3], v[5], 0f, 0f, 1f))
                })
            }
        }
        val clipId = node.clipPathId
        if (clipId != null && !applyClip(clipId)) {
            canvas.restore()
            return
        }
        // Multiply opacity rather than allocating a full-size offscreen layer per nested group.
        val alpha = parentAlpha * svgFraction(node["opacity"] ?: "1")
        val style = inherited + (if (clipId == null) node.attrs else node.attrs - "clip-path")
        when (node.tag) {
            "svg", "g" -> node.children.forEach { draw(it, style, alpha) }
            "use" -> {
                canvas.translate(node.number("x"), node.number("y"))
                draw(svg.ids.getValue(node["href"]!!.drop(1)), style, alpha)
            }
            else -> shape(node, style, alpha)
        }
        canvas.restore()
    }

    @Suppress("DEPRECATION") // Matrix is available on this private software bitmap canvas.
    private fun applyClip(id: String): Boolean {
        checkDeadline()
        val use = svg.ids.getValue(id).children.single()
        val path = svg.ids.getValue(use["href"]!!.drop(1)).toPath(emptyMap())
        val bounds = RectF()
        path.computeBounds(bounds, true)
        chargePixels(deviceBounds(bounds, canvas.matrix))
        // The deadline is cooperative; bound the native call's inputs before entering it.
        checkDeadline()
        val notEmpty = canvas.clipPath(path)
        checkDeadline()
        return notEmpty
    }

    private fun checkDeadline() {
        require(System.nanoTime() - started < 4_000_000_000L)
    }

    private fun deviceBounds(bounds: RectF, matrix: Matrix): RectF = RectF(bounds).apply {
        matrix.mapRect(this)
        require(listOf(left, right, top, bottom).all { abs(it) <= 131072 })
    }

    private fun chargePixels(device: RectF) {
        pixelBudget -= minOf(device.width(), canvas.width.toFloat()).toDouble() * minOf(device.height(), canvas.height.toFloat())
        require(pixelBudget >= 0)
    }

    @Suppress("DEPRECATION") // Matrix is available on this private software bitmap canvas.
    private fun shape(node: SvgNode, style: Map<String, String>, alpha: Float) {
        val path = node.toPath(style)
        val bounds = RectF()
        path.computeBounds(bounds, true)
        if (style["fill-rule"] == "evenodd") path.fillType = Path.FillType.EVEN_ODD
        val matrix = canvas.matrix
        val device = deviceBounds(bounds, matrix)
        for (stroke in listOf(false, true)) {
            val attr = if (stroke) "stroke" else "fill"
            val value = style[attr] ?: if (stroke) "none" else "black"
            if (value == "none" || (!stroke && node.tag == "line")) continue
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            if (stroke) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = style["stroke-width"]?.removeSuffix("px")?.toFloat() ?: 1f
                if (paint.strokeWidth == 0f) continue
                val width = matrix.mapRadius(paint.strokeWidth)
                require(width in 0f..4096f)
                device.inset(-width, -width)
                paint.strokeCap = when (style["stroke-linecap"]) {
                    "round" -> Paint.Cap.ROUND
                    "square" -> Paint.Cap.SQUARE
                    else -> Paint.Cap.BUTT
                }
                paint.strokeJoin = when (style["stroke-linejoin"]) {
                    "round" -> Paint.Join.ROUND
                    "bevel" -> Paint.Join.BEVEL
                    else -> Paint.Join.MITER
                }
                style["stroke-dasharray"]?.takeUnless { it == "none" }?.let {
                    val dash = svgNumbers(it)
                    val measure = PathMeasure(path, false)
                    do {
                        dashBudget -= measure.length / dash.min()
                        require(dashBudget >= 0f)
                    } while (measure.nextContour())
                    val intervals = if (dash.size % 2 == 0) dash else dash + dash
                    val phase = style["stroke-dashoffset"]?.removeSuffix("px")?.toFloat() ?: 0f
                    paint.pathEffect = DashPathEffect(intervals.toFloatArray(), phase)
                }
            }
            chargePixels(device)
            if (value.startsWith("url(")) {
                paint.shader = svg.ids.getValue(value.drop(5).dropLast(1)).gradient(bounds)
            } else paint.color = svgColor(if (value == "currentColor") style["color"] ?: "black" else value)
            paint.alpha = (paint.alpha * alpha * svgFraction(style["$attr-opacity"] ?: "1")).roundToInt()
            canvas.drawPath(path, paint)
        }
    }
}

private fun SvgNode.toPath(style: Map<String, String>): Path {
    if (tag == "path") return requireNotNull(PathParser.createPathFromPathData(this["d"]!!))
    val x = number("x")
    val y = number("y")
    val cx = number("cx")
    val cy = number("cy")
    val rx = number("rx", number("ry"))
    val ry = number("ry", rx)
    val path = Path()
    when (tag) {
        "rect" -> path.addRoundRect(x, y, x + number("width"), y + number("height"), rx, ry, Path.Direction.CW)
        "circle" -> path.addCircle(cx, cy, number("r"), Path.Direction.CW)
        "ellipse" -> path.addOval(cx - rx, cy - ry, cx + rx, cy + ry, Path.Direction.CW)
        "line" -> {
            path.moveTo(number("x1"), number("y1"))
            path.lineTo(number("x2"), number("y2"))
        }
        "polygon", "polyline" -> {
            val points = svgNumbers(this["points"]!!)
            path.moveTo(points[0], points[1])
            for (i in 2 until points.size step 2) path.lineTo(points[i], points[i + 1])
            if (tag == "polygon") path.close()
        }
        "text" -> {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.textSize = style["font-size"]?.removeSuffix("px")?.toFloat() ?: 16f
            val family = when (style["font-family"]) {
                "serif" -> Typeface.SERIF
                "monospace" -> Typeface.MONOSPACE
                else -> Typeface.SANS_SERIF
            }
            val weight = style["font-weight"]
            paint.typeface = Typeface.create(family, if (weight == "bold") 700 else weight?.toIntOrNull() ?: 400, false)
            paint.textAlign = when (style["text-anchor"]) {
                "middle" -> Paint.Align.CENTER
                "end" -> Paint.Align.RIGHT
                else -> Paint.Align.LEFT
            }
            val line = text.toString().trim()
            paint.getTextPath(line, 0, line.length, x + number("dx"), y + number("dy"), path)
        }
        else -> error("shape")
    }
    return path
}

private fun svgColor(value: String): Int = when (val v = value.lowercase()) {
    "transparent", "none" -> Color.TRANSPARENT
    "green" -> 0xff008000.toInt()
    "orange" -> 0xffffa500.toInt()
    "pink" -> 0xffffc0cb.toInt()
    "brown" -> 0xffa52a2a.toInt()
    else -> if (!v.startsWith('#')) Color.parseColor(v) else {
        val digits = v.drop(1)
        val hex = if (digits.length <= 4) digits.map { "$it$it" }.joinToString("") else digits
        // CSS alpha is last, Android alpha is first.
        Color.parseColor("#" + if (hex.length == 8) hex.takeLast(2) + hex.take(6) else hex)
    }
}

private fun SvgNode.gradient(bounds: RectF): Shader {
    val userSpace = this["gradientUnits"] == "userSpaceOnUse"
    require(userSpace || !bounds.isEmpty)
    val colors = children.map {
        val color = svgColor(it["stop-color"] ?: "black")
        val alpha = (Color.alpha(color) * svgFraction(it["stop-opacity"] ?: "1")).roundToInt()
        (color and 0xffffff) or (alpha shl 24)
    }.toIntArray()
    val stops = children.map { svgFraction(it["offset"] ?: "0") }.toFloatArray()
    val shader = if (tag == "linearGradient") {
        LinearGradient(
            svgFraction(this["x1"] ?: "0"), svgFraction(this["y1"] ?: "0"),
            svgFraction(this["x2"] ?: "1"), svgFraction(this["y2"] ?: "0"), colors, stops, Shader.TileMode.CLAMP,
        )
    } else {
        RadialGradient(
            svgFraction(this["cx"] ?: ".5"), svgFraction(this["cy"] ?: ".5"), svgFraction(this["r"] ?: ".5"),
            colors, stops, Shader.TileMode.CLAMP,
        )
    }
    if (!userSpace) shader.setLocalMatrix(Matrix().apply {
        setScale(bounds.width(), bounds.height())
        postTranslate(bounds.left, bounds.top)
    })
    return shader
}
