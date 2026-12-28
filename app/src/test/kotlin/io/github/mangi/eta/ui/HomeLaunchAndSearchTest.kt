package io.github.mangi.eta.ui

import io.github.mangi.eta.ui.screens.settings.matchesSettingsQuery
import org.junit.Assert.*
import org.junit.Test

class HomeLaunchAndSearchTest {
    @Test fun onlyOptedInFreshLauncherUsesNewChat() {
        for (mask in 0..15) {
            assertEquals(mask == 5, shouldOpenFreshChat(
                enabled = mask and 1 != 0, restored = mask and 2 != 0,
                launcher = mask and 4 != 0, pendingRequest = mask and 8 != 0,
            ))
        }
    }

    @Test fun diagnosticsAreSearchableNotRecommended() {
        assertFalse(matchesSettingsQuery("   ", "诊断中心"))
        assertTrue(matchesSettingsQuery("崩溃", "诊断中心 · 崩溃日志"))
        assertTrue(matchesSettingsQuery("title  GLASS", "Home title glass"))
        assertFalse(matchesSettingsQuery("chat glass", "Home title glass"))
    }
}
