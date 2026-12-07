package io.github.mangi.eta.ui.markdown

/** The renderer and both model prompting paths use this same fence capability registry. */
internal object RichReplyCapabilities {
    const val chartFence = "eta-chart"
    const val mermaidFence = "mermaid"
    const val galleryFence = "eta-gallery"
    const val formFence = "eta-ui"
    const val docFence = "eta-doc"
    const val taskFence = "eta-task"
    const val chartVersion = 1

    enum class Syntax(vararg val aliases: String) {
        Kotlin("kotlin", "kt", "kts"), Java("java"),
        JavaScript("javascript", "js", "jsx", "mjs", "cjs"),
        TypeScript("typescript", "ts", "tsx"), Python("python", "py", "python3"),
        Shell("sh", "bash", "shell", "zsh"), Json("json"),
    }

    private val syntaxByLabel = Syntax.entries.flatMap { syntax -> syntax.aliases.map { it to syntax } }.toMap()
    fun syntaxForLabel(label: String): Syntax? = syntaxByLabel[label.lowercase()]

    fun readChart(info: String?, hasRealCloser: Boolean, body: String): MarkdownChart? =
        if (info == chartFence && hasRealCloser) parseMarkdownChart(body) else null

    fun chartExample(type: MarkdownChartType): String {
        val (title, unit, labels, values) = when (type) {
            MarkdownChartType.Line -> listOf("演示：首字延迟", "ms", "\"周一\",\"周二\",\"周三\"", "120,145,132")
            MarkdownChartType.Bar -> listOf("演示：每日用量", "kWh", "\"甲\",\"乙\",\"丙\"", "1.2,2.8,2.4")
            MarkdownChartType.Donut -> listOf("演示：构成", "%", "\"甲\",\"乙\",\"丙\"", "35,40,25")
        }
        return """{"version":$chartVersion,"type":"${type.wireName}","title":"$title","unit":"$unit","labels":[$labels],"values":[$values]}"""
    }

    val modelInstructions: String by lazy {
        val limits = MarkdownChartType.entries.joinToString("、") {
            "${it.wireName}（${it.minPoints}–${it.pointLimit} 点）"
        }
        """
        客户端富回复能力：支持普通 Markdown、原生图表及代码语法着色。可高亮语言：${Syntax.entries.joinToString("、") { it.aliases.first() }}；代码围栏不是可执行控件。
        仅在用户需要图表或真实数据适合呈现时，用独立且实际闭合的 $chartFence 围栏；这不是工具调用。示例：
        ```$chartFence
        ${chartExample(MarkdownChartType.Line)}
        ```
        图表类型：$limits。donut 数值非负且至少一项为正。同图只用一种单位；单序列用 values；line/bar 多序列改用 series（不同时提供 values），每项形如 {"name":"组 A","values":[12,15,14]}。全部 values 必须与 labels 等长且为 JSON 数字。title 和 unit 可省略。不适合画图就用表格或文字；不要填补缺失值；演示数据必须标明。
        用户需要流程或时序图时，可用独立且实际闭合的 $mermaidFence 围栏，客户端可离线预览、全屏缩放并复制源码。使用简洁的 flowchart 或 sequenceDiagram，不使用外链、HTML、点击指令或自定义配置。
        已完成的助手回复可使用下列独立、实际闭合的版本 1 JSON 围栏；不适用时用普通 Markdown：
        - $galleryFence：{"version":1,"items":[{"kind":"https","url":"https://images.example.org/photo.jpg","alt":"说明"}]}。只使用已有的真实公开图片地址，用户点按才加载；不要编造附件 ID。
        - $formFence：{"version":1,"title":"偏好","submitLabel":"确认","fields":[{"id":"nickname","label":"称呼","type":"text","required":true}]}。确认只回填草稿，用户另按发送；不可在围栏内指定工具、命令或端点。required 可省略，省略时视为非必填。字段支持 text、textarea、number、choice、segmented、select、boolean、switch、checkbox、slider。单选及多选用 options 字符串数组；number 可使用 min/max/step/unit；slider 必须包含 min/max，step 必须整除范围（共 1–1000 个间隔；省略时分 100 个间隔）。例：{"id":"contextK","label":"上下文长度","type":"slider","required":true,"min":4,"max":128,"step":1,"unit":"K","default":32}。
        - $docFence：{"version":1,"title":"文档","content":"# 文档正文"}。用户可编辑、显式保存本地副本或导出 Markdown；不更改聊天历史。
        - $taskFence：{"version":1,"title":"计划","tasks":[{"id":"review","title":"复核"}]}。仅为计划；不要填状态或声称已执行。
        静态计划和真实工具状态必须分开。只有收到对应操作的成功回执，才说任务已完成、表单已提交或配置已保存。工具不可用、失败或结果未确认时，如实说明；部分巡检成功不等于任务清单已更新。
        """.trimIndent()
    }
}
