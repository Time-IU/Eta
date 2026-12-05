package io.github.mangi.eta.ui.components.chat

import io.github.mangi.eta.agent.display.dashboard.APPROVAL_SUBMITTING
import io.github.mangi.eta.agent.display.dashboard.APPROVAL_UNCONFIRMED
import io.github.mangi.eta.agent.display.dashboard.ApprovalHistory
import io.github.mangi.eta.agent.display.dashboard.approvalHistoryStatus
import io.github.mangi.eta.agent.display.dashboard.legacyApprovalHistoryStatus
import io.github.mangi.eta.ui.model.AgentMessageUi
import io.github.mangi.eta.ui.model.ThinkingMessageUi
import io.github.mangi.eta.ui.model.UserMessageUi
import org.junit.Assert.*
import org.junit.Test

class ApprovalHistoryTimelineTest {
    private val user = UserMessageUi("user", "问题", createdAt = 100L)
    private val before = ThinkingMessageUi("before", "裁决前", false)
    private val after = ThinkingMessageUi("after", "裁决后", false)
    private val reply = AgentMessageUi("reply", "正文", createdAt = 300L)
    private val selected = ApprovalHistory("t", "conv", "确认", APPROVAL_SUBMITTING, 200L, before.id)

    @Test fun choiceReplacesTailCardWithSameKeyAndNewMessagesAppearAfterIt() {
        val initial = listOf(user, before).toTimelineEntries(breakWorkAfter = setOf(before.id))
        val selectedTimeline = initial.withApprovalHistory(listOf(selected), "conv", false)
        assertEquals(selected.timelineKey, selectedTimeline.last().key)
        val next = listOf(user, before, after, reply).toTimelineEntries(initial, breakWorkAfter = setOf(before.id))
            .withApprovalHistory(listOf(selected), "conv", false)
        assertEquals(listOf("user", "work-before", selected.timelineKey, "work-after", "reply"), next.map { it.key })
        assertEquals(4, next.indexOfFirst { it.containsMessage(reply.id) })
    }

    @Test fun receiptOnlyChangesStatusAndRecreatedTimelineKeepsPosition() {
        val messages = listOf(user, before, after, reply).toTimelineEntries(breakWorkAfter = setOf(before.id))
        val statuses = listOf(APPROVAL_SUBMITTING, approvalHistoryStatus("未确认提交：没有接受 ACK"),
            approvalHistoryStatus("裁决已提交至指定会话与接收运行；未重放任何操作。"))
        val keys = statuses.map { status ->
            val timeline = messages.withApprovalHistory(listOf(selected.copy(status = status)), "conv", false)
            assertEquals(status, (timeline[2] as AgentTimelineEntry.ApprovalResult).record.status)
            timeline.map { it.key }
        }
        assertEquals(1, keys.distinct().size)
        assertEquals(APPROVAL_UNCONFIRMED, statuses[1])
        assertEquals("已确认送达原会话。", statuses[2])
    }

    @Test fun timestampFallbackDoesNotLeakIntoOtherChatsOrUnloadedPage() {
        val legacy = selected.copy(afterMessageId = null)
        val page = listOf(reply).toTimelineEntries()
        assertSame(page, page.withApprovalHistory(listOf(legacy), "other", false))
        assertEquals(page, page.withApprovalHistory(listOf(legacy), "conv", true))
        assertEquals(listOf(legacy.timelineKey, reply.id), page.withApprovalHistory(listOf(legacy), "conv", false).map { it.key })
    }

    @Test fun oldUncertainCardDoesNotBecomeSuccessAndUnansweredCardIsNotMigrated() {
        assertEquals(APPROVAL_UNCONFIRMED, legacyApprovalHistoryStatus(APPROVAL_SUBMITTING))
        assertEquals(APPROVAL_UNCONFIRMED, legacyApprovalHistoryStatus("未确认提交：连接失败。"))
        assertNull(legacyApprovalHistoryStatus(""))
        val noGrant = "裁决消息已投递，但未授予操作许可：画布不同。"
        assertEquals(noGrant, legacyApprovalHistoryStatus(noGrant))
    }
}
