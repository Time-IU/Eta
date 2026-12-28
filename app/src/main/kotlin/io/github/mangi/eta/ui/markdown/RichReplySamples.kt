package io.github.mangi.eta.ui.markdown

/** Shared by the built-in sample screen and the release JVM gate. No live data. */
internal object RichReplySamples {
    val kotlinSample = listOf(
        "data class Point(val label: String, val value: Int)",
        "fun total(points: List<Point>): Int {",
        "    // Intentionally long: use this line to test horizontal scrolling and copy without wrapping at the viewport boundary.",
        "    return points.sumOf { point -> point.value }",
        "}",
        "val points = listOf(Point(\"Monday\", 42), Point(\"Tuesday\", 58))",
        "val sum = total(points)",
        "println(\"Total: \$sum\")",
    ).joinToString("\n")

    fun fence(label: String, body: String, closed: Boolean = true) =
        "```$label\n$body" + if (closed) "\n```" else "\n"

    val invalidBodies = mapOf(
        RichReplyCapabilities.choiceFence to """{"version":1,"options":["A"]}""",
        RichReplyCapabilities.videoFence to "http://media.example.org/demo.mp4",
        "eta-gallery" to "[]", "eta-ui" to "{}", "eta-doc" to "# Draft", "eta-task" to "- [ ] Demo",
    )
    val validBodies = mapOf(
        RichReplyCapabilities.choiceFence to RichReplyCapabilities.choiceExample,
        RichReplyCapabilities.videoFence to RichReplyCapabilities.videoExample,
        "eta-gallery" to """{"version":1,"items":[{"kind":"attachment","id":"sample-a","alt":"演示图 A"},{"kind":"attachment","id":"sample-b","alt":"演示图 B"},{"kind":"attachment","id":"sample-c","alt":"演示图 C"},{"kind":"attachment","id":"sample-d","alt":"演示图 D"}]}""",
        "eta-doc" to """{"version":1,"title":"文档演示","content":"# 文档正文"}""",
        "eta-ui" to """{"version":1,"title":"偏好","submitLabel":"确认","fields":[{"id":"nickname","label":"称呼","type":"text","required":true}]}""",
        "eta-task" to """{"version":1,"title":"计划","tasks":[{"id":"review","title":"复核"}]}""",
    )
    val multiSeries = """{"version":1,"type":"line","labels":["A","B"],"series":[{"name":"X","values":[1,2]},{"name":"Y","values":[2,3]}]}"""
    val mermaidBody = "flowchart TD\n    A[开始] --> B{预览已展开？}\n    B -->|是| C[查看图形]\n    B -->|否| D[保留源码]"
    const val brokenChart = "{\"version\":1,}"
    val chartExamples = MarkdownChartType.entries.associateWith(RichReplyCapabilities::chartExample)
    val unclosedChart = fence(RichReplyCapabilities.chartFence, chartExamples.getValue(MarkdownChartType.Line), false)

    val markdown: String by lazy {
        val chart = RichReplyCapabilities.chartFence
        val table = "| Label | Very wide column for horizontal scroll | More content | Another column |\n" +
            "| --- | --- | --- | --- |\n| Demo | " + "Horizontal scroll test. ".repeat(10) + "| ABC | 123 |"
        (listOf("## 图表 · Charts") + chartExamples.values.map { fence(chart, it) } +
            listOf(fence(chart, multiSeries), "## 代码与宽表 · Code and wide table", fence("kotlin", kotlinSample), table,
                "## Mermaid", fence("mermaid", mermaidBody), fence("mermaid", "flowchart TD\n    A --> ["),
                "## 选择、视频、相册、表单、文档和计划 · Cards") + validBodies.map { (name, body) -> fence(name, body) } +
            listOf("## 源码回退 · Source fallback", fence(chart, brokenChart), "### 未闭合围栏 · Unclosed fence", unclosedChart))
            .joinToString("\n\n")
    }
}
