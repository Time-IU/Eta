package io.github.mangi.eta.agent.runtime

import io.github.mangi.eta.agent.tool.ToolExecutionDecision

/** Check the catalog before execution and check again when the concrete route is known. */
internal data class RunCanvasPolicy(val background: Boolean, val guiEnabled: Boolean) {
    fun rejection(
        tool: String,
        physicalRoute: Boolean,
        touchesGui: Boolean,
        mayLaunchForeground: Boolean,
    ): ToolExecutionDecision.Reject? = when {
        !background || tool == "release_gui" -> null
        !guiEnabled && (touchesGui || tool == "virtual_screen" || tool in physicalOnly) -> ToolExecutionDecision.Reject(
            "GUI_DISABLED_IN_SCHEDULED_TASK", "当前定时任务未开启应用界面操作权限，本次未执行",
        )
        tool in physicalOnly ||
            (physicalRoute && tool != "virtual_screen" && (touchesGui || mayLaunchForeground)) ->
            ToolExecutionDecision.Reject(
                "AUTOMATION_FOREGROUND_UNAVAILABLE", "自动任务不能操作主屏；请使用后台画布，或从前台发起",
            )
        else -> null
    }

    private companion object {
        val physicalOnly = setOf("present_to_user", "open_system_panel")
    }
}
