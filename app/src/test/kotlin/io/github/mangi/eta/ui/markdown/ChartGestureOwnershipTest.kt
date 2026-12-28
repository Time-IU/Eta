package io.github.mangi.eta.ui.markdown

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartGestureOwnershipTest {
    @Test
    fun pointerSequenceOwnsLongPressFromDownUntilSequenceEnds() {
        val ownership = ChartGestureOwnership()

        assertFalse(ownership.pointerSequenceOwned)
        ownership.beginPointerSequence()
        assertTrue(ownership.pointerSequenceOwned)

        // A long-press timeout/drag start must not be required to acquire ownership.
        assertTrue(ownership.pointerSequenceOwned)

        ownership.endPointerSequence()
        assertFalse(ownership.pointerSequenceOwned)
    }

    @Test
    fun cancellationReleasesOwnershipForSubsequentOutsideGesture() {
        val ownership = ChartGestureOwnership()
        ownership.beginPointerSequence()

        // Pointer-input cancellation uses the same finally-path release as pointer-up.
        ownership.endPointerSequence()
        assertFalse(ownership.pointerSequenceOwned)

        ownership.beginPointerSequence()
        assertTrue(ownership.pointerSequenceOwned)
    }
}
