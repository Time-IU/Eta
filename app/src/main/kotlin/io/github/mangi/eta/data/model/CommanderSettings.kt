package io.github.mangi.eta.data.model

import kotlinx.serialization.Serializable

@Serializable
internal data class TeamMember(
    val id: String,
    val title: String,
    val instruction: String,
    val selected: Boolean = true,
    val choice: SubagentProfileDefault = SubagentProfileDefault(),
    val excludedReads: Set<String> = emptySet(),
    val extraTools: Set<String> = emptySet(),
)

@Serializable
internal data class CommanderSettings(
    val enabled: Boolean = false,
    val choice: SubagentProfileDefault = SubagentProfileDefault(),
    val limit: Int = 6,
    val members: List<TeamMember> = defaultMembers(),
    val instruction: String = "",
) {
    fun restoreDefaults(): CommanderSettings {
        val defaults = defaultMembers()
        val defaultIds = setOf("architect", "developer", "tester", "reviewer")
        return copy(members = defaults + members.filter { member ->
            member.id !in defaultIds && !member.isLegacyEvaluator() && defaults.none { it.id == member.id }
        })
    }

    /** Migrates the original five-member preset once while retaining per-member choices and custom members. */
    fun migrateBuiltInDefaults(): CommanderSettings {
        if (members.none { it.id == "evaluator" }) return this
        val defaults = defaultMembers().associateBy { it.id }
        val migrated = members
            .filterNot { it.isLegacyEvaluator() }
            .map { member ->
                val preset = defaults[member.id] ?: return@map member
                preset.copy(
                    selected = member.selected,
                    choice = member.choice,
                    excludedReads = member.excludedReads,
                    extraTools = member.extraTools + preset.extraTools,
                )
            }
        return copy(members = migrated)
    }

    private fun TeamMember.isLegacyEvaluator(): Boolean =
        id == "evaluator" && title == "评估员" && instruction == "逐项对照验收标准和证据，指出缺口并给出结论。"

    companion object {
        fun defaultMembers() = listOf(
            TeamMember("architect", "架构师", "分析现状、接口与依赖，给出分步设计和风险权衡。"),
            TeamMember(
                "developer",
                "开发",
                "按设计实现最小改动，说明变更范围与验证结果。可修改源码并执行必要的构建命令。",
                extraTools = setOf("write_file", "edit_file", "terminal"),
            ),
            TeamMember(
                "tester",
                "测试",
                "设计边界与回归用例，执行测试、日志和验证命令，区分实测结果与未执行项。",
                extraTools = setOf("terminal"),
            ),
            TeamMember("reviewer", "代码审查", "默认只读审查变更，按严重性列出问题、位置、复现条件与修复建议。"),
        )
    }
}
