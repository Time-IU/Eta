package io.github.mangi.eta.agent.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LockedWakeHandoffTest {
    @Test fun `matching authorized token consumes only once`() {
        val store = LockedWakeHandoff(now = { 0L })
        store.offer("entry", "draft")
        assertNull(store.take("wrong", allowed = true))
        assertEquals("draft", store.take("entry", allowed = true))
        assertNull(store.take("entry", allowed = true))
    }

    @Test fun `denied and expired entries cannot be replayed`() {
        var now = 0L
        val store = LockedWakeHandoff(now = { now }, ttlMs = 10L)
        store.offer("denied", "private")
        assertNull(store.take("denied", allowed = false))
        assertNull(store.take("denied", allowed = true))
        store.offer("expired", "private")
        now = 10L
        assertNull(store.take("expired", allowed = true))
    }

    @Test fun `expired cleanup does not clear newer request`() {
        val store = LockedWakeHandoff(now = { 0L })
        store.offer("old", "old draft")
        store.offer("new", "new draft")
        store.clear("old")
        assertNull(store.take("old", allowed = true))
        assertEquals("new draft", store.take("new", allowed = true))
        store.offer("cancelled", "private")
        store.clear("cancelled")
        assertNull(store.take("cancelled", allowed = true))
    }

    @Test fun `capture requires every authorization and either lock`() {
        fun allowed(
            always: Boolean = true, authorized: Boolean = true, foreground: Boolean = true,
            interactive: Boolean = true, keyguard: Boolean = true, device: Boolean = false,
            enabled: Boolean = true, local: Boolean = true,
        ) = permitsLockedWakeRecognition(always, authorized, foreground, interactive, keyguard, device, enabled, local)
        assertTrue(allowed())
        assertTrue(allowed(keyguard = false, device = true))
        assertFalse(allowed(keyguard = false))
        assertFalse(allowed(authorized = false))
        assertFalse(allowed(always = false))
        assertFalse(allowed(foreground = false))
        assertFalse(allowed(interactive = false))
        assertFalse(allowed(enabled = false))
        assertFalse(allowed(local = false))
    }
}
