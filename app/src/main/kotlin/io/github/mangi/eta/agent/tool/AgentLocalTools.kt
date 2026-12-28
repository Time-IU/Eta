package io.github.mangi.eta.agent.tool

import android.content.Context
import android.graphics.Rect
import io.github.mangi.eta.agent.automation.AgentTaskTools
import io.github.mangi.eta.agent.display.VirtualScreenRoutingPolicy
import io.github.mangi.eta.agent.display.VirtualScreenUiTools
import io.github.mangi.eta.agent.display.MainScreenFallbackApproval
import io.github.mangi.eta.agent.display.MainScreenFallbackDecision
import io.github.mangi.eta.agent.display.GuiActionRiskGuard
import io.github.mangi.eta.agent.display.GuiRiskObservation
import io.github.mangi.eta.agent.display.GuiRiskNode
import io.github.mangi.eta.agent.display.GuiObservationFailure
import io.github.mangi.eta.agent.display.UnifiedCanvasFacade
import io.github.mangi.eta.agent.display.dashboard.AgentInjectionGate
import io.github.mangi.eta.agent.display.GuiTurnGuard
import io.github.mangi.eta.agent.display.VirtualScreenSession
import io.github.mangi.eta.data.datastore.SettingsDataStore
import io.github.mangi.eta.data.model.Settings
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.view.Display
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.agent.browser.AgentBrowserSession
import io.github.mangi.eta.agent.context.PersonalSearchTools
import io.github.mangi.eta.agent.device.BoundedRootCommandExecutor
import io.github.mangi.eta.agent.device.DeviceControlUnavailableException
import io.github.mangi.eta.agent.device.LocalNetworkPermission
import io.github.mangi.eta.agent.device.RootAccess
import io.github.mangi.eta.agent.device.RootShellDeviceController
import io.github.mangi.eta.agent.media.ModelImageBudget
import io.github.mangi.eta.agent.model.AgentScreenObservationContract
import io.github.mangi.eta.agent.model.AgentSensitiveToolPolicy
import io.github.mangi.eta.agent.model.catalog.AgentFileToolCatalog
import io.github.mangi.eta.agent.model.catalog.AgentPhoneToolCatalog
import io.github.mangi.eta.agent.model.catalog.AgentTerminalToolCatalog
import io.github.mangi.eta.agent.model.provider.AgentHttpClient
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.runtime.AgentAppContext
import io.github.mangi.eta.agent.runtime.AgentRunCancelledException
import io.github.mangi.eta.agent.runtime.GuiControlCoordinator
import io.github.mangi.eta.agent.skill.PublicGitHubSkillSource
import io.github.mangi.eta.agent.virtualdisplay.CanvasRoutingPolicy
import io.github.mangi.eta.agent.virtualdisplay.VirtualDisplayController
import io.github.mangi.eta.agent.skill.SkillAuthoringService
import io.github.mangi.eta.agent.skill.SkillIndexService
import io.github.mangi.eta.agent.skill.SkillLoader
import io.github.mangi.eta.agent.skill.SkillPackageInstaller
import io.github.mangi.eta.agent.skill.SkillResourceReader
import io.github.mangi.eta.agent.terminal.DetachedTaskSupervisor
import io.github.mangi.eta.agent.terminal.RootShellTerminalController
import io.github.mangi.eta.agent.terminal.TerminalExecutionContext
import io.github.mangi.eta.agent.terminal.TerminalRuntime
import io.github.mangi.eta.agent.terminal.linux.LinuxEnvironmentPaths
import io.github.mangi.eta.agent.terminal.linux.SharedFolderMounts
import io.github.mangi.eta.agent.terminal.terminalEnvironment
import io.github.mangi.eta.agent.tool.chat.AgentImageTools
import io.github.mangi.eta.agent.tool.device.ActiveDisplayUnavailableException
import io.github.mangi.eta.agent.tool.device.AgentStructuredDeviceTools
import io.github.mangi.eta.agent.tool.device.AppLaunchTools
import io.github.mangi.eta.agent.tool.device.DeviceContextTool
import io.github.mangi.eta.agent.tool.device.InvalidToolArgumentException
import io.github.mangi.eta.agent.web.AgentWebTools
import io.github.mangi.eta.agent.web.WebHttpTransport
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.core.AgentLogger
import io.github.mangi.eta.data.repository.AgentMemoryException
import io.github.mangi.eta.data.repository.AgentMemoryMutation
import io.github.mangi.eta.data.repository.AgentMemoryRepository
import io.github.mangi.eta.data.repository.AgentMemoryWriteResult
import io.github.mangi.eta.data.repository.LinuxEnvironmentSettingsRepository
import io.github.mangi.eta.data.repository.WebToolsSettingsRepository
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONException
import io.github.mangi.eta.agent.accessibility.AgentAccessibilityService
import io.github.mangi.eta.agent.overlay.AgentHapticFeedback
import io.github.mangi.eta.agent.overlay.AgentOverlayClearance
import io.github.mangi.eta.agent.overlay.ui.GestureIndicator
import io.github.mangi.eta.agent.tool.device.AppLaunchVerification
import org.json.JSONObject

internal class AgentLocalTools(
    private val context: Context,
    private val logger: AgentLogger,
    private val browserRunId: String = "",
    private val browserToolsEnabled: () -> Boolean = {
        Prefs.isEnabled(Prefs.Keys.AGENT_BROWSER_TOOLS)
    },
    private val terminalToolsEnabled: () -> Boolean = {
        Prefs.isEnabled(Prefs.Keys.AGENT_TERMINAL_TOOLS)
    },
    private val deviceDirectToolsEnabled: () -> Boolean = {
        Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_DIRECT_TOOLS)
    },
    private val deviceSensitiveReadToolsEnabled: () -> Boolean = {
        Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_SENSITIVE_READ_TOOLS)
    },
    private val deviceSensitiveActionToolsEnabled: () -> Boolean = {
        Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_SENSITIVE_ACTION_TOOLS)
    },
    private val memoryToolsEnabled: () -> Boolean = {
        runBlocking { AgentMemoryRepository.isEnabled() }
    },
    private val memoryWritable: Boolean = true,
    private val screenshotExcludedPackages: () -> Set<String> = { emptySet() },
    private val screenObservationProvider: (
        (AgentScreenObservationContract.Options) -> RootShellDeviceController.Observation
    )? = null,
    private val beforeToolExecution: (String) -> ToolExecutionDecision = {
        ToolExecutionDecision.Allow
    },
    skillIndexService: SkillIndexService? = null,
    skillLoader: SkillLoader? = null,
    skillResourceReader: SkillResourceReader? = null,
    githubSkillSource: PublicGitHubSkillSource? = null,
    skillPackageInstaller: SkillPackageInstaller? = null,
    runAvailableSkillIds: Set<String> = emptySet(),
    pendingSkillConflict: PendingSkillConflictCapability? = null,
    private val rootAvailable: () -> Boolean = { RootAccess.isGranted },
    private val virtualDisplayEnabled: () -> Boolean = {
        runBlocking { SettingsDataStore.settings() }.let { it.virtualScreenEnabled && it.unifiedCanvasBackgroundEnabled }
    },
    private val isToolEnabled: (String) -> Boolean = {
        Prefs.isToolEnabled(it)
    },
    private val lsposedAvailable: () -> Boolean = { EtaApp.serviceInstance != null },
    private val guiControl: GuiControlCoordinator.RunControl? = null,
    private val imageBudgetProvider: () -> ModelImageBudget = { ModelImageBudget.DEFAULT },
    browserSession: AgentBrowserSession? = null,
    private val skillAuthoringService: SkillAuthoringService? = null,
    private val virtualScreenSettings: () -> Settings = { runBlocking { SettingsDataStore.settings() } },
    private val virtualUiExecutor: ((String, JSONObject) -> AgentModelClient.ToolResult)? = null,
    private val fallbackApproval: ((String, String) -> MainScreenFallbackDecision)? = null,
    private val onMainScreenFallback: () -> Unit = {},
    private val allowMainScreenFallback: Boolean = true,
    private val onVirtualTaskCancelled: () -> Unit = {},
    private val virtualScreenOwner: String = browserRunId,
    private val isRunCancelled: () -> Boolean = { false },
) : AgentModelClient.ToolExecutor, AutoCloseable {

    private val closed = AtomicBoolean(false)
    private val guiTurns = GuiTurnGuard()
    private val publishedObservation = java.util.concurrent.atomic.AtomicReference(PublishedObservation())
    private val browserSessionRef = lazy { browserSession ?: AgentBrowserSession() }
    private val retainVirtualScreen = AtomicBoolean(false)
    private val virtualRouting = VirtualScreenRoutingPolicy(VirtualScreenSession.isOwnedBy(virtualScreenOwner))
    private val primaryObserved = AtomicBoolean(false)
    @Volatile private var virtualGuiGeneration: Long? = null
    private val fallbackLock = Any()
    private var fallbackDeclined: MainScreenFallbackDecision? = null
    private var primaryApprovalFromAppConflict = false
    private val virtualUiTools by lazy { VirtualScreenUiTools(context, virtualScreenOwner, { closed.get() || isRunCancelled() },
        { args -> textResult(launchApp(args)) }, { args -> textResult(openUri(args)) }, browserRunId, guiTurns) }
    private val deviceController = RootShellDeviceController(logger, screenshotExcludedPackages, rootAvailable)
    private val rootCommandExecutor = BoundedRootCommandExecutor(logger, rootAvailable = rootAvailable)
    private val structuredDeviceTools = AgentStructuredDeviceTools(
        context = context,
        logger = logger,
        root = rootCommandExecutor,
        rootAvailable = rootAvailable,
        foregroundAction = ::executeForegroundIntent,
    )
    private val imageTools = AgentImageTools(context, rootCommandExecutor, rootAvailable, imageBudgetProvider)
    private val webTools = AgentWebTools(
        transport = WebHttpTransport(AgentHttpClient.client),
        localNetworkAccess = { LocalNetworkPermission.accessState(context).name.lowercase(Locale.ROOT) },
        runtimeConfig = { runBlocking { WebToolsSettingsRepository.resolveRuntimeConfig(context) } },
    )
    val terminalExecutionContext = LinuxEnvironmentSettingsRepository.current(context).terminalEnvironment.let { environment ->
        TerminalExecutionContext(
            linuxEnvironment = environment,
            linuxRootfsPath = LinuxEnvironmentPaths.rootfsDir(context, checkNotNull(environment.linuxDistribution)).absolutePath,
            sharedMounts = SharedFolderMounts.current(),
        )
    }
    private val terminalController = RootShellTerminalController(
        logger = logger,
        rootAvailable = rootAvailable,
        executionContext = terminalExecutionContext,
        backgroundJobs = TerminalRuntime.backgroundJobs(context),
        detachedSupervisor = DetachedTaskSupervisor(
            logger = logger,
            recordsFile = DetachedTaskSupervisor.defaultRecordsFile(context),
            linuxRootfsPath = terminalExecutionContext.linuxRootfsPath,
            linuxSharedMountsProvider = { SharedFolderMounts.current() },
            rootAvailable = rootAvailable,
        ),
        linuxSharedMountsProvider = { SharedFolderMounts.current() },
    )
    private val appLaunchTools = AppLaunchTools(::requireContext)
    private val skillTools = AgentSkillTools(
        skillIndexService = skillIndexService,
        skillLoader = skillLoader,
        skillResourceReader = skillResourceReader,
        githubSkillSource = githubSkillSource,
        skillPackageInstaller = skillPackageInstaller,
        runAvailableSkillIds = runAvailableSkillIds,
        pendingSkillConflict = pendingSkillConflict,
        isClosed = closed::get,
    )

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        MainScreenFallbackApproval.cancelOwner(browserRunId)
        val cancelled = isRunCancelled()
        VirtualScreenSession.releaseRun(virtualScreenOwner, browserRunId, retainVirtualScreen.get() && !cancelled, cancelled)
        publishedObservation.set(PublishedObservation())
        if (browserSessionRef.isInitialized()) browserSessionRef.value.interruptAgentAction(browserRunId)
        webTools.close()
        terminalController.interruptAll()
        deviceController.close()
        rootCommandExecutor.close()
        skillTools.close()
        guiControl?.close()
    }

    fun capabilitiesForRun(capabilities: AgentToolCapabilities): AgentToolCapabilities =
        if (virtualRouting.target != VirtualScreenRoutingPolicy.Target.VIRTUAL_SCREEN) capabilities.copy(virtualScreenEnabled = false)
        else capabilities.copy(virtualUiTreeAvailable = !virtualUiTools.uiTreeUnavailable)

    fun retainVirtualScreenOnSuccess() { retainVirtualScreen.set(true) }

    private fun handleVirtualResult(name: String, result: AgentModelClient.ToolResult): AgentModelClient.ToolResult = synchronized(fallbackLock) {
        val response = JSONObject(result.content)
        val reason = response.optString("code")
        if (!allowMainScreenFallback || response.optBoolean("ok") ||
            reason !in VirtualScreenRoutingPolicy.fallbackErrors) return@synchronized result
        val appConflict = reason == "APP_ALREADY_RUNNING"
        // Strict virtual routing may still recover an app conflict by restarting it in
        // the virtual display or by cancelling; it must never enter the main-screen path.
        if (virtualRouting.requiresVirtual && !appConflict) return@synchronized result
        fun permitted(): Boolean = virtualScreenSettings().let { it.virtualScreenEnabled && (appConflict || it.virtualScreenFallbackEnabled) }
        if (!permitted() || closed.get() || fallbackDeclined != null) return@synchronized result
        fun restartApp(): AgentModelClient.ToolResult {
            if (!permitted() || closed.get() || isRunCancelled() || !deviceDirectToolsEnabled()) {
                return textResult(errorResult("DISPLAY_CANCELLED", "任务或灵屏许可已失效，未停止应用"))
            }
            val restart = JSONObject().put("action", "launch").put("component", response.optString("component"))
                .put("uri", response.optString("uri")).put("restartApp", true)
            val restarted = virtualUiExecutor?.invoke("virtual_screen", restart)
                ?: VirtualScreenSession.execute(context, virtualScreenOwner, restart, { closed.get() || isRunCancelled() }, browserRunId, appRestartApproved = true)
            VirtualScreenSession.recordOperation(virtualScreenOwner, browserRunId, "launch_app", JSONObject(restarted.content).optBoolean("ok"))
            return restarted
        }
        if (appConflict && virtualScreenSettings().virtualScreenAutoRestartApps) return@synchronized restartApp()
        if (virtualRouting.usesPrimary) return@synchronized primarySwitchResult()
        val decision = fallbackApproval?.invoke(name, reason) ?: MainScreenFallbackApproval.request(
            context, browserRunId, name, reason, { closed.get() || isRunCancelled() }, ::permitted,
        )
        if (virtualRouting.requiresVirtual && !appConflict) return@synchronized result
        if (appConflict && decision == MainScreenFallbackDecision.RESTART_VIRTUAL) return@synchronized restartApp()
        if (appConflict && decision == MainScreenFallbackDecision.TASK_CANCELLED) {
            onVirtualTaskCancelled()
            close()
            return@synchronized textResult(errorResult("DISPLAY_CANCELLED", "用户已取消本次任务，未操作主屏或停止应用"))
        }
        // ALLOWED is the legacy primary-screen handoff; strict virtual runs reject it.
        if (virtualRouting.requiresVirtual) return@synchronized result
        if (decision != MainScreenFallbackDecision.ALLOWED) {
            fallbackDeclined = decision
            return@synchronized AgentModelClient.ToolResult(JSONObject().put("ok", false)
                .put("code", "MAIN_SCREEN_FALLBACK_${decision.name}").put("virtual_error", reason)
                .put("message", if (decision == MainScreenFallbackDecision.UNAVAILABLE)
                    "无法显示授权通知，请检查 Eta 通知权限及主屏回退授权通知渠道；本次未操作主屏。"
                    else "主屏回退未获允许，本次未操作主屏；拒绝、超时或取消不会自动重试。").toString())
        }
        if (!permitted() || closed.get() || isRunCancelled() || !deviceDirectToolsEnabled()) {
            return@synchronized textResult(errorResult("MAIN_SCREEN_FALLBACK_DISABLED", "回退许可或任务已失效，本次未操作主屏"))
        }
        // Approval changes the run's route, never replays virtual coordinates or node handles.
        VirtualScreenSession.closeOwner(virtualScreenOwner)
        invalidateGuiObservations()
        primaryObserved.set(false)
        primaryApprovalFromAppConflict = appConflict
        virtualRouting.approvePrimary()
        onMainScreenFallback()
        primarySwitchResult()
    }

    private fun primarySwitchResult() = AgentModelClient.ToolResult(JSONObject().put("ok", false).put("code", "UI_DISPLAY_SWITCHED")
            .put("display", "primary").put("requires_observation", true)
            .put("message", "用户已通过通知允许本次任务改用主屏。刚才的操作没有重放；需要时重新启动应用，并调用 observe_screen 获取主屏的新观察后再操作。").toString())

    override fun execute(toolCall: AgentModelClient.ToolCall): AgentModelClient.ToolResult {
        if (closed.get() || isRunCancelled()) throw AgentRunCancelledException()
        val control = guiControl
        return if (control != null && AgentToolRequirements.requiresGuiControl(toolCall.name)) {
            control.withAction { generation -> executeLocal(toolCall, generation) }
        } else {
            executeLocal(toolCall, null)
        }
    }

    private fun executeLocal(toolCall: AgentModelClient.ToolCall, guiGeneration: Long?): AgentModelClient.ToolResult {
        val rawAction = if (toolCall.name == "virtual_screen") runCatching {
            JSONObject(toolCall.argumentsJson).optString("action")
        }.getOrNull() else null
        val action = AgentToolRequirements.requiresFreshObservation(toolCall.name) ||
            rawAction in setOf("tap", "long_press", "touch", "swipe", "text", "key", "back")
        val observe = toolCall.name == "observe_screen" || rawAction == "observe"
        if (!action && !observe) return dispatchLocal(toolCall, guiGeneration)
        if (action) {
            if (guiTurns.stopped) return stoppedGui()
            guiTurns.startAction(SystemClock.elapsedRealtime())
        }
        val result = dispatchLocal(toolCall, guiGeneration)
        val json = runCatching { JSONObject(result.content) }.getOrNull() ?: return result
        val ok = json.optBoolean("ok")
        val code = json.optString("code")
        if (ok && (observe || json.has("after"))) guiTurns.published(SystemClock.elapsedRealtime())
        if (action) {
            guiTurns.finishAction(ok, code)
            if (guiTurns.stopped) {
                invalidateGuiObservations()
                return stoppedGui()
            }
            if (code == "ACTION_OUTCOME_UNKNOWN" || json.optString("submit_error") == "ACTION_OUTCOME_UNKNOWN") {
                invalidateGuiObservations()
                return result.copy(content = json.put("retryable", false).put("requires_observation", true)
                    .put("next_step", "结果未知，禁止重试；仅重新观察核实结果。").toString())
            }
            if (code.startsWith("STALE_") || code in setOf("GUI_REFRESH_FAILED", "IDENTITY_CHANGED", "SERVICE_RECONNECTED")) {
                invalidateGuiObservations()
                return result.copy(content = json.put("requires_observation", true)
                    .put("next_step", "调用 observe_screen(include_ui_tree=true,max_nodes=120)，坐标操作请加 include_screenshot=true；重新判断唯一目标，禁止重放旧坐标或节点。").toString())
            }
        }
        return result
    }

    private fun stoppedGui() = textResult(JSONObject().put("ok", false).put("code", "GUI_OBSERVATION_CIRCUIT_OPEN")
        .put("retryable", false).put("message", "连续三次无法验证目标，本次运行已停止 GUI 动作。请释放 GUI，告知用户接管或稍后重启任务；不要循环观察或重试。")
        .toString())

    private fun dispatchLocal(
        toolCall: AgentModelClient.ToolCall,
        guiGeneration: Long?,
    ): AgentModelClient.ToolResult =
        runCatching {
            if (closed.get() || isRunCancelled()) throw AgentRunCancelledException()
            val args = JSONObject(toolCall.argumentsJson.ifBlank { "{}" })
            if (!isToolEnabled(toolCall.name)) {
                return@runCatching AgentModelClient.ToolResult(
                    content = errorResult("TOOL_DISABLED", "工具 ${toolCall.name} 已在工具列表中关闭，本次未执行"),
                    sensitive = AgentSensitiveToolPolicy.isSensitive(toolCall.name),
                )
            }
            // 非 GUI 的高危动作同样要先过审批：删系统目录、格式化、改 /system 这些
            // 破坏力不比误点「确认支付」小，而它们原先完全绕过了审批。
            io.github.mangi.eta.agent.display.dashboard.AgentConfirmGuard
                .inspectTool(context, toolCall.name, args, browserRunId)
                ?.let { draft ->
                    return@runCatching textResult(
                        io.github.mangi.eta.agent.display.dashboard.AgentConfirmGuard.blockedResult(draft),
                    )
                }
            val virtualSettings = if (toolCall.name in VirtualScreenRoutingPolicy.uiTools || toolCall.name in setOf("virtual_screen", "launch_app", "lingscreen_open_app", "present_to_user")) virtualScreenSettings() else null
            val virtualUi = virtualRouting.shouldRoute(toolCall.name, virtualSettings?.virtualScreenEnabled == true) &&
                toolCall.name != "open_uri"
            if (virtualRouting.usesPrimary && virtualSettings != null) {
                if (!virtualSettings.virtualScreenEnabled || (!primaryApprovalFromAppConflict && !virtualSettings.virtualScreenFallbackEnabled)) {
                    return@runCatching textResult(errorResult("MAIN_SCREEN_FALLBACK_DISABLED", "本次主屏回退许可已关闭，后续界面操作停止"))
                }
                if (!primaryObserved.get() && toolCall.name !in VirtualScreenRoutingPolicy.allowedBeforePrimaryObservation) {
                    return@runCatching textResult(errorResult("MAIN_SCREEN_OBSERVATION_REQUIRED", "切换屏幕后必须先调用 observe_screen；旧灵屏坐标和节点不能用于主屏"))
                }
            }
            if (virtualUi && virtualSettings?.virtualScreenEnabled != true) {
                return@runCatching textResult(errorResult("VIRTUAL_SCREEN_DISABLED", "本次运行已使用灵屏；权限关闭后不切换主屏"))
            }
            if (virtualUi && !io.github.mangi.eta.agent.display.UnifiedCanvasTransportPolicy.available(rootAvailable(), lsposedAvailable())) {
                deviceToolPermissionError("virtual_screen")?.let { return@runCatching it }
                return@runCatching handleVirtualResult(toolCall.name, textResult(errorResult("CANVAS_BACKEND_UNAVAILABLE", "后台画布需要已授权 Root 或活动系统 Hook；本次未操作主屏")))
            }
            if (AgentToolRequirements.find(toolCall.name) != null &&
                AgentToolRequirements.rootDenied(toolCall.name, args, rootAvailable(),
                    hookCanvasAvailable = lsposedAvailable(), virtualRoute = virtualUi)
            ) {
                if (toolCall.name == "virtual_screen" && args.optString("action") != "close") {
                    deviceToolPermissionError("virtual_screen")?.let { return@runCatching it }
                    return@runCatching handleVirtualResult(toolCall.name, textResult(errorResult("ROOT_REQUIRED", "灵屏需要 Root 授权")))
                }
                return@runCatching textResult(errorResult("ROOT_REQUIRED", "此操作需要 Root 授权，本次未执行"))
            }
            deviceToolPermissionError(toolCall.name)?.let { return@runCatching it }
            if (virtualUi) deviceToolPermissionError("virtual_screen")?.let { return@runCatching it }
            memoryToolPermissionError(toolCall.name)?.let { return@runCatching it }
            if (virtualUi && guiGeneration != null && virtualGuiGeneration != guiGeneration &&
                AgentToolRequirements.requiresFreshObservation(toolCall.name)) {
                return@runCatching textResult(errorResult(
                    "NO_OBSERVATION", "手机操作权已变化，请先调用 observe_screen 获取灵屏的新观察",
                ))
            }
            if (!virtualUi && toolCall.name != "virtual_screen" && guiGeneration != null && publishedObservation.get().generation != guiGeneration) {
                publishedObservation.set(PublishedObservation())
                if (AgentToolRequirements.requiresFreshObservation(toolCall.name)) {
                    return@runCatching textResult(
                        errorResult(
                            "NO_OBSERVATION",
                            "手机操作权已变化，请先调用 observe_screen 重新观察，再操作当前页面",
                        ),
                    )
                }
            }
            if (toolCall.name == "virtual_screen" && args.optString("action") in
                setOf("tap", "long_press", "touch", "swipe", "key", "text", "back") &&
                (virtualRouting.target != VirtualScreenRoutingPolicy.Target.VIRTUAL_SCREEN ||
                    (guiGeneration != null && virtualGuiGeneration != guiGeneration))) {
                return@runCatching textResult(errorResult("NO_OBSERVATION", "请先在本次 GUI 租约内观察目标灵屏"))
            }
            val preparation = if (virtualUi) {
                beforeToolExecution("virtual_screen")
            } else if (AgentToolRequirements.hasForegroundIntentFallback(toolCall.name) ||
                toolCall.name in setOf("launch_app", "open_uri", "lingscreen_open_app")) {
                ToolExecutionDecision.Allow
            } else {
                beforeToolExecution(toolCall.name)
            }
            if (toolCall.name in AgentTaskTools.names) {
                if (!memoryWritable) return@runCatching textResult(errorResult("TASKS_READ_ONLY", "角色会话不能管理自动任务"))
            }
            when (val decision = preparation) {
                ToolExecutionDecision.Allow -> Unit
                is ToolExecutionDecision.Reject -> {
                    if (decision.code.startsWith("ACCESSIBILITY_")) invalidateGuiObservations()
                    return@runCatching textResult(
                        errorResult(
                            code = decision.code,
                            message = decision.message,
                        ),
                    )
                }
            }
            if (virtualUi) {
                if (!VirtualScreenSession.prepareForRun(virtualScreenOwner, browserRunId)) {
                    return@runCatching textResult(errorResult("DISPLAY_BUSY", "灵屏正被其他任务使用"))
                }
                val result = virtualUiExecutor?.invoke(toolCall.name, args) ?: virtualUiTools.execute(toolCall.name, args)
                if (toolCall.name == "observe_screen" && JSONObject(result.content).optBoolean("ok")) {
                    virtualGuiGeneration = guiGeneration
                }
                VirtualScreenSession.recordOperation(virtualScreenOwner, browserRunId, toolCall.name, JSONObject(result.content).optBoolean("ok"))
                return@runCatching handleVirtualResult(toolCall.name, result)
            }
            if (toolCall.name in setOf("press_key", "scroll")) {
                freshMain(args, currentActiveDisplayId(),
                    visual = toolCall.name == "scroll" && publishedObservation.get().risk?.frame != null)
            } else if (toolCall.name in setOf("type_text", "input_text", "paste_text", "replace_text", "clear_text") &&
                (args.optNullableInt("index") == null || toolCall.name == "paste_text" ||
                    toolCall.name == "input_text" && !args.optString("mode").equals("replace", true))) {
                freshMain(args, currentActiveDisplayId()).target()
            }
            when (toolCall.name) {
                "virtual_screen" -> {
                    if (!VirtualScreenSession.prepareForRun(virtualScreenOwner, browserRunId)) {
                        textResult(errorResult("DISPLAY_BUSY", "灵屏正被其他任务使用"))
                    } else {
                        val action = args.optString("action")
                        val result = VirtualScreenSession.execute(context, virtualScreenOwner, args,
                            { closed.get() || isRunCancelled() }, browserRunId, rawAgentCall = true, validityMs = guiTurns.validityMs)
                        if (JSONObject(result.content).optBoolean("ok")) {
                            if (action == "close" && virtualRouting.target == VirtualScreenRoutingPolicy.Target.VIRTUAL_SCREEN) {
                                virtualRouting.invalidate(); invalidateGuiObservations()
                            } else if (action in setOf("create", "launch", "observe", "probe", "switch_task")) {
                                if (virtualRouting.target != VirtualScreenRoutingPolicy.Target.VIRTUAL_SCREEN) {
                                    virtualRouting.selectVirtual(); invalidateGuiObservations(clearSession = action != "observe")
                                }
                                if (action == "observe") virtualGuiGeneration = guiGeneration
                            }
                        }
                        if (action in setOf("tap", "long_press", "touch", "swipe", "text", "key", "back", "launch", "switch_task") &&
                            JSONObject(result.content).optString("code") != "NEED_CONFIRM") {
                            // Raw actions and normal tools share observation invalidation and GUI ownership.
                            virtualRouting.invalidate()
                            invalidateGuiObservations()
                        }
                        if (action == "close") result else handleVirtualResult(toolCall.name, result)
                    }
                }
                in AgentTaskTools.names -> AgentModelClient.ToolResult(AgentTaskTools(context).execute(toolCall.name, args), sensitive = true)
                "ask_user" -> textResult(askUser(args))
                "get_current_context" -> textResult(DeviceContextTool.current(context))
                "search_apps" -> textResult(appLaunchTools.searchApps(args))
                "launch_app" -> textResult(launchApp(args))
                "lingscreen_open_app" -> textResult(launchApp(JSONObject(args.toString()).put("display", "virtual")))
                "present_to_user" -> textResult(presentToUser(args))
                "open_uri" -> textResult(openUri(args))
                "browser_use" -> browserUse(args, toolCall.id)
                "web_search", "fetch_url" -> {
                    if (!browserToolsEnabled()) textResult(errorResult("BROWSER_TOOLS_DISABLED", "请先启用网页搜索、读取与浏览器工具"))
                    else textResult(webTools.execute(toolCall.name, args))
                }
                "observe_screen" -> observeScreen(args, guiGeneration).also { result ->
                    if (virtualRouting.usesPrimary && JSONObject(result.content).optBoolean("ok")) primaryObserved.set(true)
                }
                "release_gui" -> {
                    virtualRouting.invalidate()
                    invalidateGuiObservations()
                    guiControl?.release()
                    VirtualScreenSession.releaseGui(virtualScreenOwner, browserRunId)
                    textResult(JSONObject().put("ok", true).put("tool", "release_gui").toString())
                }
                "tap" -> afterAction(tap(args))
                "tap_area" -> afterAction(tapArea(args))
                "tap_smart" -> textResult(
                    errorResult(
                        "VIRTUAL_ONLY",
                        "当前未路由到灵屏，未点击。要在灵屏操作，请先 launch_app(display=virtual)，再 observe_screen 确认 canvas=virtual 和目标应用；在主屏请用同次观察的 tap_element 或 tap_area。",
                    ).let { JSONObject(it).put("virtual_screen_routed", false).toString() }
                )
                "tap_element" -> afterAction(tapElement(args))
                "long_press" -> afterAction(longPress(args))
                "long_press_element" -> afterAction(longPressElement(args))
                "swipe" -> afterAction(swipe(args))
                "scroll" -> afterAction(deviceController.scroll(args.optString("direction"), args.optString("amount"), currentActiveDisplayId()))
                "scroll_element" -> afterAction(scrollElement(args))
                "type_text" -> afterAction(typeText(args))
                // 旧会话或旧入口仍可能请求这些工具名；保留执行路径，但不再出现在模型目录里。
                "input_text" -> afterAction(inputText(args))
                "replace_text" -> afterAction(replaceText(args))
                "clear_text" -> afterAction(clearText(args))
                "set_clipboard" -> textResult(setClipboard(args))
                "get_clipboard" -> textResult(getClipboard())
                "paste_text" -> afterAction(pasteText(args))
                "press_key" -> afterAction(deviceController.pressKey(args.optString("button"), currentActiveDisplayId()))
                "wait" -> textResult(deviceController.waitMs(args.optInt("duration_ms", 1_000)))
                "wait_for_text" -> textResult(waitForText(args))
                "wait_for_package" -> textResult(waitForPackage(args))
                "open_system_panel" -> {
                    val response = deviceController.openSystemPanel(args.optString("panel"))
                    if (response.isOkJson()) virtualRouting.selectMain()
                    invalidateGuiObservations()
                    textResult(response)
                }
                in DEVICE_TOOL_NAMES ->
                    structuredDeviceTools.execute(toolCall.name, args)
                        ?: textResult(errorResult("UNKNOWN_TOOL", "未知设备工具"))
                "read_image" -> fileVisionTool { imageTools.readImage(args) }
                in AgentTerminalToolCatalog.names -> textResult(
                    terminalTool {
                        if (toolCall.name == "terminal" && args.optString("action").equals("check_root", ignoreCase = true)) {
                            checkRoot()
                        } else {
                            terminalController.executeTool(toolCall.name, args)
                        }
                    },
                )
                in AgentFileToolCatalog.names -> textResult(terminalTool { terminalController.fileTool(toolCall.name, args) })
                "memory_get" -> textResult(memoryGet(args))
                "memory_write" -> textResult(memoryWrite(args))
                "skills_list" -> textResult(skillTools.list(args))
                "skills_read" -> textResult(skillTools.read(args))
                "skills_read_resource" -> textResult(skillTools.readResource(args))
                "skills_list_curated" -> textResult(skillTools.listCurated())
                "skills_inspect_github" -> textResult(skillTools.inspectGitHub(args))
                "skills_install_from_github" -> textResult(skillTools.installFromGitHub(args))
                "skills_manage" -> textResult(skillTools.manage(args, skillAuthoringService, memoryWritable))
                else -> textResult(
                    errorResult(
                        code = "UNKNOWN_TOOL",
                        message = "未知工具：${toolCall.name}",
                    ),
                )
            }
        }.getOrElse { throwable ->
            if (throwable is AgentRunCancelledException) throw throwable
            textResult(
                errorResult(
                    code = when (throwable) {
                        is GuiObservationFailure -> throwable.code
                        is InvalidToolArgumentException, is JSONException -> "INVALID_ARGUMENT"
                        is DeviceControlUnavailableException -> "ACCESSIBILITY_UNAVAILABLE"
                        is ActiveDisplayUnavailableException -> "DISPLAY_UNAVAILABLE"
                        else -> "TOOL_ERROR"
                    },
                    message = throwable.message ?: throwable.javaClass.simpleName,
                ),
            )
        }.let { result ->
            if (result.sensitive || !AgentSensitiveToolPolicy.isSensitive(toolCall.name)) {
                result
            } else {
                result.copy(sensitive = true)
            }
        }

    private fun executeForegroundIntent(toolName: String, action: () -> JSONObject): JSONObject {
        fun execute(): JSONObject {
            if (closed.get() || isRunCancelled()) throw AgentRunCancelledException()
            if (!isToolEnabled(toolName)) {
                return JSONObject(errorResult("TOOL_DISABLED", "工具 $toolName 已在工具列表中关闭，本次未执行"))
            }
            if (virtualRouting.requiresVirtual) return JSONObject(strictVirtualError())
            deviceToolPermissionError(toolName)?.let { return JSONObject(it.content) }
            return when (val decision = beforeToolExecution(toolName)) {
                ToolExecutionDecision.Allow -> {
                    invalidateGuiObservations()
                    action()
                }
                is ToolExecutionDecision.Reject -> JSONObject(errorResult(decision.code, decision.message))
            }
        }
        return guiControl?.withAction { execute() } ?: execute()
    }

    // Reapply live category gates before releasing a previously captured result page.
    fun canReadCapturedResult(toolName: String): Boolean {
        if (closed.get() || isRunCancelled() || !isToolEnabled(toolName)) return false
        return when (toolName) {
            in AgentTerminalToolCatalog.names, in AgentFileToolCatalog.names -> terminalToolsEnabled()
            "web_search" -> browserToolsEnabled()
            "get_logcat", "search_files" -> deviceToolPermissionError(toolName) == null
            else -> false
        }
    }

    private fun deviceToolPermissionError(
        toolName: String,
    ): AgentModelClient.ToolResult? {
        val error = when {
            toolName in DEVICE_DIRECT_TOOL_NAMES && !deviceDirectToolsEnabled() ->
                "DEVICE_DIRECT_TOOLS_DISABLED" to "请先启用设备直达工具"
            toolName in DEVICE_SENSITIVE_READ_TOOL_NAMES && !deviceSensitiveReadToolsEnabled() ->
                "DEVICE_SENSITIVE_READ_TOOLS_DISABLED" to "请先允许读取敏感设备信息"
            toolName in DEVICE_SENSITIVE_ACTION_TOOL_NAMES && !deviceSensitiveActionToolsEnabled() ->
                "DEVICE_SENSITIVE_ACTION_TOOLS_DISABLED" to "请先允许敏感设备操作"
            else -> null
        } ?: return null
        return AgentModelClient.ToolResult(
            content = errorResult(error.first, error.second),
            sensitive = toolName in DEVICE_SENSITIVE_READ_TOOL_NAMES ||
                toolName in DEVICE_SENSITIVE_ACTION_TOOL_NAMES,
        )
    }

    private fun terminalTool(block: () -> String): String {
        if (!terminalToolsEnabled()) {
            return errorResult("TERMINAL_TOOLS_DISABLED", "请先启用终端/文件工具")
        }
        return block()
    }

    private fun fileVisionTool(block: () -> AgentModelClient.ToolResult): AgentModelClient.ToolResult {
        if (!terminalToolsEnabled()) {
            return textResult(errorResult("TERMINAL_TOOLS_DISABLED", "请先启用终端/文件工具"))
        }
        return block()
    }

    private fun memoryToolPermissionError(toolName: String): AgentModelClient.ToolResult? {
        if (toolName == "memory_write" && !memoryWritable) {
            return AgentModelClient.ToolResult(
                content = errorResult("REAL_MEMORY_READ_ONLY", "角色会话的现实记忆只读；剧情请使用角色记忆工具"),
                sensitive = true,
            )
        }
        if (toolName !in MEMORY_TOOL_NAMES || memoryToolsEnabled()) return null
        return AgentModelClient.ToolResult(
            content = errorResult("MEMORY_DISABLED", "记忆已在设置中关闭"),
            sensitive = true,
        )
    }

    private fun memoryGet(args: JSONObject): String = try {
        val result = AgentMemoryRepository.read(
            query = args.optString("query").takeIf(String::isNotBlank),
            startLine = args.optInt("start_line", 1),
            maxChars = args.optInt("max_chars", 12_000),
        )
        JSONObject()
            .put("ok", true)
            .put("revision", result.snapshot.revision)
            .put("bytes", result.snapshot.byteSize)
            .put("line_count", result.snapshot.lineCount)
            .put("start_line", result.startLine ?: JSONObject.NULL)
            .put("end_line", result.endLine ?: JSONObject.NULL)
            .put("matched_lines", result.matchedLines)
            .put("has_more", result.hasMore)
            .put("content", result.content)
            .toString()
    } catch (failure: AgentMemoryException) {
        errorResult(failure.code, failure.message ?: "记忆读取失败")
    }

    private fun memoryWrite(args: JSONObject): String = try {
        val revision = args.getString("revision")
        val mutation = when (args.getString("mode")) {
            "replace_range" -> AgentMemoryMutation.ReplaceRange(
                revision = revision,
                startLine = args.getInt("start_line"),
                endLine = args.getInt("end_line"),
                content = args.requiredText("content"),
            )
            "append" -> AgentMemoryMutation.Append(
                revision = revision,
                content = args.requiredText("content"),
            )
            "clear" -> AgentMemoryMutation.Clear(revision)
            else -> error("不支持的记忆写入模式")
        }
        when (val result = AgentMemoryRepository.mutate(mutation)) {
            is AgentMemoryWriteResult.Success -> JSONObject()
                .put("ok", true)
                .put("revision", result.snapshot.revision)
                .put("bytes", result.snapshot.byteSize)
                .put("line_count", result.snapshot.lineCount)
                .also { io.github.mangi.eta.agent.automation.AgentTaskScheduler.publish(context, "memory_updated", result.snapshot.revision) }
                .toString()
            is AgentMemoryWriteResult.Conflict -> JSONObject()
                .put("ok", false)
                .put("code", "MEMORY_CONFLICT")
                .put("message", "记忆已发生变化，请先调用 memory_get 获取最新内容")
                .put("revision", result.snapshot.revision)
                .put("bytes", result.snapshot.byteSize)
                .put("line_count", result.snapshot.lineCount)
                .toString()
        }
    } catch (failure: AgentMemoryException) {
        errorResult(failure.code, failure.message ?: "记忆写入失败")
    }

    private fun browserUse(args: JSONObject, toolCallId: String): AgentModelClient.ToolResult {
        if (!browserToolsEnabled()) {
            return textResult(errorResult("BROWSER_TOOLS_DISABLED", "请先启用网页浏览工具"))
        }
        val result = browserSessionRef.value.execute(
            context = context,
            args = args,
            runId = browserRunId,
            toolCallId = toolCallId,
            checkCancellation = { if (closed.get() || isRunCancelled()) throw AgentRunCancelledException() },
        )
        return AgentModelClient.ToolResult(
            content = result.content,
            images = result.images.map { image ->
                AgentModelClient.ModelImage(
                    reference = image.dataUrl,
                    mimeType = image.mimeType,
                    bytes = image.bytes,
                    width = image.width,
                    height = image.height,
                    source = "agent_browser",
                    preserveOriginal = true,
                )
            },
        )
    }

    private fun currentActiveDisplayId(): Int {
        if (virtualRouting.target == VirtualScreenRoutingPolicy.Target.VIRTUAL_SCREEN) throw ActiveDisplayUnavailableException()
        check(virtualRouting.target == VirtualScreenRoutingPolicy.Target.MAIN) { "DISPLAY_UNAVAILABLE" }
        return Display.DEFAULT_DISPLAY
    }

    private fun checkCancellation() {
        if (closed.get() || isRunCancelled() || Thread.currentThread().isInterrupted) throw AgentRunCancelledException()
    }

    private fun invalidateGuiObservations(clearSession: Boolean = true) {
        publishedObservation.set(PublishedObservation())
        virtualGuiGeneration = null
        virtualUiTools.invalidateObservation()
        if (clearSession) VirtualScreenSession.invalidateObservation(virtualScreenOwner, browserRunId)
    }

    private fun publishObservation(observation: PublishedObservation) {
        checkCancellation()
        publishedObservation.set(observation)
        if (closed.get() || isRunCancelled() || Thread.currentThread().isInterrupted) {
            publishedObservation.compareAndSet(observation, PublishedObservation())
            throw AgentRunCancelledException()
        }
    }

    private fun observeScreen(args: JSONObject, generation: Long?): AgentModelClient.ToolResult {
        publishedObservation.set(PublishedObservation())
        val startedAt = SystemClock.elapsedRealtime()
        val options = AgentScreenObservationContract.resolve(args)
        val displayId = currentActiveDisplayId()
        val observation = screenObservationProvider?.invoke(options)
            ?: deviceController.observe(
                includeScreenshot = options.includeScreenshot,
                includeUiTree = options.includeUiTree,
                maxNodes = options.maxNodes,
                displayId = displayId,
            )
        publishObservation(
            PublishedObservation(
                elements = observation.elementObservation,
                coordinateSpace = observation.coordinateSpace,
                generation = generation.takeIf { JSONObject(observation.content).optBoolean("ok") },
                risk = if (JSONObject(observation.content).optBoolean("ok") &&
                    (observation.image != null || observation.elementObservation != null)) riskObservation(observation, displayId) else null,
            ),
        )
        logger.debug {
            "Agent local tool action=observe_screen outcome=completed " +
                "display=$displayId observation=${observation.elementObservation?.id} " +
                "nodes=${observation.elementObservation?.nodes?.size ?: 0} " +
                "image=${observation.image?.bytes ?: 0} elapsed_ms=${SystemClock.elapsedRealtime() - startedAt} " +
                "coordinate=${observation.coordinateSpace?.summary()}"
        }
        return AgentModelClient.ToolResult(
            content = JSONObject(observation.content).also { response ->
                publishedObservation.get().risk?.let { response.put("observation_id", it.id) }
            }.toString(),
            images = listOfNotNull(observation.image)
        )
    }

    /**
     * 成功的 GUI 动作附带一次轻量观察：只读 UI 树、不截图，节点数减半。
     * 模型据此确认动作生效并直接用新的 observation_id 继续操作，不必再单独 observe_screen；
     * 失败或结果未知的动作不附带，保持"先重新观察"的既有约束。
     */
    private fun afterAction(raw: String): AgentModelClient.ToolResult {
        checkCancellation()
        val result = runCatching { JSONObject(raw) }.getOrNull()
        if (result == null || !result.optBoolean("ok")) return textResult(raw)
        val before = publishedObservation.get().elements
        val after = runCatching {
            val displayId = currentActiveDisplayId()
            screenObservationProvider?.invoke(AFTER_ACTION_OPTIONS)
                ?: deviceController.observe(
                    includeScreenshot = false,
                    includeUiTree = true,
                    maxNodes = AFTER_ACTION_OPTIONS.maxNodes,
                    displayId = displayId,
                )
        }.getOrElse { throwable ->
            publishedObservation.set(PublishedObservation())
            checkCancellation()
            if (throwable is AgentRunCancelledException) throw throwable
            logger.debug { "Agent local tool after-action observation failed: type=${throwable.javaClass.simpleName}" }
            RootShellDeviceController.Observation(
                content = JSONObject()
                    .put("ok", false)
                    .put("ui_tree_status", "query_failed")
                    .put("code", if (throwable is ActiveDisplayUnavailableException) "DISPLAY_UNAVAILABLE" else "OBSERVATION_FAILED")
                    .put("ui_tree_note", "动作已执行，但后续观察失败；旧节点与坐标已失效，请先重新观察，不要重复动作")
                    .toString(),
                image = null,
                coordinateSpace = null,
                elementObservation = null,
            )
        }
        // 新快照取代动作前的快照：旧 index 在界面变化后本就不可靠，继续保留只会让模型误用。
        publishObservation(
            if (after.elementObservation == null) PublishedObservation()
            else publishedObservation.get().copy(elements = after.elementObservation, coordinateSpace = after.coordinateSpace,
                risk = riskObservation(after, currentActiveDisplayId())),
        )
        result.put("after", AgentAfterActionSummary.build(before, after))
        return textResult(result.toString())
    }

    private fun riskObservation(observation: RootShellDeviceController.Observation, displayId: Int): GuiRiskObservation {
        val elements = observation.elementObservation
        require(elements?.accessibilitySnapshot?.displayId?.let { it == displayId } != false) { "DISPLAY_MISMATCH" }
        val dims = observation.coordinateSpace
        val size = if (dims == null) deviceController.screenDimensions(displayId) else dims.screenWidth to dims.screenHeight
        (observation.privateSnapshot ?: elements?.accessibilitySnapshot)?.let { snapshot ->
            require(snapshot.displayId == displayId) { "DISPLAY_MISMATCH" }
            return GuiActionRiskGuard.fromSnapshot(virtualScreenOwner, browserRunId, virtualRouting.revision,
                size.first, size.second, snapshot, publishedLimit = elements?.nodes?.size ?: 0)
                .copy(validityMs = guiTurns.validityMs, frame = observation.frame)
        }
        return GuiRiskObservation(virtualScreenOwner, browserRunId,
            elements?.id ?: java.util.UUID.randomUUID().toString(), displayId, virtualRouting.revision,
            elements?.accessibilitySnapshot?.capturedAtElapsedMs ?: SystemClock.elapsedRealtime(), size.first, size.second,
            elements?.nodes.orEmpty().map { node -> GuiRiskNode(node.index, node.text, node.desc,
                node.bounds.left, node.bounds.top, node.bounds.right, node.bounds.bottom, node.clickable) },
            elements?.packageName.orEmpty(), elements?.windowId)
    }

    private fun checkVisualInput() {
        checkCancellation()
        if (!AgentInjectionGate.isOpen() || UnifiedCanvasFacade.userControlling) {
            throw GuiObservationFailure("USER_TAKEOVER")
        }
    }

    private fun freshMain(args: JSONObject, displayId: Int, visual: Boolean = false): GuiActionRiskGuard.Refresh {
        checkCancellation()
        val original = publishedObservation.get()
        if (original.risk == null) throw GuiObservationFailure("NO_OBSERVATION")
        val (width, height) = deviceController.screenDimensions(displayId)
        val live = GuiActionRiskGuard.refresh(original.risk, virtualScreenOwner, browserRunId, displayId,
            virtualRouting.revision, args.optString("observation_id").takeIf(String::isNotBlank), width, height,
            recapture = if (visual) { _ -> deviceController.recaptureFrame(displayId) } else null)
        if (visual) checkVisualInput() else checkCancellation()
        // Consume even if the driver later throws or returns an unknown outcome. Keep only
        // the old summary for afterAction's diff, never a second injection permit.
        if (displayId != currentActiveDisplayId() || original.risk.routeRevision != virtualRouting.revision ||
            visual && deviceController.screenDimensions(displayId) != (width to height) ||
            !publishedObservation.compareAndSet(original, original.copy(risk = null))) {
            throw GuiObservationFailure("STALE_OBSERVATION")
        }
        return live
    }

    private fun freshNode(args: JSONObject, action: String,
        perform: (RootShellDeviceController.ElementObservation, Int, ScreenPoint) -> String): String {
        val displayId = currentActiveDisplayId()
        val original = requireElementObservation(args) ?: return observationError(args)
        if (original.accessibilitySnapshot?.id != original.id) throw GuiObservationFailure("STALE_WINDOW")
        val index = args.optInt("index", -1)
        val node = original.nodes.singleOrNull { it.index == index }
            ?: return errorResult("INVALID_NODE_INDEX", "观察快照中不存在该节点")
        return clearOverlay(displayId, ScreenPoint(node.centerX, node.centerY)) {
            val live = freshMain(args, displayId)
            val match = live.target(index)
            if (action == "tap_element" || action == "long_press_element") {
                live.reviewTarget(context, action, match)?.let { return@clearOverlay it }
            }
            checkCancellation()
            perform(original.copy(id = live.snapshot.id, accessibilitySnapshot = live.snapshot),
                match.index, ScreenPoint(match.point.x, match.point.y))
        }
    }

    private fun tap(args: JSONObject): String {
        val displayId = currentActiveDisplayId()
        val point = convertPoint(
            x = args.getInt("x"),
            y = args.getInt("y"),
            coordinateSpace = args.optString("coordinate_space"),
            displayId = displayId,
        )
        return clearOverlay(displayId, point) {
            val live = freshMain(args, displayId, visual = true)
            val verified = live.point(point.x, point.y)
            live.reviewPoint(context, "tap", verified)?.let { return@clearOverlay it }
            checkVisualInput()
            if (!CanvasRoutingPolicy.isVirtualDisplay(displayId)) {
                AgentHapticFeedback.perform(context, AgentHapticFeedback.Type.TAP)
            }
            showTap(point.x, point.y, displayId)
            deviceController.tap(point.x, point.y, displayId)
        }
    }

    private fun tapArea(args: JSONObject): String {
        val displayId = currentActiveDisplayId()
        val x1 = args.getInt("x1")
        val y1 = args.getInt("y1")
        val x2 = args.getInt("x2")
        val y2 = args.getInt("y2")
        val coordinateSpace = args.optString("coordinate_space")
        val first = convertPoint(x1, y1, coordinateSpace, displayId)
        val second = convertPoint(x2, y2, coordinateSpace, displayId)
        val point = ScreenPoint(
            x = ((first.x.toLong() + second.x.toLong()) / 2L).toInt(),
            y = ((first.y.toLong() + second.y.toLong()) / 2L).toInt(),
        )
        return clearOverlay(displayId, point) {
            val live = freshMain(args, displayId, visual = true)
            val verified = live.point(point.x, point.y)
            live.reviewPoint(context, "tap_area", verified)?.let { return@clearOverlay it }
            checkVisualInput()
            if (!CanvasRoutingPolicy.isVirtualDisplay(displayId)) {
                AgentHapticFeedback.perform(context, AgentHapticFeedback.Type.TAP)
            }
            showTap(point.x, point.y, displayId)
            deviceController.tap(point.x, point.y, displayId)
        }
    }

    private fun tapElement(args: JSONObject): String = freshNode(args, "tap_element") { observation, index, point ->
        deviceController.tapElement(observation, index).also { result ->
            if (result.isOkJson()) {
                AgentHapticFeedback.perform(context, AgentHapticFeedback.Type.TAP)
                showTap(point.x, point.y, observation.accessibilitySnapshot!!.displayId)
            }
        }
    }

    private fun longPressElement(args: JSONObject): String = freshNode(args, "long_press_element") { observation, index, point ->
        val durationMs = args.optInt("duration_ms", 800)
        deviceController.longPressElement(observation, index, durationMs).also { result ->
            if (result.isOkJson()) {
                AgentHapticFeedback.perform(context, AgentHapticFeedback.Type.LONG_PRESS)
                showLongPress(point.x, point.y, durationMs, observation.accessibilitySnapshot!!.displayId)
            }
        }
    }

    private fun longPress(args: JSONObject): String {
        val displayId = currentActiveDisplayId()
        val point = convertPoint(
            x = args.getInt("x"),
            y = args.getInt("y"),
            coordinateSpace = args.optString("coordinate_space"),
            displayId = displayId,
        )
        val durationMs = args.optInt("duration_ms", 800)
        return clearOverlay(displayId, point) {
            val live = freshMain(args, displayId, visual = true)
            val verified = live.point(point.x, point.y)
            live.reviewPoint(context, "long_press", verified)?.let { return@clearOverlay it }
            checkVisualInput()
            if (!CanvasRoutingPolicy.isVirtualDisplay(displayId)) {
                AgentHapticFeedback.perform(context, AgentHapticFeedback.Type.LONG_PRESS)
            }
            showLongPress(point.x, point.y, durationMs, displayId)
            deviceController.longPress(point.x, point.y, durationMs, displayId)
        }
    }

    private fun swipe(args: JSONObject): String {
        val displayId = currentActiveDisplayId()
        val start = convertPoint(
            x = args.getInt("x1"),
            y = args.getInt("y1"),
            coordinateSpace = args.optString("coordinate_space"),
            displayId = displayId,
        )
        val end = convertPoint(
            x = args.getInt("x2"),
            y = args.getInt("y2"),
            coordinateSpace = args.optString("coordinate_space"),
            displayId = displayId,
        )
        val durationMs = args.optInt("duration_ms", 500)
        return clearOverlay(displayId, start, end) {
            val live = freshMain(args, displayId, visual = true)
            live.point(start.x, start.y, gesture = true)
            live.point(end.x, end.y, gesture = true)
            checkVisualInput()
            if (!CanvasRoutingPolicy.isVirtualDisplay(displayId)) {
                AgentHapticFeedback.perform(context, AgentHapticFeedback.Type.SWIPE)
            }
            showSwipe(start.x, start.y, end.x, end.y, durationMs, displayId)
            deviceController.swipe(
                start.x,
                start.y,
                end.x,
                end.y,
                durationMs,
                displayId,
            )
        }
    }

    private fun scrollElement(args: JSONObject): String = freshNode(args, "scroll_element") { observation, index, _ ->
        deviceController.scrollElement(observation, index, args.optString("direction"), args.optString("amount"))
    }

    /**
     * 统一的文本输入：replace（默认）整体替换为 text，text 为空即清空；append 在光标处插入。
     * 指定 index 时先确认节点来自最近一次观察；不指定时作用于当前输入焦点。
     * submit=true 在写入成功后按输入法回车，用于搜索、发送等提交动作。
     */
    private fun typeText(args: JSONObject): String {
        val displayId = currentActiveDisplayId()
        val text = args.requiredText("text")
        val mode = args.optString("mode", "replace").trim().lowercase(Locale.ROOT).ifBlank { "replace" }
        val written = when (mode) {
            "replace" -> replaceText(args)
            "append" -> {
                if (text.isEmpty()) return errorResult("INVALID_ARGUMENT", "append 模式的 text 不能为空")
                if (args.optNullableInt("index") != null) {
                    return errorResult("INVALID_ARGUMENT", "append 只作用于当前输入焦点；要写入指定输入框请用 mode=replace")
                }
                // 长文本走选区插入加粘贴回退，比逐字键入更稳定。
                if (text.length > TYPE_TEXT_INCREMENTAL_CHARS) pasteText(args) else deviceController.inputText(text, displayId)
            }
            else -> return errorResult("INVALID_ARGUMENT", "mode 只能是 replace 或 append")
        }
        val json = runCatching { JSONObject(written) }.getOrNull() ?: return written
        json.put("tool", "type_text").put("mode", mode)
        if (!json.optBoolean("ok") || !args.optBoolean("submit")) return json.toString()
        val submitted = runCatching { JSONObject(deviceController.pressKey("ENTER", displayId)) }.getOrNull()
        json.put("submitted", submitted?.optBoolean("ok") == true)
        if (submitted?.optBoolean("ok") != true) {
            // 文本已写入但提交失败：整体仍算成功，避免模型重复输入；由 submitted=false 提示单独补按回车或点按钮。
            json.put("submit_error", submitted?.optString("code").orEmpty().ifBlank { "SUBMIT_FAILED" })
        }
        return json.toString()
    }

    private fun inputText(args: JSONObject): String {
        val text = args.requiredText("text")
        if (text.length > 1_000) {
            return errorResult("TEXT_TOO_LONG", "input_text 最多支持 1000 个字符")
        }
        return when (args.optString("mode", "append").lowercase(Locale.ROOT)) {
            "replace" -> replaceText(args)
            "paste" -> pasteText(args)
            else -> deviceController.inputText(text, currentActiveDisplayId())
        }
    }

    private fun replaceText(args: JSONObject): String {
        val text = args.requiredText("text")
        if (args.optNullableInt("index") == null) return deviceController.replaceText(text, null, null, currentActiveDisplayId())
        return freshNode(args, "replace_text") { observation, index, _ ->
            deviceController.replaceText(text, index, observation, currentActiveDisplayId())
        }
    }

    private fun clearText(args: JSONObject): String {
        if (args.optNullableInt("index") == null) return deviceController.clearText(null, null, currentActiveDisplayId())
        return freshNode(args, "clear_text") { observation, index, _ ->
            deviceController.clearText(index, observation, currentActiveDisplayId())
        }
    }

    private fun setClipboard(args: JSONObject): String =
        deviceController.clipboardSet(requireContext(), args.requiredText("text"))

    private fun getClipboard(): String =
        deviceController.clipboardGet(requireContext())

    private fun pasteText(args: JSONObject): String =
        deviceController.pasteText(args.requiredText("text"), currentActiveDisplayId())

    private fun waitForText(args: JSONObject): String =
        deviceController.waitForText(
            text = args.requiredText("text"),
            timeoutMs = args.optInt("timeout_ms", 10_000),
            includeDesc = args.optBoolean("include_desc", true),
            matchMode = args.optString("match", "contains"),
            displayId = currentActiveDisplayId(),
        )

    private fun waitForPackage(args: JSONObject): String =
        deviceController.waitForPackage(
            packageName = args.optString("package_name"),
            timeoutMs = args.optInt("timeout_ms", 10_000),
            displayId = currentActiveDisplayId(),
        )

    /**
     * 坐标系必须显式声明。旧版按"上一次观察是否带截图"隐式切换默认值，模型无从得知，
     * 经常把截图像素当成屏幕像素；缺省时直接报参数错误，让模型在下一步改正。
     */
    private fun convertPoint(
        x: Int,
        y: Int,
        coordinateSpace: String,
        displayId: Int = Display.DEFAULT_DISPLAY,
    ): ScreenPoint {
        val space = publishedObservation.get().coordinateSpace
        val requestedSpace = coordinateSpace.trim().lowercase(Locale.ROOT)
        if (requestedSpace.isBlank()) {
            throw InvalidToolArgumentException(
                "缺少 coordinate_space：看截图定位用 normalized（0–999），坐标来自 ui_nodes 用 screen",
            )
        }
        if (requestedSpace == "normalized") {
            if (x !in 0..NORMALIZED_MAX || y !in 0..NORMALIZED_MAX) {
                throw InvalidToolArgumentException("normalized 坐标必须在 0–$NORMALIZED_MAX 之间：($x,$y)")
            }
            val (width, height) = space?.let { it.screenWidth to it.screenHeight }
                ?: deviceController.screenDimensions(displayId)
            return ScreenPoint(
                x = (x.toLong() * (width - 1) / NORMALIZED_MAX).toInt(),
                y = (y.toLong() * (height - 1) / NORMALIZED_MAX).toInt(),
            )
        }
        if (requestedSpace == "screen") {
            val (width, height) = space?.let { it.screenWidth to it.screenHeight }
                ?: deviceController.screenDimensions(displayId)
            if (x !in 0 until width || y !in 0 until height) {
                throw InvalidToolArgumentException(
                    "屏幕坐标超出范围：($x,$y) not in ${width}x$height",
                )
            }
            return ScreenPoint(x, y)
        }
        if (requestedSpace != "screenshot") {
            throw InvalidToolArgumentException("coordinate_space 只能是 normalized、screen 或 screenshot")
        }
        if (space == null) {
            throw InvalidToolArgumentException(
                "最近一次观察没有附图，没有 screenshot 坐标系；看截图定位请用 normalized，或先带截图重新观察",
            )
        }
        val point = runCatching { space.fromScreenshot(x, y) }
            .getOrElse { throwable ->
                throw InvalidToolArgumentException(
                    throwable.message ?: "截图坐标超出范围",
                )
            }
        return ScreenPoint(point.x, point.y)
    }

    /**
     * 主动提问：把模型的选项翻成统一卡片，交给 [io.github.mangi.eta.agent.display.dashboard.AgentConfirmGuard]，
     * 由它负责暂停 run、落盘、以及用户选完后的回灌。
     */
    private fun askUser(args: JSONObject): String {
        val question = args.optString("question").trim()
        val body = args.optString("body").trim()
        val array = args.optJSONArray("options") ?: JSONArray()
        val options = (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val label = item.optString("label").trim().takeIf { it.isNotBlank() } ?: return@mapNotNull null
            io.github.mangi.eta.agent.display.dashboard.PromptOption(
                id = "opt_" + (index + 1),
                label = label.take(40),
                description = item.optString("description").trim().take(120),
            )
        }
        return io.github.mangi.eta.agent.display.dashboard.AgentConfirmGuard.ask(
            context = context,
            question = question,
            body = body,
            options = options,
            allowMultiple = args.optBoolean("allow_multiple", false),
            runId = browserRunId,
        )
    }

    private fun launchApp(args: JSONObject): String {
        val requested = requestedCanvas(args) ?: return invalidDisplay()
        if (requested == CanvasRoutingPolicy.RequestedDisplay.MAIN && virtualRouting.requiresVirtual) return strictVirtualError()
        pinVirtualIfRequested(requested)
        val app = appLaunchTools.resolveApp(args).let { (app, error) -> app ?: return checkNotNull(error) }
        val context = requireContext()
        val launchIntent = context.packageManager.getLaunchIntentForPackage(app.packageName)
        if (launchIntent == null) {
            return errorResult(
                code = "APP_NOT_LAUNCHABLE",
                message = "应用不可启动或未安装：${app.packageName}"
            )
        }
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        val plan = launchPlan(context, requested, app.packageName)
        routeLaunch("launch_app", requested, plan, launchIntent.component, metadata = {
            put("app_name", app.appName).put("package_name", app.packageName)
                .put("target", "virtual_screen")
            if (!has("launch_status")) put("launch_status", "unconfirmed")
        })?.let { return it }
        launchOnMain("launch_app", context, launchIntent)?.let { return it }
        val finalDisplayId = Display.DEFAULT_DISPLAY
        val finalCanvas = "main"
        val canvasReason = plan.reason

        val verification = AppLaunchVerification.awaitWindow(
            packageName = app.packageName,
            displayId = finalDisplayId,
            query = { remainingMillis ->
                AgentAccessibilityService.current()?.observeNodeSnapshot(
                    maxNodes = 1,
                    displayId = finalDisplayId,
                    includeNodes = false,
                    timeoutMillis = remainingMillis,
                ) ?: AgentAccessibilityService.NodeSnapshotObservation(
                    status = AgentAccessibilityService.NodeSnapshotStatus.SERVICE_UNAVAILABLE,
                    snapshot = null,
                    window = null,
                )
            },
            checkCancellation = ::checkCancellation,
        )
        logger.info(
            "Agent local tool action=launch_app outcome=${verification.launchStatus} " +
                "canvas=$finalCanvas reason=$canvasReason display=$finalDisplayId " +
                "root=${io.github.mangi.eta.agent.device.RootAccess.state.value.status.name.lowercase()} " +
                "lsposed=${lsposedAvailable()}",
        )
        return JSONObject()
            .put("ok", true)
            .put("tool", "launch_app")
            .put("target", "main_screen")
            .put("app_name", app.appName)
            .put("package_name", app.packageName)
            .put("canvas", finalCanvas)
            .put("canvas_reason", canvasReason)
            .put("display_id", finalDisplayId)
            .put("launch_status", verification.launchStatus)
            .put("window_observation", verification.toJson())
            .apply {
                if (!verification.confirmed) {
                    put("note", "启动请求已提交，但尚未确认目标窗口；请先观察当前画布，不要直接重放启动或点击")
                }
            }
            .toString()
    }

    private fun requestedCanvas(args: JSONObject) =
        CanvasRoutingPolicy.RequestedDisplay.parse(args.optString("display", "auto"))

    // A valid explicit virtual request pins the run even if no window can be confirmed.
    // release_gui only releases the lease; successful present_to_user explicitly hands off the route.
    private fun pinVirtualIfRequested(requested: CanvasRoutingPolicy.RequestedDisplay) {
        if (requested == CanvasRoutingPolicy.RequestedDisplay.VIRTUAL) {
            virtualRouting.selectVirtual(strict = true)
            invalidateGuiObservations()
        }
    }

    private fun strictVirtualError() = errorResult("VIRTUAL_SCREEN_REQUIRED", "本次运行已明确选择灵屏；未操作主屏")

    private fun invalidDisplay() = errorResult("INVALID_ARGUMENT", "display 仅支持 auto、virtual 或 main")

    private fun launchPlan(context: Context, requested: CanvasRoutingPolicy.RequestedDisplay, target: String?): CanvasRoutingPolicy.CanvasLaunchPlan {
        val settings = virtualScreenSettings()
        if (requested == CanvasRoutingPolicy.RequestedDisplay.MAIN ||
            (requested == CanvasRoutingPolicy.RequestedDisplay.AUTO && virtualRouting.usesPrimary)) {
            return CanvasRoutingPolicy.CanvasLaunchPlan(CanvasRoutingPolicy.CanvasTarget.MAIN_DISPLAY, "requested_main")
        }
        val effectiveRequest = if (virtualRouting.requiresVirtual) CanvasRoutingPolicy.RequestedDisplay.VIRTUAL else requested
        val explicit = effectiveRequest == CanvasRoutingPolicy.RequestedDisplay.VIRTUAL
        val continuingVirtual = virtualRouting.target == VirtualScreenRoutingPolicy.Target.VIRTUAL_SCREEN
        if (!settings.virtualScreenEnabled && (explicit || continuingVirtual)) {
            return CanvasRoutingPolicy.CanvasLaunchPlan(CanvasRoutingPolicy.CanvasTarget.VIRTUAL_DISPLAY, "virtual_disabled")
        }
        val enabled = settings.virtualScreenEnabled && (explicit || continuingVirtual || virtualDisplayEnabled())
        if (enabled && !rootAvailable() && !lsposedAvailable()) RootAccess.awaitOrRetryIfPreviouslyGranted(context)
        return CanvasRoutingPolicy.decideLaunchPlan(enabled, rootAvailable() || lsposedAvailable(), effectiveRequest, target,
            AgentAccessibilityService.current()?.currentPackageName(Display.DEFAULT_DISPLAY),
            context.packageName)
    }

    // A virtual failure can request approval, but never submits a main-screen intent.
    private fun routeLaunch(tool: String, requested: CanvasRoutingPolicy.RequestedDisplay,
        plan: CanvasRoutingPolicy.CanvasLaunchPlan, component: android.content.ComponentName?, uri: String = "",
        metadata: JSONObject.() -> Unit = {}): String? {
        if (plan.reason == "virtual_disabled" && plan.target == CanvasRoutingPolicy.CanvasTarget.VIRTUAL_DISPLAY) {
            return errorResult("VIRTUAL_SCREEN_DISABLED", "后台画布已关闭；未操作主屏")
        }
        if (plan.reason == "backend_unavailable") {
            deviceToolPermissionError("virtual_screen")?.let { return it.content }
            virtualRouting.selectVirtual(); invalidateGuiObservations()
            return handleVirtualResult(tool, textResult(errorResult("CANVAS_BACKEND_UNAVAILABLE", "后台画布不可用；未操作主屏"))).content
        }
        if (plan.target != CanvasRoutingPolicy.CanvasTarget.VIRTUAL_DISPLAY) {
            if (virtualRouting.requiresVirtual || requested == CanvasRoutingPolicy.RequestedDisplay.VIRTUAL) {
                return errorResult("DISPLAY_APP_UNSUPPORTED", "目标不能在后台画布启动；未操作主屏")
            }
            return null
        }
        val target = component ?: return errorResult("NO_ACTIVITY", "没有确定的目标 Activity")
        deviceToolPermissionError("virtual_screen")?.let { return it.content }
        when (val decision = beforeToolExecution("virtual_screen")) {
            ToolExecutionDecision.Allow -> Unit
            is ToolExecutionDecision.Reject -> return errorResult(decision.code, decision.message)
        }
        checkCancellation()
        virtualRouting.selectVirtual(); invalidateGuiObservations()
        val result = virtualUiTools.launchComponent(target.flattenToString(), uri)
        VirtualScreenSession.recordOperation(virtualScreenOwner, browserRunId, tool, JSONObject(result.content).optBoolean("ok"))
        val handled = handleVirtualResult(tool, result)
        val receipt = JSONObject(handled.content)
        if (receipt.optBoolean("ok")) {
            receipt.put("tool", tool).put("canvas", "virtual").put("canvas_reason", plan.reason)
                .put("requires_observation", true).apply(metadata)
            VirtualScreenSession.displayFor(virtualScreenOwner)?.let { receipt.put("display_id", it.displayId) }
        }
        return receipt.toString()
    }

    private fun launchOnMain(tool: String, context: Context, intent: Intent): String? {
        if (virtualRouting.requiresVirtual) return strictVirtualError()
        when (val decision = beforeToolExecution(tool)) {
            ToolExecutionDecision.Allow -> Unit
            is ToolExecutionDecision.Reject -> return errorResult(decision.code, decision.message)
        }
        checkCancellation()
        invalidateGuiObservations()
        primaryObserved.set(false)
        context.startActivity(intent)
        if (virtualRouting.usesPrimary) virtualRouting.invalidate() else virtualRouting.selectMain()
        return null
    }

    private fun presentToUser(args: JSONObject): String {
        val context = requireContext()
        val wasVirtual = virtualRouting.target == VirtualScreenRoutingPolicy.Target.VIRTUAL_SCREEN
        val info = if (wasVirtual) VirtualScreenSession.displayFor(virtualScreenOwner) else null
        checkCancellation()
        val presented = try {
            if (wasVirtual && info == null) return errorResult("DISPLAY_UNAVAILABLE", "本次灵屏已失效；未展示其他画布")
            !wasVirtual || io.github.mangi.eta.agent.display.UnifiedCanvasFacade.presentToUser(
                context, virtualScreenOwner, browserRunId, rootAvailable, expectedSession = info?.sessionId)
        } finally {
            virtualRouting.invalidate()
            invalidateGuiObservations()
            primaryObserved.set(false)
            guiControl?.release()
        }
        if (presented && wasVirtual) virtualRouting.selectMain()
        return JSONObject().put("ok", presented).put("tool", "present_to_user")
            .put("canvas", if (presented) "main" else "virtual")
            .put("display_id", if (presented) Display.DEFAULT_DISPLAY else info?.displayId)
            .put("presented", presented).put("requires_observation", true)
            .apply { args.optString("reason").trim().takeIf(String::isNotBlank)?.let { put("reason", it) } }
            .toString()
    }

    private fun openUri(args: JSONObject): String {
        val uriText = args.optString("uri").trim()
        val uri = Uri.parse(uriText)
        val scheme = uri.scheme ?: return errorResult("INVALID_ARGUMENT", "uri 缺少 scheme")
        val requested = requestedCanvas(args) ?: return invalidDisplay()
        if (requested == CanvasRoutingPolicy.RequestedDisplay.MAIN && virtualRouting.requiresVirtual) return strictVirtualError()
        pinVirtualIfRequested(requested)
        val context = requireContext()
        val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
            ?: return errorResult("NO_ACTIVITY", "没有应用可以处理该 URI")
        val plan = launchPlan(context, requested, activity.packageName)
        val unresolved = activity.packageName == "android" || activity.name.contains("ResolverActivity")
        if (unresolved && plan.target == CanvasRoutingPolicy.CanvasTarget.VIRTUAL_DISPLAY) {
            return errorResult("AMBIGUOUS_APP", "请先选择默认 URI 处理应用；未操作主屏")
        }
        val component = if (unresolved) null else android.content.ComponentName(activity.packageName, activity.name)
        val meta: JSONObject.() -> Unit = {
            put("scheme", scheme.lowercase(Locale.ROOT))
            if (scheme.equals("https", true)) put("display_uri", uriText)
        }
        routeLaunch("open_uri", requested, plan, component, uriText, meta)?.let { return it }
        launchOnMain("open_uri", context, intent)?.let { return it }
        return JSONObject().put("ok", true).put("tool", "open_uri").put("canvas", "main")
            .put("display_id", Display.DEFAULT_DISPLAY).put("canvas_reason", plan.reason).apply(meta).toString()
    }

    private fun checkRoot(): String {
        val probe = RootAccess.request(requireContext())
        runBlocking {
            while (probe.isActive && !closed.get()) delay(100)
        }
        if (closed.get()) return errorResult("CANCELLED", "已取消等待 Root 检测")
        val state = RootAccess.state.value
        return JSONObject().put("ok", true).put("tool", "terminal").put("action", "check_root")
            .put("root_available", state.isGranted).put("status", state.status.name.lowercase(Locale.ROOT))
            .put("checking", state.isChecking).put("su_present", state.suPresent)
            .put("uid", if (state.isGranted) 0 else JSONObject.NULL)
            .put(
                "message",
                if (state.isGranted) {
                    "已确认 Root 授权；后续新命令默认使用 Root"
                } else {
                    "尚未确认 Root 授权；请根据 status 检查授权或检测结果，默认 user 不表示终端不支持 Root"
                },
            )
            .toString()
    }

    private fun requireContext(): Context =
        AgentAppContext.resolve()
            ?: error("无法获取 Android 进程 Context")

    private fun String.isOkJson(): Boolean =
        runCatching { JSONObject(this).optBoolean("ok", false) }.getOrDefault(false)

    private fun JSONObject.optNullableInt(name: String): Int? =
        if (has(name) && !isNull(name)) optInt(name) else null

    private fun requireElementObservation(
        args: JSONObject,
    ): RootShellDeviceController.ElementObservation? {
        val current = publishedObservation.get().elements ?: return null
        val requestedId = args.optString("observation_id").trim()
        return current.takeIf {
            ObservationReferencePolicy.validate(current.id, requestedId) ==
                ObservationReferencePolicy.Status.MATCH
        }
    }

    private fun observationError(args: JSONObject): String {
        val current = publishedObservation.get().elements
        val requestedId = args.optString("observation_id").trim()
        return when (ObservationReferencePolicy.validate(current?.id, requestedId)) {
            ObservationReferencePolicy.Status.NO_OBSERVATION ->
                errorResult("NO_OBSERVATION", "请先调用 observe_screen 获取 UI 节点")
            ObservationReferencePolicy.Status.ID_REQUIRED -> errorResult(
                "OBSERVATION_ID_REQUIRED",
                "节点动作必须携带同一次 observe_screen 返回的 observation_id",
            )
            ObservationReferencePolicy.Status.STALE -> errorResult(
                "STALE_OBSERVATION",
                "observation_id=$requestedId 已过期；当前为 ${current?.id}，请重新观察屏幕",
            )
            ObservationReferencePolicy.Status.MATCH -> errorResult(
                "OBSERVATION_ERROR",
                "观察快照状态异常，请重新观察屏幕",
            )
        }
    }

    private fun errorResult(code: String, message: String): String =
        JSONObject()
            .put("ok", false)
            .put("code", code)
            .put("message", message)
            .toString()

    private fun textResult(content: String): AgentModelClient.ToolResult =
        AgentModelClient.ToolResult(content)

    private data class ScreenPoint(val x: Int, val y: Int)

    private data class PublishedObservation(
        val elements: RootShellDeviceController.ElementObservation? = null,
        val coordinateSpace: RootShellDeviceController.CoordinateSpace? = null,
        val generation: Long? = null,
        val risk: GuiRiskObservation? = null,
    )

    /** 手势经过状态胶囊时让它暂时穿透并淡出；在虚拟屏内操作时不干扰物理屏胶囊。 */
    private fun <T> clearOverlay(displayId: Int, vararg points: ScreenPoint, gesture: () -> T): T {
        val checkedGesture = { checkCancellation(); gesture() }
        if (CanvasRoutingPolicy.isVirtualDisplay(displayId)) {
            return checkedGesture()
        }
        val area = Rect(
            points.minOf { it.x },
            points.minOf { it.y },
            points.maxOf { it.x } + 1,
            points.maxOf { it.y } + 1,
        )
        return AgentOverlayClearance.around(area, checkedGesture)
    }

    private fun showTap(x: Int, y: Int, displayId: Int = Display.DEFAULT_DISPLAY) {
        if (CanvasRoutingPolicy.isVirtualDisplay(displayId)) {
            VirtualDisplayController.emitTapEffect(x, y, longPress = false)
        } else {
            GestureIndicator.showTap(context, x, y)
        }
    }

    private fun showLongPress(
        x: Int,
        y: Int,
        durationMs: Int,
        displayId: Int = Display.DEFAULT_DISPLAY,
    ) {
        if (CanvasRoutingPolicy.isVirtualDisplay(displayId)) {
            VirtualDisplayController.emitTapEffect(x, y, longPress = true)
        } else {
            GestureIndicator.showLongPress(context, x, y, durationMs)
        }
    }

    private fun showSwipe(
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        durationMs: Int,
        displayId: Int = Display.DEFAULT_DISPLAY,
    ) {
        if (CanvasRoutingPolicy.isVirtualDisplay(displayId)) {
            VirtualDisplayController.emitSwipeEffect(x1, y1, x2, y2, durationMs)
        } else {
            GestureIndicator.showSwipe(context, x1, y1, x2, y2, durationMs)
        }
    }

    private companion object {
        val DEVICE_DIRECT_TOOL_NAMES = AgentPhoneToolCatalog.direct + setOf(
            "virtual_screen", "lingscreen_open_app", "tap_smart",
            "set_alarm",
            "set_timer",
            "device_status",
            "inspect_app",
            "network_info",
            "top_memory_apps",
            "top_storage_apps",
            "media_control",
            "set_volume",
        )
        val DEVICE_SENSITIVE_READ_TOOL_NAMES = PersonalSearchTools.names + AgentPhoneToolCatalog.reads + setOf(
            "search_notes", "search_system_memories",
            "get_setting",
            "wifi_credentials",
            "recent_notifications",
            "search_notification_history",
            "recent_app_activity",
            "app_usage_summary",
            "get_current_location",
            "get_device_environment",
            "list_alarms",
            "list_active_timers",
            "search_clipboard_history",
            "get_health_summary",
            "read_sms_code",
            "get_logcat",
            "search_media",
            "search_audio",
            "search_recordings",
            "search_files",
            "search_calendar_events",
            "search_contacts",
            "search_call_history",
            "search_messages",
            "search_downloads",
            "search_coloros_notes",
            "search_coloros_recordings",
            "search_recording_summaries",
            "search_coloros_memories",
            "search_saved_places",
            "search_personal_orders",
            "search_qq_chat_images",
            "search_wechat_chat_images",
        )
        val DEVICE_SENSITIVE_ACTION_TOOL_NAMES = AgentPhoneToolCatalog.writes + setOf(
            "set_setting",
            "set_device_state",
            "app_state_control",
        )
        val DEVICE_TOOL_NAMES =
            DEVICE_DIRECT_TOOL_NAMES + DEVICE_SENSITIVE_READ_TOOL_NAMES +
                DEVICE_SENSITIVE_ACTION_TOOL_NAMES
        val MEMORY_TOOL_NAMES = setOf("memory_get", "memory_write")
    }
}
private val AFTER_ACTION_OPTIONS = AgentScreenObservationContract.Options(
    includeScreenshot = false,
    includeUiTree = true,
    maxNodes = 30,
)

/** append 超过该长度改走粘贴路径；逐字键入的增量重建对长文本既慢又容易被输入法打断。 */
private const val TYPE_TEXT_INCREMENTAL_CHARS = 200

/** 归一化坐标上界：0–999，与主流 GUI 模型的输出习惯一致。 */
private const val NORMALIZED_MAX = 999
