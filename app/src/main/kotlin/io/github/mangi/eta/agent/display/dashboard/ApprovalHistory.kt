package io.github.mangi.eta.agent.display.dashboard

/** Local presentation only; never used to route a reply or authorize an operation. */
internal data class ApprovalHistory(
    val token: String,
    val conversationKey: String,
    val title: String,
    val status: String,
    val placedAt: Long,
    val afterMessageId: String? = null,
) {
    val timelineKey: String get() = "approval-card-$token"
}

internal const val APPROVAL_SUBMITTING = "正在提交，尚未批准执行。"
internal const val APPROVAL_UNCONFIRMED = "未确认送达：请先在原会话核对，不会自动重提。"

internal fun approvalHistoryStatus(status: String): String = when {
    status.startsWith("未确认提交：") || status == APPROVAL_UNCONFIRMED -> APPROVAL_UNCONFIRMED
    status.startsWith("裁决已提交至指定会话") -> "已确认送达原会话。"
    else -> status.replace("卡片保留；", "").replace("卡片保留，", "")
}

/** Only old statuses that prove a submission was attempted are moved into history. */
internal fun legacyApprovalHistoryStatus(status: String): String? = when {
    status == APPROVAL_SUBMITTING -> APPROVAL_UNCONFIRMED
    status.startsWith("未确认提交：") || status.startsWith("裁决消息已投递，但未授予操作许可：") ||
        status.startsWith("未提交：缺少原运行的完整操作证据。") ||
        status.startsWith("未提交：原运行已结束或连接不可用。") -> approvalHistoryStatus(status)
    else -> null
}
