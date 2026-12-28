package io.github.mangi.eta.ui.markdown

import io.github.mangi.eta.ui.components.ChatHorizontalScrollLock
import java.io.File
import io.github.mangi.eta.ui.markdown.RichReplySamples.fence

fun main(args: Array<String>) {
    val chartFence = RichReplyCapabilities.chartFence
    val parser = StreamingGfmParserSession()
    fun code(source: String, complete: Boolean = true) = parser.parse(source, complete).document.blocks.single() as MarkdownCode
    var passed = 0
    fun verify(name: String, predicate: () -> Boolean) {
        check(predicate()) { name }
        println("PASS $name")
        passed++
    }
    val optionalForm = """{"version":1,"title":"T","submitLabel":"Go","fields":[{"id":"name","label":"Name","type":"text"}]}"""
    verify("omitted required defaults to optional; custom submit text is retained") {
        code(fence("eta-ui", optionalForm)).form?.let {
            !it.fields.single().required && it.submitLabel == "Go" && validateMarkdownFormValues(it, emptyMap()).isEmpty()
        } == true
    }
    verify("an explicit non-boolean required still falls back to source") {
        code(fence("eta-ui", optionalForm.replace("\"type\":\"text\"", "\"type\":\"text\",\"required\":null"))).form == null
    }
    verify("completed form draft is readable without changing the wire values") {
        val form = parseMarkdownForm("""{"version":1,"title":"T","submitLabel":"OK","fields":[{"id":"features","label":"Features","type":"checkbox","options":["A","B"]},{"id":"preview","label":"Preview","type":"boolean"},{"id":"scale","label":"Scale","type":"number"}]}""")!!
        val fields = mapOf("features" to """["A","B"]""", "preview" to "true", "scale" to "120")
        val draft = encodeConfirmedMarkdownForm(form, fields + ("undeclared" to "omit"))!!
        val parsed = org.json.JSONObject(draft).getJSONObject("formValues")
        val merged = mergeConfirmedFormIntoDraft("existing", draft)
        draft.lines().size > 4 && parsed.length() == fields.size &&
            fields.all { (key, value) -> parsed.get(key) == value } &&
            merged == "existing\n\n$draft" && mergeConfirmedFormIntoDraft(merged, draft) == merged
    }
    val chartExamples = RichReplySamples.chartExamples
    for ((type, body) in chartExamples) {
        val block = code(fence(chartFence, body))
        verify("${type.wireName} renders as chart and retains source") { block.chart?.type == type && block.text.text == body }
        val start = fence(chartFence, body).indexOf("演示")
        verify("${type.wireName} source match maps to chart body") {
            block.sourceRuns.projectSearchRange(start until start + 2, body.length).singleOrNull()?.let { body.substring(it) } == "演示"
        }
    }
    val raw = chartExamples.getValue(MarkdownChartType.Line)
    val open = fence(chartFence, raw, false)
    verify("synthetic stream closer does not promote a chart") { code(open, false).let { it.chart == null && it.text.text == raw } }
    verify("real stream closer promotes a chart") { code(open + "```", false).chart?.type == MarkdownChartType.Line }
    verify("final unclosed chart remains source") { code(open).let { it.chart == null && it.text.text == raw } }
    val broken = RichReplySamples.brokenChart
    verify("malformed JSON remains source") { code(fence(chartFence, broken)).let { it.chart == null && it.text.text == broken } }
    val mermaidBody = RichReplySamples.mermaidBody
    val mermaidOpen = fence("mermaid", mermaidBody, false)
    verify("closed Mermaid preserves source and enables preview") {
        code(fence("mermaid", mermaidBody)).let { it.hasMermaidPreview && it.text.text == mermaidBody }
    }
    verify("synthetic and missing Mermaid closers stay source-only") {
        !code(mermaidOpen, false).hasMermaidPreview && !code(mermaidOpen).hasMermaidPreview
    }
    verify("real streaming Mermaid closer enables preview") {
        code(mermaidOpen + "```", false).hasMermaidPreview
    }
    verify("two named series are kept") { code(fence(chartFence, RichReplySamples.multiSeries)).chart?.series?.size == 2 }
    val hasJvmJson = runCatching { Class.forName("org.json.JSONObject").getConstructor(String::class.java).newInstance("{}") }.isSuccess
    check(hasJvmJson) { "Protocol/JVM gate requires working org.json; no checks may be skipped" }
    RichReplySamples.validBodies.forEach { (name, body) ->
        val block = code(fence(name, body))
        val unclosed = code("```$name\n$body\n", false)
        verify("$name requires a genuine close and preserves source") {
            block.hasRealCloser && block.text.text == body && !unclosed.hasRealCloser &&
                unclosed.form == null && unclosed.taskPlan == null &&
                when (name) {
                    RichReplyCapabilities.choiceFence -> parseMarkdownChoice(block.text.text) != null &&
                        parseMarkdownChoice(RichReplySamples.invalidBodies.getValue(name)) == null
                    RichReplyCapabilities.videoFence -> parseMarkdownVideo(block.text.text) != null &&
                        parseMarkdownVideo(RichReplySamples.invalidBodies.getValue(name)) == null
                    "eta-ui" -> block.form != null && code(fence(name, RichReplySamples.invalidBodies.getValue(name))).form == null
                    "eta-task" -> block.taskPlan != null && code(fence(name, RichReplySamples.invalidBodies.getValue(name))).taskPlan == null
                    "eta-gallery" -> parseMarkdownGallery(block.text.text) != null && parseMarkdownGallery(RichReplySamples.invalidBodies.getValue(name)) == null
                    else -> parseMarkdownDoc(block.text.text) != null && parseMarkdownDoc(RichReplySamples.invalidBodies.getValue(name)) == null
                }
        }
    }
    verify("the shared sample page keeps the EOF fallback and both Mermaid fixtures") {
        val blocks = parser.parse(RichReplySamples.markdown, true).document.blocks.filterIsInstance<MarkdownCode>()
        blocks.last().let { !it.hasRealCloser && it.chart == null && it.text.text == raw } &&
            blocks.count { it.hasMermaidPreview } == 2 && blocks.count { it.chart != null } == 4
    }
    val kotlin = code(fence("kotlin", RichReplySamples.kotlinSample))
    verify("eight-line Kotlin fixture highlights without changing copy text") {
        val tokens = tokenizeMarkdownCode(kotlin.text.text, kotlin.language)
        kotlin.text.text == RichReplySamples.kotlinSample && kotlin.text.text.lines().size == 8 &&
            setOf(CodeTokenKind.Keyword, CodeTokenKind.Comment, CodeTokenKind.Number, CodeTokenKind.String).all { kind -> tokens.any { it.kind == kind } }
    }
    verify("prompt example comes from the same registry and requires a receipt") {
        fence(chartFence, raw) in RichReplyCapabilities.modelInstructions &&
            "只有收到对应操作的成功回执" in RichReplyCapabilities.modelInstructions
    }
    val lock = ChatHorizontalScrollLock()
    val region = Any()
    val other = Any()
    verify("reservation release is idempotent and does not clear another owner") {
        lock.acquire(region); lock.acquire(other); lock.release(region); lock.release(region)
        val remainsReserved = lock.active
        lock.release(other)
        remainsReserved && !lock.active
    }
    println("PASS [Protocol/JVM] $passed checks; 0 skipped")
    println("NOT RUN [Android UI] Rendering, touch, hovers/long press, offline WebView and clipboard on device")
    println("NOT RUN [Operation receipts] Model/tool calls or confirmation of real writes")
    args.singleOrNull()?.let { File(it).writeText(RichReplySamples.markdown) }
}
