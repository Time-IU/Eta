package io.github.mangi.eta.agent.runtime

import io.github.mangi.eta.core.EtaTrace
import io.github.mangi.eta.agent.model.AgentContextSnapshot
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.AgentToolBatchRecovery
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import io.github.mangi.eta.agent.runtime.archive.replayProjection
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire

/**
 * 一次 Runtime run 的控制权和唯一终态。
 *
 * Service 替换、用户取消和正常完成都必须经过此对象，避免旧 run 向新 reply channel 发消息，
 * 也避免同一 run 发送两个最终结果。
 */
internal class AgentRuntimeSession(
    val runId: String,
    val controller: AgentRunController = AgentRunController(),
    eventSink: ((AgentEvent) -> Unit)? = null,
    resultSink: ((AgentRuntimeWire.RunResult) -> Unit)? = null,
    private val operation: String = AgentRuntimeWire.OP_CHAT,
    private val beforeTerminalPublish: (AgentRuntimeWire.RunResult) -> Unit = {},
    /** 这次 run 属于哪条对话；系统入口/子智能体可能为空，结束通知就退回 runId。 */
    val conversationKey: String = "",
    private val auditLog: (String, String) -> Unit = EtaTrace::log,
) {
    val virtualUiRouted = java.util.concurrent.atomic.AtomicBoolean(false)
    val mainScreenFallbackApproved = java.util.concurrent.atomic.AtomicBoolean(false)
    private enum class State {
        RUNNING,
        COMMITTING,
        TERMINAL,
    }

    private val lock = ReentrantLock()
    private var latestTranscript: List<AgentModelClient.ConversationMessage> = emptyList()
    val transcript: List<AgentModelClient.ConversationMessage>
        get() = lock.withLock { latestTranscript }

    fun updateTranscript(messages: List<AgentModelClient.ConversationMessage>) = lock.withLock {
        if (state == State.RUNNING) latestTranscript = messages
    }

    private var latestContext: AgentContextSnapshot? = null
    val contextSnapshot: AgentContextSnapshot?
        get() = lock.withLock { latestContext }

    fun updateContext(snapshot: AgentContextSnapshot) = lock.withLock {
        if (state == State.RUNNING) latestContext = snapshot
    }
    private var state = State.RUNNING
    private val replayEvents = mutableListOf<AgentEvent>()
    private val subscribers = mutableListOf<Subscriber>()

    private data class Subscriber(
        val eventSink: (AgentEvent) -> Unit,
        val resultSink: (AgentRuntimeWire.RunResult) -> Unit,
        val kind: SubscriberKind = SubscriberKind.RUN,
        /** 界面重连后由最新订阅者接管事件；旧订阅者只保留结果回执，避免同一增量投递多遍。 */
        var receivingEvents: Boolean = true,
    )

    /** 订阅来源：run 是本次执行的发起方，attach 是界面重连。 */
    private enum class SubscriberKind { RUN, ATTACH }

    init {
        // Constructed only for a newly admitted run, not attach/replay or notification updates.
        traceLifecycle("run.start")
        if (eventSink != null || resultSink != null) {
            subscribers += Subscriber(
                eventSink = eventSink ?: {},
                resultSink = resultSink ?: {},
            )
        }
    }

    val isTerminal: Boolean
        get() = lock.withLock { state == State.TERMINAL }

    val isCommitting: Boolean
        get() = lock.withLock { state == State.COMMITTING }

    fun emit(event: AgentEvent): Boolean =
        lock.withLock {
            if (state != State.RUNNING) return false
            recordForReplay(event)
            subscribers.forEach { subscriber ->
                if (subscriber.receivingEvents) subscriber.eventSink(event)
            }
            true
        }

    /**
     * Activity 被移出任务栈后 Runtime 仍可能继续执行。安全历史回放、完成确认和实时订阅
     * 共用同一把锁，保证客户端收到确认前的事件都是历史，新增事件与终态不会越过边界。
     */
    fun attach(
        eventSink: (AgentEvent) -> Unit,
        resultSink: (AgentRuntimeWire.RunResult) -> Unit,
        onReplayComplete: () -> Unit = {},
    ): Boolean = lock.withLock {
        if (state == State.TERMINAL) return false
        // 界面重连时旧的 attach 订阅者对应的界面已经销毁，留着只会把同一事件投递多遍。
        subscribers.removeAll { it.kind == SubscriberKind.ATTACH }
        subscribers.forEach { it.receivingEvents = false }
        replayEvents.forEach { event ->
            // 这是完整安全快照，不是对旧 UI 的追加：Client.AttachDelivery 在 ACK 前收集，
            // AgentAppState.restoreRunEvents 会 resetForReplay 后一次重建当前 run。
            // 文本/思考增量必须保留；仅 replayProjection 排除私有工具参数增量。
            // 旧订阅停收后续事件与这里是否回放历史是两个独立契约。
            eventSink(event)
        }
        onReplayComplete()
        subscribers += Subscriber(eventSink, resultSink, SubscriberKind.ATTACH)
        true
    }

    fun steer(text: String): Boolean =
        lock.withLock {
            if (state != State.RUNNING || operation != AgentRuntimeWire.OP_CHAT) return false
            controller.steer(text)
        }

    fun <T : AgentEvent> steer(
        text: String,
        eventFactory: () -> T,
    ): T? =
        lock.withLock {
            if (state != State.RUNNING || operation != AgentRuntimeWire.OP_CHAT || !controller.steer(text)) return null
            eventFactory().also { event ->
                recordForReplay(event)
                subscribers.forEach { subscriber ->
                    if (subscriber.receivingEvents) subscriber.eventSink(event)
                }
            }
        }

    private fun recordForReplay(event: AgentEvent) {
        val projected = event.replayProjection() ?: return
        if (projected is AgentEvent.SubagentProgress) {
            val existingIndex = replayEvents.indexOfLast {
                it is AgentEvent.SubagentProgress &&
                    it.round == projected.round &&
                    it.toolCallId == projected.toolCallId
            }
            if (existingIndex >= 0) {
                replayEvents[existingIndex] = projected
            } else {
                replayEvents += projected
            }
            return
        }
        if (projected !is AgentEvent.AssistantBlockDelta) {
            replayEvents += projected
            return
        }
        val previous = replayEvents.lastOrNull() as? AgentEvent.AssistantBlockDelta
        if (
            previous != null &&
            previous.round == projected.round &&
            previous.kind == projected.kind &&
            previous.index == projected.index
        ) {
            replayEvents[replayEvents.lastIndex] = previous.copy(
                deltaChars = previous.deltaChars + projected.deltaChars,
                delta = previous.delta + projected.delta,
            )
        } else {
            replayEvents += projected
        }
    }

    /**
     * 先原子竞争 COMMITTING，再完成提交前副作用和结果发布。取消与替换不能越过提交胜者，
     * 因而不会出现“客户端收到取消、outbox 却留下成功结果”的分裂状态；耗时 I/O 也不持有锁。
     * [beforePublish] 必须自行吸收非致命持久化异常（仅告警，不改变执行成功）。
     * 未吸收的致命提交异常优先归为失败；否则获权时已取消归为取消。
     * 宿主、订阅者与审计共用同一终态，保留原结果内容／诊断供排障，不能据此再视为成功。
     */
    fun complete(
        result: AgentRuntimeWire.RunResult,
        cancelled: Boolean = false,
        beforePublish: () -> Unit = {},
    ): Boolean {
        val wasCancelled = lock.withLock {
            if (state != State.RUNNING) return false
            require(result.runId == runId) { "Result runId does not match the active session" }
            state = State.COMMITTING
            // Service stops the controller before executor/preparation publishes its result.
            // Snapshot at the winning commit claim: a later stop cannot rewrite this outcome.
            cancelled || controller.isCancelled
        }
        val commitFailure = runCatching(beforePublish).exceptionOrNull()
        // Never publish the original ok=true after accepting a cancelled or failed commit.
        // copy preserves partial content, transcript, context and operation metadata. Do not
        // expose the thrown exception message; retain any existing result diagnostic instead.
        val terminalResult = when {
            commitFailure != null -> result.copy(
                ok = false,
                error = listOfNotNull("Terminal commit failed", result.error?.takeIf { it.isNotBlank() }).joinToString(": "),
            )
            wasCancelled -> result.copy(
                ok = false,
                error = listOfNotNull("Run cancelled", result.error?.takeIf { it.isNotBlank() }).joinToString(": "),
            )
            else -> result
        }
        lock.withLock {
            state = State.TERMINAL
            traceLifecycle(when {
                commitFailure != null -> "run.fail"
                wasCancelled -> "run.cancel"
                !terminalResult.ok -> "run.fail"
                else -> "run.end"
            })
        }
        // 客户端收到结果即可续发；释放会话占用不能晚于结果，也不能持锁回调宿主。
        beforeTerminalPublish(terminalResult)
        lock.withLock {
            subscribers.forEach { it.resultSink(terminalResult) }
            subscribers.clear()
            replayEvents.clear()
        }
        // Preserve the caller's fatal-error signal, but only after publishing failure, never success.
        commitFailure?.let { throw it }
        return true
    }

    // Never log prompts, result content, cancellation reasons, or exception messages.
    private fun traceLifecycle(area: String) {
        runCatching { auditLog(area, "runId=$runId") }
    }

    fun cancel(reason: String): Boolean {
        val result = lock.withLock {
            if (state != State.RUNNING) return false
            state = State.TERMINAL
            traceLifecycle("run.cancel")
            AgentRuntimeWire.RunResult(
                runId = runId,
                ok = false,
                content = "",
                error = reason,
                contextSnapshot = latestContext,
                transcript = AgentToolBatchRecovery.completeInterrupted(latestTranscript),
                operation = operation,
            )
        }
        controller.cancel()
        beforeTerminalPublish(result)
        lock.withLock {
            subscribers.forEach { it.resultSink(result) }
            subscribers.clear()
            replayEvents.clear()
        }
        return true
    }
}
