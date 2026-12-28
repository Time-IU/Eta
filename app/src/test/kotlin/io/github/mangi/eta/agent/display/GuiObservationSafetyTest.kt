package io.github.mangi.eta.agent.display

import io.github.mangi.eta.agent.accessibility.AccessibilityNodeIdentity
import org.junit.Assert.*
import org.junit.Test

class GuiObservationSafetyTest {
    private val button = GuiRiskNode(3, "支付 19", "", 10, 20, 90, 60, true, "shop", "Button", "pay")
    private val old = GuiRiskObservation("owner", "run", "published", 11, 4, 1000, 100, 200,
        listOf(button), "shop", 12, "session", 4, serviceToken = 44)
    private val live = old.copy(id = "local", capturedAtMs = 22000, nodes = listOf(button.copy(index = 9)))

    @Test fun latencyChangesOnlyNextBudgetWithFloorAndHardCeiling() {
        val turns = GuiTurnGuard()
        turns.published(0)
        turns.startAction(100)
        assertEquals(15_000L, turns.validityMs)
        turns.published(1000)
        turns.startAction(21000)
        assertEquals(35_000L, turns.validityMs)
        assertEquals("STALE_OBSERVATION", GuiRiskPolicy.validate(old, "owner", "run", 11, 4, 21000))
        val next = old.copy(validityMs = turns.validityMs)
        assertNull(GuiRiskPolicy.validate(next, "owner", "run", 11, 4, 36000))
        assertNotNull(GuiRiskPolicy.validate(next, "owner", "run", 11, 4, 36001))
        turns.published(0)
        turns.startAction(Long.MAX_VALUE)
        assertEquals(60_000L, turns.validityMs)
        assertNotNull(GuiRiskPolicy.validate(old.copy(validityMs = Long.MAX_VALUE), "owner", "run", 11, 4, 61001))
    }

    @Test fun onlyFreshIndexAndVerifiedGeometryAreReturned() {
        val match = GuiObservationSafety.resolve(old, live, 3)
        assertEquals(9, match.index)
        assertEquals(GuiObservationSafety.Point(50, 40), match.point)
    }

    @Test fun targetedClickToleratesOnlyUnrelatedChanges() {
        val unrelated = button.copy(index = 6, top = 100, bottom = 120, text = "加载中", viewId = "status")
        val before = old.copy(nodes = listOf(button, unrelated))
        val after = live.copy(nodes = live.nodes + unrelated.copy(text = "就绪"))
        assertEquals(9, GuiObservationSafety.resolve(before, after, 3, targetOnly = true).index)
        assertThrows(GuiObservationFailure::class.java) {
            GuiObservationSafety.resolve(before, after.copy(nodes = live.nodes + unrelated.copy(top = 24)), 3, targetOnly = true)
        }
        assertThrows(GuiObservationFailure::class.java) {
            GuiObservationSafety.resolve(before, after.copy(truncated = true), 3, targetOnly = true)
        }
    }

    @Test fun screenshotOnlyCanvasPreservesOffCenterTapsAndEmptySwipeEndpoints() {
        for (nodes in listOf(emptyList(), listOf(button))) {
            val before = old.copy(nodes = nodes, frame = GuiVisualFrame.capture(7, 1000, "canvas"))
            val after = live.copy(nodes = nodes, frame = GuiVisualFrame.capture(8, 22000, "canvas"))
            GuiObservationSafety.verifyFrame(before, after, 21900, 22100)
            val tap = GuiObservationSafety.Point(25, 35)
            assertEquals(tap, GuiObservationSafety.visualPoint(before, after, tap, false))
            for (point in listOf(GuiObservationSafety.Point(0, 199), GuiObservationSafety.Point(99, 0))) {
                assertEquals(point, GuiObservationSafety.visualPoint(before, after, point, true))
            }
            assertThrows(GuiObservationFailure::class.java) {
                GuiObservationSafety.visualPoint(before, after, GuiObservationSafety.Point(100, 0), true)
            }
        }
    }

    @Test fun frameCannotBeMissingReplayedChangedStaleOrTransferred() {
        val before = old.copy(nodes = emptyList(), frame = GuiVisualFrame.capture(7, 1000, "canvas"))
        val after = live.copy(nodes = emptyList(), frame = GuiVisualFrame.capture(8, 22000, "canvas"))
        for (bad in listOf(after.copy(frame = null), after.copy(frame = before.frame),
            after.copy(frame = GuiVisualFrame.capture(7, 22000, "canvas")),
            after.copy(frame = GuiVisualFrame.capture(9, 22000, "different")),
            after.copy(frame = GuiVisualFrame.capture(9, 21899, "canvas")),
            after.copy(frame = GuiVisualFrame.capture(9, 22101, "canvas")),
            after.copy(displayId = 0), after.copy(windowId = 13), after.copy(sessionId = "other"),
            after.copy(height = 199), after.copy(manualGeneration = 5), after.copy(serviceToken = null))) {
            assertThrows(GuiObservationFailure::class.java) {
                GuiObservationSafety.verifyFrame(before, bad, 21900, 22100)
            }
        }
        assertThrows(GuiObservationFailure::class.java) {
            GuiObservationSafety.verifyFrame(old, after, 21900, 22100)
        }
    }

    @Test fun cannotTransferAcrossReleaseWindowRunDisplayServiceOrSession() {
        for (changed in listOf(live.copy(owner = "else"), live.copy(runId = "next"),
            live.copy(routeRevision = 5), live.copy(displayId = 0), live.copy(sessionId = "recreated"),
            live.copy(manualGeneration = 5), live.copy(width = 101), live.copy(windowId = 99),
            live.copy(packageName = "other"), live.copy(serviceToken = 45), live.copy(windowId = null))) {
            assertThrows(GuiObservationFailure::class.java) { GuiObservationSafety.resolve(old, changed, 3) }
        }
    }

    @Test fun changedNumberBoundsStateClassOrIdentityAndTruncationAreNotRecoverable() {
        for (changed in listOf(button.copy(text = "支付 99"), button.copy(left = 11), button.copy(enabled = false),
            button.copy(className = "Other"), button.copy(viewId = "new"), button.copy(uniqueId = "new"),
            button.copy(checked = true), button.copy(focused = true), button.copy(clickable = false))) {
            assertThrows(GuiObservationFailure::class.java) {
                GuiObservationSafety.resolve(old, live.copy(nodes = listOf(changed)), 3)
            }
        }
        for (changed in listOf(live.copy(truncated = true), old, live.copy(nodes = emptyList()))) {
            assertThrows(GuiObservationFailure::class.java) { GuiObservationSafety.resolve(old, changed, 3) }
        }
    }

    @Test fun duplicateRowsAndOverlappingHitsCannotBeDisambiguatedByIndexOrPosition() {
        val duplicate = old.copy(nodes = listOf(button, button.copy(index = 4, top = 70, bottom = 110)))
        assertThrows(GuiObservationFailure::class.java) {
            GuiObservationSafety.resolve(duplicate, duplicate.copy(id = "new"), 3)
        }
        val overlap = old.copy(nodes = listOf(button, button.copy(index = 4, text = "删除")))
        assertThrows(GuiObservationFailure::class.java) {
            GuiObservationSafety.visualPoint(overlap, overlap.copy(id = "new"), GuiObservationSafety.Point(25, 35), false)
        }
    }

    @Test fun invalidLeaseAndOverAgeFailBeforeCaptureAndMissingCaptureNeverInjects() {
        var captures = 0
        fun refresh(time: Long, session: String = "session") = GuiActionRiskGuard.refresh(old, "owner", "run",
            11, 4, old.id, 100, 200, session, 4, "shop", now = { time }, capture = { captures++; null })
        assertThrows(GuiObservationFailure::class.java) { refresh(18000) }
        assertThrows(GuiObservationFailure::class.java) { refresh(2000, "other") }
        assertEquals(0, captures)
        assertEquals("GUI_REFRESH_FAILED", assertThrows(GuiObservationFailure::class.java) { refresh(2000) }.code)
        assertEquals(1, captures)
    }

    @Test fun observationDoesNotResetFailuresButVerifiedActionDoes() {
        val turns = GuiTurnGuard()
        repeat(2) { turns.finishAction(false, "STALE_WINDOW") }
        turns.finishAction(true, "")
        repeat(2) { turns.published(42); turns.finishAction(false, "STALE_OBSERVATION") }
        assertFalse(turns.stopped)
        turns.published(50)
        turns.finishAction(false, "GUI_REFRESH_FAILED")
        assertTrue(turns.stopped)
        assertFalse(GuiTurnGuard().stopped)
    }

    @Test fun expiredClickUsesOnlyFreshActionAndRejectsUnsafeEvidence() {
        fun control(text: String) = button.copy(text = text, viewId = "open", actionTargets = listOf(
            AccessibilityNodeIdentity("", 12, "shop", "Button", "open", text, "", false)))
        val safe = control("查看详情")
        val before = old.copy(nodes = listOf(safe))
        val moved = safe.copy(index = 8, top = 60, bottom = 100)
        val after = live.copy(nodes = listOf(moved))
        fun recover(a: GuiRiskObservation, b: GuiRiskObservation) =
            GuiObservationSafety.resolve(a, b, 3, targetOnly = true, expired = true)
        val match = recover(before, after)
        assertTrue(match.recovered)
        assertEquals(8, match.index)
        assertEquals(80, match.point.y)
        for (bad in listOf(after.copy(sessionId = "new"), after.copy(windowId = 42),
            after.copy(nodes = listOf(moved, safe)), after.copy(truncated = true),
            after.copy(nodes = listOf(moved.copy(text = "付款"))), after.copy(nodes = listOf(moved.copy(password = true))))) {
            assertThrows(GuiObservationFailure::class.java) { recover(before, bad) }
        }
        for (unsafe in listOf(control("允许"), control("确认支付"), safe.copy(actionTargets = emptyList()))) {
            assertThrows(GuiObservationFailure::class.java) {
                recover(old.copy(nodes = listOf(unsafe)), live.copy(nodes = listOf(unsafe)))
            }
        }
    }
}
