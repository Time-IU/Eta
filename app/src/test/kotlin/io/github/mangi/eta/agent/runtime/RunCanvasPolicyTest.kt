package io.github.mangi.eta.agent.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RunCanvasPolicyTest {
    private val background = RunCanvasPolicy(background = true, guiEnabled = true)

    @Test fun launchAndGuiToolsAreRecheckedAfterRouting() {
        for (tool in listOf("launch_app", "open_uri", "observe_screen", "tap")) {
            assertNull(background.rejection(tool, false, true, false))
            assertEquals("AUTOMATION_FOREGROUND_UNAVAILABLE", background.rejection(tool, true, true, false)?.code)
        }
        assertNull(background.rejection("virtual_screen", true, true, false))
    }

    @Test fun automaticRunsCannotShowPhysicalPanelsOrHandOffToMain() {
        for (tool in listOf("present_to_user", "open_system_panel")) {
            assertEquals("AUTOMATION_FOREGROUND_UNAVAILABLE", background.rejection(tool, false, true, false)?.code)
        }
    }

    @Test fun scheduledTaskWithoutGuiCannotUseEitherCanvasButCanReleaseItsLease() {
        val noGui = background.copy(guiEnabled = false)
        for (tool in listOf("virtual_screen", "launch_app", "open_uri", "observe_screen")) {
            assertEquals("GUI_DISABLED_IN_SCHEDULED_TASK", noGui.rejection(tool, false, true, false)?.code)
        }
        assertNull(noGui.rejection("release_gui", true, true, false))
    }

    @Test fun normalConversationStillAllowsMainAndOffscreenBrowserIsNotPhoneGui() {
        assertNull(background.copy(background = false).rejection("present_to_user", true, true, false))
        assertNull(background.rejection("browser_use", true, false, false))
    }

    @Test fun directAlarmAndTimerAreAllowedButTheirForegroundFallbackIsDenied() {
        for (tool in listOf("set_alarm", "set_timer")) {
            assertNull(background.rejection(tool, false, false, true))
            assertEquals("AUTOMATION_FOREGROUND_UNAVAILABLE", background.rejection(tool, true, false, true)?.code)
        }
    }
}
