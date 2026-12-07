package io.github.mangi.eta.ui.markdown

import io.github.mangi.eta.data.model.ScheduledTaskRun
import io.github.mangi.eta.data.model.ScheduledTaskRunStatus

/** Exact scheduled task and execution IDs, supplied by the app, never by a fence. */
internal data class ScheduledMarkdownRunRef(val scheduledTaskId: String, val runId: String)

internal data class ChatTaskFenceKey(val conversationId: String, val assistantMessageId: String, val fenceOffset: Int)

/** The matching plan and key must be recorded by the app when creating the binding. */
internal data class ChatTaskRunBindings(
    val fence: ChatTaskFenceKey,
    val plan: MarkdownTaskPlan,
    val runByPlanTask: Map<String, ScheduledMarkdownRunRef>,
)

/** Only domain rows from ScheduledTaskRepository may be passed as [runs]. */
internal fun projectScheduledMarkdownTaskReceipts(
    fence: ChatTaskFenceKey,
    plan: MarkdownTaskPlan,
    bindings: ChatTaskRunBindings?,
    runs: List<ScheduledTaskRun>,
): TrustedMarkdownTaskSnapshot? {
    if (bindings?.fence != fence || bindings.plan != plan) return null
    val receipts = plan.tasks.mapNotNull { task ->
        val ref = bindings.runByPlanTask[task.id] ?: return@mapNotNull null
        // One real execution is not evidence for multiple items in the display plan.
        if (ref.runId.isBlank() || ref.scheduledTaskId.isBlank() ||
            bindings.runByPlanTask.values.count { it.runId == ref.runId } != 1
        ) return@mapNotNull null
        val run = runs.singleOrNull { it.id == ref.runId && it.taskId == ref.scheduledTaskId }
            ?: return@mapNotNull null
        val status = when (run.status) {
            ScheduledTaskRunStatus.RUNNING -> MarkdownTaskStatus.Running
            ScheduledTaskRunStatus.DELIVERED, ScheduledTaskRunStatus.NO_CHANGE -> MarkdownTaskStatus.Succeeded
            ScheduledTaskRunStatus.FAILED, ScheduledTaskRunStatus.TIMEOUT -> MarkdownTaskStatus.Failed
            ScheduledTaskRunStatus.CANCELLED -> MarkdownTaskStatus.Cancelled
            ScheduledTaskRunStatus.SKIPPED -> return@mapNotNull null
        }
        MarkdownTaskReceipt(task.id, status)
    }
    return receipts.takeIf { it.isNotEmpty() }?.let {
        TrustedMarkdownTaskSnapshot(MarkdownTaskReceiptSource.PersistedReceipt, it)
    }
}
