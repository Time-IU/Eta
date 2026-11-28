package io.github.mangi.eta.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatHorizontalScrollLockTest {
    @Test fun overlappingAndNestedViewportsKeepIndependentReservations() {
        val lock = ChatHorizontalScrollLock()
        val table = Any(); val code = Any()
        assertFalse(lock.active)
        lock.acquire(table); assertTrue(lock.active)
        lock.acquire(code); lock.release(table); assertTrue(lock.active)
        lock.release(code); assertFalse(lock.active)
    }

    @Test fun repeatedReleaseAfterCancellationOrDisposalIsSafe() {
        val lock = ChatHorizontalScrollLock(); val token = Any()
        lock.acquire(token)
        lock.release(token); lock.release(token)
        assertFalse(lock.active)
    }

    @Test fun repeatedAcquireBySameViewportDoesNotLeak() {
        val lock = ChatHorizontalScrollLock(); val token = Any()
        lock.acquire(token); lock.acquire(token); lock.release(token)
        assertFalse(lock.active)
    }

    @Test fun unrelatedReleaseDoesNotUnlockAnActiveViewport() {
        val lock = ChatHorizontalScrollLock(); val token = Any()
        lock.acquire(token); lock.release(Any()); assertTrue(lock.active)
        lock.release(token); assertFalse(lock.active)
    }

    @Test fun reservationStaysActiveWithoutAnyScrollMovement() {
        // No direction, offset or canScroll condition: an edge-started drag stays reserved.
        val lock = ChatHorizontalScrollLock(); val token = Any()
        lock.acquire(token)
        repeat(20) { assertTrue(lock.active) }
        lock.release(token); assertFalse(lock.active)
    }

    @Test fun laterOrdinaryTextGestureIsNotBlockedByEarlierScroller() {
        val lock = ChatHorizontalScrollLock(); val token = Any()
        lock.acquire(token); lock.release(token); assertFalse(lock.active)
        val next = Any(); lock.acquire(next); assertTrue(lock.active)
        lock.release(next); assertFalse(lock.active)
    }
}
