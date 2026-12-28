package io.github.mangi.eta.agent.subagent

import io.github.mangi.eta.data.model.CommanderSettings
import io.github.mangi.eta.data.model.TeamMember
import org.json.JSONArray
import org.json.JSONObject

/** One instance per parent run, shared by all parallel tool calls. */
internal class Commander(val settings: CommanderSettings) {
    private val roster = settings.members.filter { member ->
        member.selected && member.id.isNotBlank() && settings.members.count { it.id == member.id } == 1
    }.associateBy { it.id }
    private val dispatched = java.util.concurrent.atomic.AtomicInteger()
    private val limit = settings.limit.coerceIn(1, 32)

    val canDispatch: Boolean get() = settings.enabled && roster.isNotEmpty()

    fun prompt() = buildString {
        appendLine("协作已开启。主助手可直接使用本轮已授权的工具；委派可选，不改变工具档或审批规则。")
        appendLine("屏幕与后台屏由主助手按正常独占流程操作，不委派给成员，也不改走终端操作界面。")
        appendLine("独立工作可并行委派。每轮最多 $limit 次；派发被拒时，用仍可用的主助手工具继续，不反复派发。")
        appendLine("委派须指定下列 subagent_type，不可续接或覆盖成员模型、工具、角色：")
        roster.values.forEach { appendLine("${it.id} (${it.title}): ${it.instruction}") }
        append(settings.instruction)
    }

    fun dispatch(args: JSONObject): TeamMember? {
        if (!canDispatch || args.keys().asSequence().any { it !in PARAMETERS }) return null
        val member = roster[args.optString("subagent_type")] ?: return null
        return member.takeIf { dispatched.incrementAndGet() <= limit }
    }

    /** Replace only the dispatch schema; never restore tools pruned by the parent policy. */
    fun filter(source: JSONArray): JSONArray {
        val result = JSONArray()
        for (i in 0 until source.length()) {
            val item = source.optJSONObject(i) ?: continue
            if (item.optJSONObject("function")?.optString("name") != AgentSubagentToolCatalog.TOOL_NAME) {
                result.put(item)
                continue
            }
            if (!canDispatch) continue
            val schema = AgentSubagentToolCatalog.schema(emptyList())
            val function = schema.getJSONObject("function").put("description", prompt())
            val params = function.getJSONObject("parameters")
            val props = params.getJSONObject("properties")
            props.keys().asSequence().toList().filterNot { it in PARAMETERS }.forEach { props.remove(it) }
            props.put("subagent_type", JSONObject().put("type", "string").put("enum", JSONArray(roster.keys)))
            params.put("required", JSONArray(PARAMETERS))
            result.put(schema)
        }
        return result
    }

    companion object {
        private val PARAMETERS = setOf("prompt", "description", "subagent_type")
        val extraTools = setOf("write_file", "edit_file", "terminal")

        fun profile(member: TeamMember) = SubagentProfile.EXPLORE.copy(
            name = member.id,
            summary = member.title,
            summaryRes = null,
            roleInstruction = member.instruction,
            explicitTools = (SubagentProfile.READ_ONLY_TOOLS - member.excludedReads) +
                member.extraTools.intersect(extraTools),
        )
    }
}
