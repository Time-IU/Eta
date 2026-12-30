package io.github.mangi.eta.ui.markdown

import java.io.StringReader
import javax.xml.parsers.SAXParserFactory
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler

private const val SVG_NS = "http://www.w3.org/2000/svg"
private const val XLINK_NS = "http://www.w3.org/1999/xlink"
private val shapes = setOf("path", "rect", "circle", "ellipse", "line", "polyline", "polygon", "text")
private val gradients = setOf("linearGradient", "radialGradient")
private val presentation = setOf(
    "fill", "stroke", "stroke-width", "stroke-linecap", "stroke-linejoin", "stroke-dasharray",
    "opacity", "fill-opacity", "stroke-opacity", "fill-rule", "font-size", "font-weight", "text-anchor",
    "stop-color", "stop-opacity", "color", "font-family", "stroke-dashoffset",
)
private val identifier = Regex("[A-Za-z_][A-Za-z0-9_.-]{0,63}")
private val colorLiteral = Regex("#(?:[0-9a-fA-F]{3,4}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})")
private val numberToken = Regex("""[+-]?(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)(?:[eE][+-]?[0-9]{1,3})?""")
private val separator = Regex("[,\\s]+")
private val transformToken = Regex("(translate|scale|rotate|matrix)\\s*\\(([^()]*)\\)")
private val namedColors = setOf(
    "black", "white", "transparent", "red", "blue", "yellow", "cyan", "magenta", "gray", "grey",
    "green", "lime", "orange", "purple", "pink", "brown", "navy", "teal", "silver", "maroon",
)

internal class SvgNode(val tag: String, val attrs: Map<String, String>) {
    val children = mutableListOf<SvgNode>()
    val text = StringBuilder()
    operator fun get(key: String) = attrs[key]
    val clipPathId: String? get() = this["clip-path"]?.drop(5)?.dropLast(1)
    fun number(key: String, default: Float = 0f) = this[key]?.removeSuffix("px")?.toFloat() ?: default
}

internal enum class SvgRejection { UnsupportedAttribute, MalformedXml, SizeLimit, SafetyPolicy }

private class SvgRejected(val reason: SvgRejection) : IllegalArgumentException()

internal class SafeSvg private constructor(
    val root: SvgNode,
    val ids: Map<String, SvgNode>,
    val viewBox: List<Float>,
) {
    /** Bound both the longest side and total ARGB allocation, independently of input dimensions. */
    fun pixels(hd: Boolean): Pair<Int, Int> {
        val w = viewBox[2]
        val h = viewBox[3]
        val edge = if (hd) 3072f else 1024f
        val area = if (hd) 4_000_000f else 800_000f
        val scale = minOf(edge / max(w, h), sqrt(area / (w * h)))
        return max(1, (w * scale).toInt()) to max(1, (h * scale).toInt())
    }

    /** Serialize only approved nodes. No source interpolation into HTML, even for the optional image viewer. */
    fun xml(): String = buildString {
        fun emit(node: SvgNode) {
            append('<').append(node.tag)
            if (node === root) {
                append(" xmlns=\"").append(SVG_NS).append("\" xmlns:xlink=\"").append(XLINK_NS).append('"')
            }
            for ((name, value) in node.attrs) {
                append(' ').append(if (name == "href") "xlink:href" else name).append("=\"")
                append(value.replace("\"", "&quot;")).append('"')
            }
            append('>').append(node.text)
            node.children.forEach(::emit)
            append("</").append(node.tag).append('>')
        }
        emit(root)
    }

    companion object {
        const val MAX_SOURCE_BYTES = 96 * 1024

        fun parse(source: String, onRejected: (SvgRejection) -> Unit = {}): SafeSvg? = try {
            if (source.length > MAX_SOURCE_BYTES || source.toByteArray().size > MAX_SOURCE_BYTES) {
                throw SvgRejected(SvgRejection.SizeLimit)
            }
            // No DTD, CDATA, entities or processing instructions reach the XML parser. Allow ordinary comments.
            val body = source.trim().removePrefix("\uFEFF")
            val xml = if (body.startsWith("<?xml ")) {
                val end = body.indexOf("?>")
                require(end in 6..128 && body.substring(0, end).matches(xmlHeader))
                body.substring(end + 2)
            } else body
            require('&' !in xml && "<?" !in xml)
            var start = xml.indexOf("<!")
            while (start >= 0) {
                require(xml.startsWith("<!--", start))
                val end = xml.indexOf("-->", start + 4)
                require(end >= 0 && "<!" !in xml.substring(start + 4, end))
                start = xml.indexOf("<!", end + 3)
            }
            val reader = SvgReader()
            SAXParserFactory.newInstance().apply {
                isNamespaceAware = false // check exact qualified names, including namespace declarations
                isValidating = false
            }.newSAXParser().parse(InputSource(StringReader(xml)), reader)
            val root = reader.root
            val box = root["viewBox"]?.let(::svgNumbers) ?: listOf(0f, 0f, root.number("width"), root.number("height"))
            require(box.size == 4 && box[2] in 1f..8192f && box[3] in 1f..8192f)
            require(max(box[2], box[3]) <= 64 * minOf(box[2], box[3]))
            reader.validateReferences()
            SafeSvg(root, reader.ids, box)
        } catch (e: Exception) {
            onRejected(when (e) {
                is SvgRejected -> e.reason
                is SAXParseException -> SvgRejection.MalformedXml
                else -> SvgRejection.SafetyPolicy
            })
            null
        }

        private val xmlHeader = Regex("""<\?xml\s+version=['"]1\.0['"](?:\s+encoding=['"]UTF-8['"])?\s*""", RegexOption.IGNORE_CASE)
    }
}

private fun scalar(value: String): Float {
    require(value.length <= 20 && value.matches(numberToken))
    return value.toFloat().also { require(it in -32768f..32768f) }
}

/** Canonicalize only comma-separated literal RGB(A); never forward a CSS function. */
private fun checkedColor(value: String): String {
    if (value.matches(colorLiteral) || value.lowercase() in namedColors) return value
    val rgba = value.startsWith("rgba(")
    require((rgba || value.startsWith("rgb(")) && value.endsWith(')'))
    val parts = value.substringAfter('(').dropLast(1).split(',').map { it.trim() }
    require(parts.size == if (rgba) 4 else 3)
    return parts.mapIndexed { index, part ->
        val channel = if (index == 3 || part.endsWith('%')) {
            val fraction = svgFraction(part)
            require(fraction in 0f..1f)
            (fraction * 255).roundToInt()
        } else {
            val number = scalar(part)
            require(number in 0f..255f)
            number.roundToInt()
        }
        channel.toString(16).padStart(2, '0')
    }.joinToString("", prefix = "#")
}

internal fun svgNumbers(value: String) = value.trim().split(separator).map(::scalar)

internal fun svgFraction(value: String): Float = if (value.endsWith('%')) scalar(value.dropLast(1)) / 100 else scalar(value)

internal fun svgTransforms(value: String): List<Pair<String, List<Float>>> {
    var at = 0
    val result = mutableListOf<Pair<String, List<Float>>>()
    for (m in transformToken.findAll(value)) {
        require(result.size < 8 && value.substring(at, m.range.first).trim(' ', ',', '\t', '\n').isEmpty())
        val name = m.groupValues[1]
        val v = svgNumbers(m.groupValues[2])
        when (name) {
            "scale" -> require(v.size in 1..2 && v.all { abs(it) in 0.001f..64f })
            "translate" -> require(v.size in 1..2)
            "rotate" -> require(v.size == 1 || v.size == 3)
            "matrix" -> require(v.size == 6 && v.take(4).all { abs(it) <= 64f })
        }
        result += name to v
        at = m.range.last + 1
    }
    require(result.isNotEmpty() && value.substring(at).isBlank())
    return result
}

/** Normalize numeric boundaries for AndroidX PathParser, count implicit segments too. */
private fun checkedPath(value: String): String = buildString {
    var i = 0
    var count = 0
    fun skip() { while (i < value.length && (value[i].isWhitespace() || value[i] == ',')) i++ }
    skip()
    require(value.getOrNull(i)?.uppercaseChar() == 'M')
    while (i < value.length) {
        val cmd = value[i++]
        require(cmd in "MmLlTtHhVvQqSsCcAaZz")
        val arity = when (cmd.uppercaseChar()) {
            'M', 'L', 'T' -> 2
            'H', 'V' -> 1
            'Q', 'S' -> 4
            'C' -> 6
            'A' -> 7
            'Z' -> 0
            else -> error("path")
        }
        append(cmd)
        skip()
        var n = 0
        while (i < value.length && !value[i].isLetter()) {
            val token = requireNotNull(numberToken.matchAt(value, i))
            val x = scalar(token.value)
            if (arity == 7) when (n % 7) {
                0, 1 -> require(x in 0.01f..8192f)
                3, 4 -> require(token.value == "0" || token.value == "1")
            }
            append(' ').append(token.value)
            n++
            i = token.range.last + 1
            skip()
        }
        require(if (arity == 0) n == 0 else n > 0 && n % arity == 0)
        count += if (arity == 0) 1 else n / arity
        require(count <= 1024)
    }
}

private class SvgReader : DefaultHandler() {
    lateinit var root: SvgNode
    val ids = mutableMapOf<String, SvgNode>()
    private val stack = ArrayDeque<SvgNode>()
    private val clipGeometryIds = mutableSetOf<String>()
    private var elements = 0
    private var attributes = 0
    private var paths = 0

    override fun resolveEntity(publicId: String?, systemId: String?): InputSource = throw SAXException()
    override fun processingInstruction(target: String?, data: String?) = throw SAXException()
    override fun error(e: SAXParseException) = throw e
    override fun fatalError(e: SAXParseException) = throw e

    override fun startElement(uri: String?, localName: String?, qName: String, a: Attributes) {
        require(++elements <= 1200 && stack.size < 24 && a.length <= 32)
        attributes += a.length
        require(attributes <= 6000)
        val parent = stack.lastOrNull()?.tag
        when (parent) {
            null -> require(qName == "svg" && !::root.isInitialized)
            "svg", "g", "defs" -> require(
                qName in shapes || qName in gradients || qName in setOf("g", "defs", "use", "title", "desc") ||
                    (parent == "defs" && qName == "clipPath"),
            )
            "clipPath" -> require(qName == "use" && stack.last().children.isEmpty())
            "linearGradient", "radialGradient" -> require(qName == "stop" && stack.last().children.size < 32)
            else -> error("child")
        }
        val attrs = mutableMapOf<String, String>()
        fun put(key: String, raw: String) {
            val v = raw.trim()
            require(v.isNotEmpty() && v.length <= (if (key == "d") 24576 else if (key == "points") 8192 else 512))
            when (key) {
                "xmlns", "xmlns:xlink" -> {
                    require(qName == "svg" && v == if (key == "xmlns") SVG_NS else XLINK_NS)
                    return
                }
                "id" -> require(v.matches(identifier))
                "role", "aria-labelledby", "aria-label", "version" -> return // inert metadata
                "href" -> require(qName == "use" && v.startsWith('#') && v.drop(1).matches(identifier))
                "clip-path" -> require(
                    qName == "g" && v.startsWith("url(#") && v.endsWith(')') && v.drop(5).dropLast(1).matches(identifier),
                )
                "preserveAspectRatio" -> require(qName == "svg" && v in setOf("xMidYMid", "xMidYMid meet"))
                "gradientUnits" -> require(qName in gradients && v in setOf("objectBoundingBox", "userSpaceOnUse"))
                "viewBox" -> require(qName == "svg" && svgNumbers(v).size == 4)
                "transform" -> svgTransforms(v)
                "d" -> {
                    require(qName == "path" && ++paths <= 512)
                    require(attrs.put(key, checkedPath(v)) == null)
                    return
                }
                "points" -> {
                    val nums = svgNumbers(v)
                    require(qName in setOf("polygon", "polyline") && nums.size in 4..1024 && nums.size % 2 == 0)
                }
                "fill", "stroke", "stop-color", "color" -> {
                    val paint = key == "fill" || key == "stroke"
                    val literal = when {
                        paint && v.startsWith("url(#") && v.endsWith(')') && v.drop(5).dropLast(1).matches(identifier) -> v
                        paint && v.equals("currentColor", ignoreCase = true) -> "currentColor"
                        key != "color" && v == "none" -> v
                        else -> checkedColor(v)
                    }
                    require(attrs.put(key, literal) == null)
                    return
                }
                "offset", "opacity", "fill-opacity", "stroke-opacity", "stop-opacity" -> require(svgFraction(v) in 0f..1f)
                "stroke-width" -> require(scalar(v.removeSuffix("px")) in 0f..512f)
                "stroke-dashoffset" -> scalar(v.removeSuffix("px"))
                "stroke-dasharray" -> if (v != "none") {
                    val values = svgNumbers(v)
                    require(values.size in 1..16 && values.all { it >= 0.5f })
                }
                "stroke-linecap" -> require(v in setOf("butt", "round", "square"))
                "stroke-linejoin" -> require(v in setOf("miter", "round", "bevel"))
                "fill-rule" -> require(v == "evenodd" || v == "nonzero")
                "text-anchor" -> require(v in setOf("start", "middle", "end"))
                "font-size" -> require(scalar(v.removeSuffix("px")) in 1f..256f)
                "font-family" -> require(v in setOf("sans-serif", "serif", "monospace", "system-ui"))
                "font-weight" -> require(v in setOf("normal", "bold", "100", "200", "300", "400", "500", "600", "700", "800", "900"))
                "width", "height" -> {
                    // Responsive root dimensions are implicit; parse() still requires a valid viewBox.
                    if (qName == "svg" && v == "100%") return
                    require(scalar(v.removeSuffix("px")) in 0.001f..8192f)
                }
                "rx", "ry" -> require(scalar(v) in 0f..8192f)
                "dx", "dy" -> {
                    require(qName == "text")
                    scalar(v.removeSuffix("px"))
                }
                "x", "y" -> scalar(v.removeSuffix("px"))
                "cx", "cy", "r", "x1", "y1", "x2", "y2" -> if (qName in gradients) {
                    // Check units after all attributes have been read, regardless of XML order.
                    svgFraction(v)
                } else scalar(v.removeSuffix("px"))
                else -> throw SvgRejected(SvgRejection.UnsupportedAttribute)
            }
            require(attrs.put(key, v) == null)
        }
        // Enforce exact raw attributes here, before metadata or empty style can be dropped.
        if (qName == "clipPath") require(a.length == 1 && a.getQName(0) == "id")
        if (parent == "clipPath") require(a.length == 1 && a.getQName(0) in setOf("href", "xlink:href"))
        for (i in 0 until a.length) {
            val key = a.getQName(i)
            val value = a.getValue(i)
            if (key == "style") {
                require(value.length <= 512)
                for (item in value.split(';').filterNot { it.isBlank() }) {
                    val name = item.substringBefore(':').trim()
                    require(name in presentation)
                    put(name, item.substringAfter(':', ""))
                }
            } else put(if (key == "xlink:href") "href" else key, value)
        }
        val node = SvgNode(qName, attrs)
        node["id"]?.let {
            require(ids.put(it, node) == null)
            if (parent == "defs" && qName == "path" && a.length == 2 && attrs.keys == setOf("id", "d")) {
                clipGeometryIds.add(it)
            }
        }
        if (stack.isEmpty()) root = node else stack.last().children.add(node)
        stack.addLast(node)
    }

    override fun characters(ch: CharArray, start: Int, length: Int) {
        val node = stack.lastOrNull() ?: return
        if (node.tag == "text" || node.tag == "title" || node.tag == "desc") {
            require(node.text.length + length <= 1024)
            node.text.append(ch, start, length)
        } else require((start until start + length).all { ch[it].isWhitespace() })
    }

    override fun endElement(uri: String?, localName: String?, qName: String) {
        val n = stack.removeLast()
        when (qName) {
            "use" -> require(n["href"] != null)
            "clipPath" -> require(n.children.size == 1)
            "path" -> require(n["d"] != null)
            "polyline", "polygon" -> require(n["points"] != null)
            "circle" -> require(n.number("r") in 0.001f..8192f)
            "radialGradient" -> require(svgFraction(n["r"] ?: ".5") > 0f)
            "rect" -> require(n.number("width") > 0 && n.number("height") > 0)
            "ellipse" -> require(n.number("rx") > 0 && n.number("ry") > 0)
        }
        if (qName in gradients) {
            val userSpace = n["gradientUnits"] == "userSpaceOnUse"
            for (key in listOf("cx", "cy", "r", "x1", "y1", "x2", "y2")) {
                val coordinate = n[key] ?: continue
                if (userSpace) require(!coordinate.endsWith('%')) else require(svgFraction(coordinate) in 0f..1f)
            }
            if (userSpace) {
                // No viewport-relative percentage defaults for explicit user-space gradients.
                if (qName == "linearGradient") require(n["x2"] != null)
                else require(n["cx"] != null && n["cy"] != null && n.number("r") in 0.001f..8192f)
            }
            val offsets = n.children.map { svgFraction(it["offset"] ?: "0") }
            require(offsets.size >= 2 && offsets.zipWithNext().all { (a, b) -> a <= b })
        }
    }

    /** Count *expanded* work (also unused definitions) and cap composed transform amplification. */
    fun validateReferences() {
        var budget = 240_000
        var nodes = 0
        var visibleShapes = 0
        fun visit(n: SvgNode, depth: Int, scale: Float, visible: Boolean, clipped: Boolean = false) {
            require(depth <= 32 && ++nodes <= 2400)
            budget -= n.attrs.values.sumOf { it.length } + n.text.length
            require(budget >= 0)
            for (paint in listOfNotNull(n["stroke"], n["fill"])) {
                if (paint.startsWith("url(")) require(ids[paint.drop(5).dropLast(1)]?.tag in gradients)
            }
            var factor = scale
            for ((kind, v) in n["transform"]?.let(::svgTransforms).orEmpty()) {
                factor *= when (kind) {
                    "scale" -> v.maxOf { abs(it) }
                    "matrix" -> max(abs(v[0]) + abs(v[2]), abs(v[1]) + abs(v[3]))
                    else -> 1f
                }
                require(factor in 0.001f..64f)
            }
            if (visible && n.tag in shapes) visibleShapes++
            if (n.tag == "clipPath") {
                require(n.children.single()["href"]!!.drop(1) in clipGeometryIds)
            }
            val clip = n.clipPathId
            if (clip != null) {
                require(!clipped) // Also reject cascades reached through ordinary <use> replay.
                val target = requireNotNull(ids[clip])
                require(target.tag == "clipPath")
                // Charge the definition, use and geometry again for each expanded application.
                visit(target, depth + 1, factor, visible = false)
            }
            val insideClip = clipped || clip != null
            n["href"]?.let {
                val target = requireNotNull(ids[it.drop(1)])
                require(target.tag == "g" || target.tag in shapes)
                visit(target, depth + 1, factor, visible, insideClip)
            }
            n.children.forEach {
                visit(it, depth + 1, factor, visible && n.tag != "defs" && n.tag != "clipPath", insideClip)
            }
        }
        visit(root, 1, 1f, true)
        require(visibleShapes in 1..768)
    }
}
