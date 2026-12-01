package io.github.mangi.eta.agent.runtime

import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import java.util.Collections
import java.util.concurrent.CountDownLatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentRuntimeSessionAuditTest {
    @Test
    fun successIsRecordedOnceAndAttachDoesNotStartANewRun() {
        val events = mutableListOf<Pair<String, String>>()
        val session = AgentRuntimeSession("success", auditLog = { area, message -> events.add(area to message) })
        session.attach({}, {})
        assertTrue(session.complete(AgentRuntimeWire.RunResult("success", true, "private reply")))
        assertFalse(session.complete(AgentRuntimeWire.RunResult("success", true, "")))
        assertFalse(session.cancel("private reason"))
        assertEquals(listOf("run.start", "run.end"), events.map { it.first })
        assertTrue(events.all { it.second == "runId=success" })
    }

    @Test
    fun preparationFailureRecordsOneFailAndDoesNotLogResultPayload() {
        val events = mutableListOf<Pair<String, String>>()
        val session = AgentRuntimeSession("failure", auditLog = { area, message -> events.add(area to message) })
        session.complete(AgentRuntimeWire.RunResult("failure", false, "", error = "private error"))
        assertEquals(listOf("run.start", "run.fail"), events.map { it.first })
        assertTrue(events.all { it.second == "runId=failure" })
    }

    @Test
    fun cancellationIsNotSuccessOrFailureAndLateCompletionDoesNotDoubleCount() {
        val events = mutableListOf<String>()
        val session = AgentRuntimeSession("cancel", auditLog = { area, _ -> events.add(area) })
        assertTrue(session.cancel("private reason"))
        assertFalse(session.cancel("again"))
        assertFalse(session.complete(AgentRuntimeWire.RunResult("cancel", false, "")))
        assertEquals(listOf("run.start", "run.cancel"), events)
    }

    @Test
    fun terminalAuditPrecedesHostCallbackAndSurvivesItsFailure() {
        val events = mutableListOf<String>()
        val session = AgentRuntimeSession(
            "callback",
            auditLog = { area, _ -> events.add(area) },
            beforeTerminalPublish = { error("host") },
        )
        assertTrue(runCatching { session.complete(AgentRuntimeWire.RunResult("callback", true, "")) }.isFailure)
        assertEquals(listOf("run.start", "run.end"), events)
    }

    @Test
    fun loggingFailureDoesNotPreventSessionTerminalCommit() {
        val session = AgentRuntimeSession("io", auditLog = { _, _ -> error("disk unavailable") })
        assertTrue(session.complete(AgentRuntimeWire.RunResult("io", true, "")))
        assertTrue(session.isTerminal)
    }

    @Test
    fun cancellationAndCompletionRaceOnlyRecordTheWinningTerminal() {
        repeat(30) {
            val events = Collections.synchronizedList(mutableListOf<String>())
            val host = Collections.synchronizedList(mutableListOf<AgentRuntimeWire.RunResult>())
            val sink = Collections.synchronizedList(mutableListOf<AgentRuntimeWire.RunResult>())
            val session = AgentRuntimeSession(
                "race", auditLog = { area, _ -> events.add(area) },
                beforeTerminalPublish = { host.add(it) }, resultSink = { sink.add(it) },
            )
            val ready = CountDownLatch(1)
            val finish = Thread {
                ready.await()
                session.complete(AgentRuntimeWire.RunResult("race", true, ""))
            }
            val cancel = Thread { ready.await(); session.cancel("stop") }
            finish.start()
            cancel.start()
            ready.countDown()
            finish.join(2_000)
            cancel.join(2_000)
            assertFalse(finish.isAlive)
            assertFalse(cancel.isAlive)
            assertEquals("run.start", events.first())
            assertEquals(2, events.size)
            assertTrue(events.last() in setOf("run.end", "run.cancel"))
            assertEquals(1, host.size)
            assertEquals(host, sink)
            assertEquals(events.last() == "run.end", host.single().ok)
        }
    }
    @Test
    fun serviceControllerCancellationIsNotRecordedAsFailureOrSuccess() {
        listOf(false, true).forEach { ok ->
            val events = mutableListOf<String>()
            val session = AgentRuntimeSession("service-cancel", auditLog = { area, _ -> events.add(area) })
            session.controller.cancel() // Service cancels controller, not Session.cancel().
            session.complete(AgentRuntimeWire.RunResult("service-cancel", ok, ""))
            assertFalse(session.cancel("again"))
            assertEquals(listOf("run.start", "run.cancel"), events)
        }
    }

    @Test
    fun failedCommitCannotBeReportedAsNormalEnd() {
        val events = mutableListOf<String>()
        val session = AgentRuntimeSession("commit-fail", auditLog = { area, _ -> events.add(area) })
        assertTrue(runCatching {
            session.complete(AgentRuntimeWire.RunResult("commit-fail", true, "")) { error("commit") }
        }.isFailure)
        assertEquals(listOf("run.start", "run.fail"), events)
        assertFalse(session.cancel("again"))
    }

    @Test
    fun controllerStopAfterCommitClaimDoesNotRewriteCommittedOutcome() {
        val events = mutableListOf<String>()
        val session = AgentRuntimeSession("committing", auditLog = { area, _ -> events.add(area) })
        session.complete(AgentRuntimeWire.RunResult("committing", true, "")) { session.controller.cancel() }
        assertEquals(listOf("run.start", "run.end"), events)
    }

    @Test
    fun executorCancellationExceptionWithoutControllerFlagIsExplicitlyClassified() {
        val events = mutableListOf<String>()
        val session = AgentRuntimeSession("exception", auditLog = { area, _ -> events.add(area) })
        session.complete(AgentRuntimeWire.RunResult("exception", false, ""), cancelled = true)
        assertFalse(session.complete(AgentRuntimeWire.RunResult("exception", false, "")))
        assertEquals(listOf("run.start", "run.cancel"), events)
    }

    @Test
    fun hostAndBothSubscribersReceiveOneConsistentTerminal() {
        // Fatal commit failure takes precedence over a previously requested cancellation.
        listOf("success", "cancel", "explicit-cancel", "fatal", "cancel-fatal", "best-effort", "late-cancel").forEach { mode ->
            val events = mutableListOf<String>()
            val host = mutableListOf<AgentRuntimeWire.RunResult>()
            val sink = mutableListOf<AgentRuntimeWire.RunResult>()
            val attached = mutableListOf<AgentRuntimeWire.RunResult>()
            val order = mutableListOf<String>()
            val session = AgentRuntimeSession(
                mode,
                auditLog = { area, _ -> events.add(area) },
                beforeTerminalPublish = { host.add(it); order.add("host") },
                resultSink = { sink.add(it); order.add("sink") },
            )
            session.attach({}, { attached.add(it); order.add("attached") })
            if (mode == "cancel" || mode == "cancel-fatal") session.controller.cancel()
            val original = AgentRuntimeWire.RunResult(mode, true, "retained partial reply", error = "retained diagnosis")
            val fatal = IllegalStateException("private commit exception")
            val attempt = runCatching {
                session.complete(original, cancelled = mode == "explicit-cancel") {
                    when (mode) {
                        "fatal", "cancel-fatal" -> throw fatal
                        "best-effort" -> runCatching { error("archive unavailable") }.onFailure { order.add("warning") }
                        "late-cancel" -> session.controller.cancel()
                        else -> Unit
                    }
                }
            }
            val failed = mode == "fatal" || mode == "cancel-fatal"
            val stopped = mode == "cancel" || mode == "explicit-cancel"
            if (failed) assertTrue(attempt.exceptionOrNull() === fatal) else assertEquals(true, attempt.getOrThrow())
            assertEquals(1, host.size)
            assertEquals(host, sink)
            assertEquals(host, attached)
            val terminal = host.single()
            assertEquals(!failed && !stopped, terminal.ok)
            assertEquals(original.content, terminal.content)
            assertTrue(terminal.error.orEmpty().contains("retained diagnosis"))
            if (failed) assertTrue(terminal.error.orEmpty().contains("Terminal commit failed"))
            if (stopped) assertTrue(terminal.error.orEmpty().contains("Run cancelled"))
            assertFalse(terminal.error.orEmpty().contains("private commit exception"))
            assertEquals(listOf("run.start", if (failed) "run.fail" else if (stopped) "run.cancel" else "run.end"), events)
            assertEquals(listOf("host", "sink", "attached"), order.filter { it != "warning" })
            if (mode == "best-effort") assertTrue(order.contains("warning"))
            assertFalse(session.complete(original))
            assertFalse(session.cancel("late"))
            assertEquals(1, host.size)
            assertEquals(1, sink.size)
            assertEquals(1, attached.size)
            assertEquals(2, events.size)
        }
    }

}
