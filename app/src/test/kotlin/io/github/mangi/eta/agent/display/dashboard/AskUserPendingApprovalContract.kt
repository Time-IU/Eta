package io.github.mangi.eta.agent.display.dashboard

import android.content.Context
import io.github.mangi.eta.agent.runtime.RunControl
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/** Production ask/store/submit entries; framework and lightweight boundary runners share this contract. */
abstract class AskUserPendingApprovalContract {
    protected abstract val context: Context
    private lateinit var conversation: String
    private lateinit var origin: String
    private val requests = CopyOnWriteArrayList<ApprovalDecisionRequest>()
    private val options = listOf(
        PromptOption("implement", "按方案修复"),
        PromptOption("adjust", "先调整方案"),
    )

    @Before fun setupAsk() {
        conversation = "ask-conversation-${UUID.randomUUID()}"
        origin = "ask-origin-${UUID.randomUUID()}"
        AgentConfirmGuard.pendings.value.toList().forEach { AgentConfirmGuard.dismiss(it.token) }
        AgentConfirmGuard.init(context)
        PendingPromptStore.clear()
        RunControl.bindRun(origin, conversation)
        AgentConfirmGuard.installDecisionSubmitter { request ->
            requests += request
            val receiving = "answer-${request.token}"
            RunControl.bindRun(receiving, request.conversation)
            ApprovalDecisionReceipt(request.token, request.conversation, receiving)
        }
    }

    @After fun cleanupAsk() {
        AgentConfirmGuard.installDecisionSubmitter(null)
        AgentConfirmGuard.pendings.value.toList().forEach { AgentConfirmGuard.dismiss(it.token) }
        PendingPromptStore.clear()
        RunControl.state.value.conversationOfRun.keys.toList().forEach { RunControl.clearRun(it, "ask test cleanup") }
    }

    private fun ask(multiple: Boolean = false): PendingApproval {
        val result = JSONObject(AgentConfirmGuard.ask(context, "如何继续？", "请选择", options, multiple, origin))
        assertEquals("AWAITING_USER", result.getString("code"))
        return requireNotNull(AgentConfirmGuard.pendingByToken(result.getString("token")))
    }

    /** Clear volatile state only: the actual PendingPromptStore bytes remain the recovery source. */
    @Suppress("UNCHECKED_CAST")
    private fun recreatePendingState() {
        val field = AgentConfirmGuard::class.java.getDeclaredField("mutablePendings").apply { isAccessible = true }
        (field.get(AgentConfirmGuard) as MutableStateFlow<List<PendingApproval>>).value = emptyList()
        val evidence = AgentConfirmGuard::class.java.getDeclaredField("evidence").apply { isAccessible = true }
        (evidence.get(AgentConfirmGuard) as MutableMap<String, *>).clear()
        AgentConfirmGuard.init(context)
    }

    private fun awaitStatus(token: String): String {
        val until = System.nanoTime() + 5_000_000_000L
        while (System.nanoTime() < until) {
            val status = AgentConfirmGuard.submissionStatus.value[token].orEmpty()
            if (status.isNotEmpty() && !status.startsWith("正在提交")) return status
            Thread.sleep(2)
        }
        return AgentConfirmGuard.submissionStatus.value[token].orEmpty()
    }

    @Test fun endingOriginAloneDoesNotDisableEitherSingleChoice() {
        for (option in options) {
            RunControl.bindRun(origin, conversation)
            val pending = ask()
            RunControl.clearRun(origin, "AWAITING_USER run completed")
            AgentConfirmGuard.choose(context, pending.token, option.id, conversation)
            assertTrue(awaitStatus(pending.token).contains("裁决已提交"))
            assertNull(AgentConfirmGuard.pendingByToken(pending.token))
            assertEquals(origin, requests.last().originatingRun)
            assertEquals(conversation, requests.last().conversation)
            assertTrue(requests.last().text.contains(option.label))
        }
        assertEquals(2, requests.size)
    }

    @Test fun restoredAskAfterOriginEndsCanSubmitToOriginalConversation() {
        val pending = ask()
        RunControl.clearRun(origin, "AWAITING_USER run completed")
        recreatePendingState()
        assertNotNull(AgentConfirmGuard.pendingByToken(pending.token))
        AgentConfirmGuard.choose(context, pending.token, "implement", conversation)
        val status = awaitStatus(pending.token)
        assertTrue(status, status.contains("裁决已提交"))
        assertEquals(1, requests.size)
        assertEquals(origin, requests.single().originatingRun)
        assertEquals(conversation, requests.single().conversation)
        assertNull(AgentConfirmGuard.pendingByToken(pending.token))
        AgentConfirmGuard.choose(context, pending.token, "adjust", conversation)
        assertEquals("a resolved token cannot submit twice", 1, requests.size)
    }

    @Test fun restoredMultiSelectStillRequiresExplicitBatchSubmission() {
        val pending = ask(multiple = true)
        RunControl.clearRun(origin, "ended")
        recreatePendingState()
        assertTrue("store must retain the card's multi-select mode", requireNotNull(AgentConfirmGuard.pendingByToken(pending.token)).allowMultiple)
        AgentConfirmGuard.chooseMany(context, pending.token, options.map { it.id }, conversation)
        assertTrue(awaitStatus(pending.token).contains("裁决已提交"))
        assertEquals(1, requests.size)
        options.forEach { assertTrue(requests.single().text.contains(it.label)) }
    }

    @Test fun expiredVisibleCardReportsWhyItCannotSubmitRatherThanSilentlyIgnoringTap() {
        val pending = ask()
        PendingPromptStore.save(listOf(pending.copy(createdAt = System.currentTimeMillis() - PendingApproval.LIFETIME_MS - 1_000)))
        recreatePendingState()
        // A card can also expire while already displayed; loading filters expired entries.
        @Suppress("UNCHECKED_CAST")
        val flow = AgentConfirmGuard::class.java.getDeclaredField("mutablePendings").apply { isAccessible = true }
            .get(AgentConfirmGuard) as MutableStateFlow<List<PendingApproval>>
        flow.value = listOf(pending.copy(createdAt = System.currentTimeMillis() - PendingApproval.LIFETIME_MS - 1_000))
        AgentConfirmGuard.choose(context, pending.token, "implement", conversation)
        assertTrue(AgentConfirmGuard.submissionStatus.value[pending.token].orEmpty().contains("已过期"))
        assertTrue(AgentConfirmGuard.pendings.value.single().body.contains("已过期"))
        assertTrue(requests.isEmpty())
    }

    @Test fun restoredGuardNeverGainsRuntimeAuthorizationFromPersistedRoutingData() {
        val pending = ask()
        PendingPromptStore.save(listOf(pending.copy(source = PendingApproval.SOURCE_GUARD,
            options = listOf(PromptOption(PromptOptionId.APPROVE, "批准这一步")))))
        recreatePendingState()
        AgentConfirmGuard.choose(context, pending.token, PromptOptionId.APPROVE, conversation)
        assertTrue(awaitStatus(pending.token).contains("缺少原运行的完整操作证据"))
        assertNotNull(AgentConfirmGuard.pendingByToken(pending.token))
        assertTrue(requests.isEmpty())
    }
}
