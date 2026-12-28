package io.github.mangi.eta.agent.display

import io.github.mangi.eta.agent.device.RootShellDeviceController
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.tool.AgentLocalTools
import io.github.mangi.eta.agent.tool.AgentToolCapabilities
import io.github.mangi.eta.agent.tool.ToolExecutionDecision
import io.github.mangi.eta.core.AgentLogger
import io.github.mangi.eta.data.model.Settings
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import io.github.mangi.eta.testsupport.EtaRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(EtaRobolectricTestRunner::class)
@Config(sdk = [36])
class MainScreenFallbackRoutingTest {
    @Test
    fun appConflictCanRestartOrUsePrimaryWithoutTheGenericFallbackSwitch() {
        tools(settings = { Settings(virtualScreenEnabled = true) }, error = "APP_ALREADY_RUNNING",
            approval = { _, _ -> MainScreenFallbackDecision.ALLOWED }).use { tools ->
            assertEquals("UI_DISPLAY_SWITCHED", call(tools, "launch_app").optString("code"))
            assertTrue(call(tools, "observe_screen").getBoolean("ok"))
            assertFalse(tools.capabilitiesForRun(capabilities()).virtualScreenEnabled)
        }
        var restarts = 0
        tools(settings = { Settings(virtualScreenEnabled = true) }, error = "APP_ALREADY_RUNNING",
            approval = { _, _ -> MainScreenFallbackDecision.RESTART_VIRTUAL }, restart = { restarts++ }).use { tools ->
            assertTrue(call(tools, "launch_app").getBoolean("ok"))
            assertEquals(1, restarts)
            assertTrue(tools.capabilitiesForRun(capabilities()).virtualScreenEnabled)
        }
    }

    @Test
    fun automaticRestartRequiresItsSettingAndCancellationStopsTheTask() {
        var restarts = 0
        tools(settings = { Settings(virtualScreenEnabled = true, virtualScreenAutoRestartApps = true) },
            error = "APP_ALREADY_RUNNING", approval = { _, _ -> error("automatic restart must not prompt") },
            restart = { restarts++ }).use { tools ->
            assertTrue(call(tools, "launch_app").getBoolean("ok"))
            assertEquals(1, restarts)
        }
        var cancelled = 0
        tools(settings = { Settings(virtualScreenEnabled = true) }, error = "APP_ALREADY_RUNNING",
            approval = { _, _ -> MainScreenFallbackDecision.TASK_CANCELLED }, cancelled = { cancelled++ },
            restart = { error("cancel cannot stop an app") }).use { tools ->
            assertEquals("DISPLAY_CANCELLED", call(tools, "launch_app").getString("code"))
            assertEquals(1, cancelled)
            assertEquals("DISPLAY_CANCELLED", call(tools, "observe_screen").getString("code"))
        }
    }

    @Test
    fun strictVirtualAppConflictOnlyRestartsVirtuallyOrCancels() {
        var restarts = 0
        tools(settings = { Settings(virtualScreenEnabled = true) }, error = "APP_ALREADY_RUNNING",
            approval = { _, _ -> MainScreenFallbackDecision.RESTART_VIRTUAL }, restart = { restarts++ }).use { tools ->
            strictVirtual(tools)
            assertTrue(call(tools, "launch_app").getBoolean("ok"))
            assertEquals(1, restarts)
            assertTrue(tools.capabilitiesForRun(capabilities()).virtualScreenEnabled)
        }
        var cancelled = 0
        tools(settings = { Settings(virtualScreenEnabled = true) }, error = "APP_ALREADY_RUNNING",
            approval = { _, _ -> MainScreenFallbackDecision.TASK_CANCELLED }, cancelled = { cancelled++ }).use { tools ->
            strictVirtual(tools)
            assertEquals("DISPLAY_CANCELLED", call(tools, "launch_app").getString("code"))
            assertEquals(1, cancelled)
        }
    }

    @Test
    fun explicitVirtualPreservesObservationErrorAndBlocksMainAfterGuiRelease() {
        var requests = 0
        var primaryObservations = 0
        tools(error = "DISPLAY_FRAME_PENDING",
            approval = { _, _ -> requests++; MainScreenFallbackDecision.TIMEOUT },
            observe = { primaryObservations++ }).use { tools ->
            val launch = call(tools, "launch_app", """{"display":"virtual","package_name":"example.missing"}""")
            assertEquals("APP_NOT_LAUNCHABLE", launch.optString("code"))
            val result = call(tools, "observe_screen", """{"include_screenshot":true,"include_ui_tree":true}""")
            assertEquals("DISPLAY_FRAME_PENDING", result.optString("code"))
            assertEquals("example.test/.Main", result.optString("component"))
            assertTrue(call(tools, "release_gui").optBoolean("ok"))
            assertEquals("VIRTUAL_SCREEN_REQUIRED", call(tools, "launch_app", """{"display":"main"}""").optString("code"))
            assertEquals("VIRTUAL_SCREEN_REQUIRED", call(tools, "open_uri", """{"display":"main","uri":"https://example.test"}""").optString("code"))
            assertEquals("DISPLAY_FRAME_PENDING", call(tools, "observe_screen").optString("code"))
            assertEquals(0, requests)
            assertEquals(0, primaryObservations)
        }
    }

    @Test
    fun enabledSwitchAloneCannotOperateThePrimaryScreen() {
        var requests = 0
        var observed = 0
        tools(
            approval = { _, _ -> requests++; MainScreenFallbackDecision.DENIED },
            observe = { observed++ }).use { tools ->
            assertEquals("MAIN_SCREEN_FALLBACK_DENIED", call(tools, "tap").optString("code"))
            call(tools, "tap")
            assertEquals(1, requests)
            assertEquals(0, observed)
            assertTrue(tools.capabilitiesForRun(capabilities()).virtualScreenEnabled)
        }
    }

    @Test
    fun approvalChangesRouteWithoutReplayingCoordinatesAndRequiresNewObservation() {
        val guards = mutableListOf<String>()
        var observed = 0
        var granted = 0
        tools(
            approval = { _, _ -> MainScreenFallbackDecision.ALLOWED },
            observe = { observed++ },
            before = { guards += it; ToolExecutionDecision.Allow },
            granted = { granted++ }).use { tools ->
            assertEquals("UI_DISPLAY_SWITCHED", call(tools, "tap").optString("code"))
            assertEquals(0, observed)
            assertEquals(
                "MAIN_SCREEN_OBSERVATION_REQUIRED",
                call(tools, "tap_element").optString("code")
            )
            assertTrue(call(tools, "observe_screen").optBoolean("ok"))
            assertEquals(1, observed)
            assertEquals(listOf("virtual_screen", "observe_screen"), guards)
            assertFalse(tools.capabilitiesForRun(capabilities()).virtualScreenEnabled)
            assertEquals(1, granted)
        }
    }

    @Test
    fun closingFallbackPermissionAfterApprovalStopsSubsequentPrimaryActions() {
        var settings = enabledSettings()
        tools(
            settings = { settings },
            approval = { _, _ -> MainScreenFallbackDecision.ALLOWED }).use { tools ->
            assertEquals("UI_DISPLAY_SWITCHED", call(tools, "tap").optString("code"))
            settings = settings.copy(virtualScreenFallbackEnabled = false)
            assertEquals(
                "MAIN_SCREEN_FALLBACK_DISABLED",
                call(tools, "observe_screen").optString("code")
            )
        }
    }

    @Test
    fun cancellationDuringApprovalCannotGrantPrimaryAccess() {
        lateinit var local: AgentLocalTools
        local = tools(approval = { _, _ -> local.close(); MainScreenFallbackDecision.ALLOWED })
        local.use { tools ->
            assertEquals("MAIN_SCREEN_FALLBACK_DISABLED", call(tools, "tap").optString("code"))
            assertTrue(tools.capabilitiesForRun(capabilities()).virtualScreenEnabled)
        }
    }

    @Test
    fun staleCoordinatesAndDisabledSwitchDoNotRequestFallback() {
        tools(
            error = "STALE_OBSERVATION",
            approval = { _, _ -> error("no approval request") }).use { tools ->
            assertEquals("STALE_OBSERVATION", call(tools, "tap").optString("code"))
        }
        tools(
            settings = { Settings(virtualScreenEnabled = true) },
            approval = { _, _ -> error("switch is off") }).use { tools ->
            assertEquals("DISPLAY_APP_UNSUPPORTED", call(tools, "tap").optString("code"))
        }
    }

    @Test
    fun fallbackCapabilitiesPublishSystemActionsOnlyWhenApprovalRequestsAreAllowed() {
        assertEquals(
            "VIRTUAL_ACTION_UNSUPPORTED", capabilities().copy(virtualScreenFallbackEnabled = false)
                .unavailableCode("open_system_panel")
        )
        assertEquals(null, capabilities().unavailableCode("open_system_panel"))
        assertEquals(null, capabilities().copy(rootAvailable = false).unavailableCode("launch_app"))
    }

    @Test fun repeatedStaleActionsStopBeforeAnotherExecutionOrApproval() {
        var attempts = 0
        tools(error = "STALE_OBSERVATION", approval = { _, _ -> error("no fallback") },
            before = { attempts++; ToolExecutionDecision.Allow }).use { tools ->
            // No real display is created by the injected executor. Bind the test route explicitly.
            val route = AgentLocalTools::class.java.getDeclaredField("virtualRouting").apply { isAccessible = true }
            (route.get(tools) as VirtualScreenRoutingPolicy).selectVirtual()
            repeat(2) { assertTrue(call(tools, "tap").getBoolean("requires_observation")) }
            assertEquals("GUI_OBSERVATION_CIRCUIT_OPEN", call(tools, "tap").getString("code"))
            assertFalse(call(tools, "tap_element").getBoolean("retryable"))
            assertEquals(3, attempts)
        }
    }

    @Test fun unknownResultNeverDispatchesAnotherAction() {
        var attempts = 0
        tools(error = "ACTION_OUTCOME_UNKNOWN", approval = { _, _ -> error("no fallback") },
            before = { attempts++; ToolExecutionDecision.Allow }).use { tools ->
            // No real display is created by the injected executor. Bind the test route explicitly.
            val route = AgentLocalTools::class.java.getDeclaredField("virtualRouting").apply { isAccessible = true }
            (route.get(tools) as VirtualScreenRoutingPolicy).selectVirtual()
            val result = call(tools, "tap")
            assertEquals("ACTION_OUTCOME_UNKNOWN", result.getString("code"))
            assertFalse(result.getBoolean("retryable"))
            assertTrue(result.getBoolean("requires_observation"))
            assertEquals(1, attempts)
        }
    }

    private fun enabledSettings() =
        Settings(virtualScreenEnabled = true, virtualScreenFallbackEnabled = true)

    private fun capabilities() = AgentToolCapabilities(
        rootAvailable = true,
        virtualScreenEnabled = true, virtualScreenFallbackEnabled = true
    )

    private fun call(tools: AgentLocalTools, name: String, args: String = "{}"): JSONObject = JSONObject(
        tools.execute(AgentModelClient.ToolCall("test", name, args)).content
    )

    private fun strictVirtual(tools: AgentLocalTools) {
        val route = AgentLocalTools::class.java.getDeclaredField("virtualRouting").apply { isAccessible = true }
        (route.get(tools) as VirtualScreenRoutingPolicy).selectVirtual(strict = true)
    }

    private fun tools(
        settings: () -> Settings = ::enabledSettings,
        error: String = "DISPLAY_APP_UNSUPPORTED",
        approval: (String, String) -> MainScreenFallbackDecision,
        observe: () -> Unit = {},
        before: (String) -> ToolExecutionDecision = { ToolExecutionDecision.Allow },
        granted: () -> Unit = {},
        restart: () -> Unit = {},
        cancelled: () -> Unit = {},
    ) = AgentLocalTools(
        RuntimeEnvironment.getApplication(),
        NoOpLogger,
        browserRunId = "fallback-test",
        rootAvailable = { true },
        deviceDirectToolsEnabled = { true },
        virtualScreenSettings = settings,
        virtualUiExecutor = { _, args ->
            if (args.optBoolean("restartApp")) {
                assertEquals("launch", args.getString("action"))
                assertEquals("example.test/.Main", args.getString("component"))
                restart()
                AgentModelClient.ToolResult("{\"ok\":true}")
            } else AgentModelClient.ToolResult(
                JSONObject().put("ok", false).put("code", error).put("component", "example.test/.Main").toString()
            )
        },
        fallbackApproval = approval,
        onMainScreenFallback = granted,
        onVirtualTaskCancelled = cancelled,
        beforeToolExecution = before,
        screenObservationProvider = {
            observe(); RootShellDeviceController.Observation(
            "{\"ok\":true}",
            null,
            null,
            null
        )
        })

    private object NoOpLogger : AgentLogger {
        override fun debug(message: () -> String) = Unit
        override fun info(message: String) = Unit
        override fun warn(message: String) = Unit
        override fun error(message: String, throwable: Throwable?) = Unit
    }
}
