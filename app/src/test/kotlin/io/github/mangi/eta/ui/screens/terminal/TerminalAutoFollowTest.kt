package io.github.mangi.eta.ui.screens.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TerminalAutoFollowTest {
    @Test fun partiallyVisibleTallLastBlockNeedsPixelScroll() {
        assertEquals(TerminalFollowAction.ScrollBy(90), terminalFollowAction(3, 2, -40, 230, 100))
        assertNull(terminalFollowAction(3, 2, -130, 230, 100))
    }

    @Test fun waitForMeasurementThenJumpToNewLastItem() {
        assertNull(terminalFollowAction(0, -1, 0, 0, 0))
        assertEquals(TerminalFollowAction.JumpToItem(9), terminalFollowAction(10, 6, 0, 40, 100))
    }
}
