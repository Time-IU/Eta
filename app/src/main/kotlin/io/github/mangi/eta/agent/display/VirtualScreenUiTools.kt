package io.github.mangi.eta.agent.display

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Rect
import android.os.SystemClock
import io.github.mangi.eta.agent.accessibility.AgentAccessibilityService
import io.github.mangi.eta.agent.display.dashboard.AgentInjectionGate
import io.github.mangi.eta.agent.device.ScrollAmount
import io.github.mangi.eta.agent.device.ScrollDirection
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.AgentScreenObservationContract
import io.github.mangi.eta.data.datastore.SettingsDataStore
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.random.Random

/** Normal GUI tool names keep their contract, but are bound to one owned secondary display. */
internal class VirtualScreenUiTools(
    private val context: Context,
    private val owner: String,
    private val isCancelled: () -> Boolean,
    private val launchApp: (JSONObject) -> AgentModelClient.ToolResult,
    private val openUri: (JSONObject) -> AgentModelClient.ToolResult,
    private val runId: String = owner,
    private val guiTurns: GuiTurnGuard = GuiTurnGuard(),
) {
    private var snapshot: AgentAccessibilityService.NodeSnapshot? = null
    private var riskObservation: GuiRiskObservation? = null
    private var observedSession: String? = null
    private var observedManualGeneration = -1L
    private var clipboard = ""
    private val uiTreeAvailability = VirtualScreenUiTreeAvailability(SystemClock::elapsedRealtime)
    val uiTreeUnavailable: Boolean get() =
        uiTreeAvailability.unavailableFor(VirtualScreenSession.displayFor(owner))

    fun execute(name: String, args: JSONObject): AgentModelClient.ToolResult = try {
        if (name in VirtualScreenRoutingPolicy.unavailableTools) {
            failure(
                "VIRTUAL_ACTION_UNSUPPORTED",
                "此 UI 工具不能在后台屏执行；请使用后台屏内的应用，不会操作主屏。"
            )
        } else when (name) {
            "launch_app" -> launchApp(args)
            "open_uri" -> openUri(args)
            "wait" -> {
                waitCancellable(args.optInt("duration_ms", 1000).coerceIn(100, 30000))
                success(name)
            }

            "wait_for_text", "wait_for_package" -> waitFor(name, args)
            else -> withDisplay { info ->
                val before = snapshot
                if (name == "press_key") refreshWindow(args, info)
                val result = dispatch(name, args, info)
                if (name in AFTER_ACTION_TOOLS) afterAction(result, before) else result
            }
        }
    } catch (error: Exception) {
        failure(
            if (error is IllegalArgumentException || error is IllegalStateException) error.message
                ?: "VIRTUAL_UI_FAILED" else "VIRTUAL_UI_FAILED",
            "后台屏操作未确认；请重新观察或截图核实，不要重放旧点击或坐标，不会回退到主屏。"
        )
    }

    fun launchComponent(component: String, uri: String = ""): AgentModelClient.ToolResult =
        withDisplay(createIfMissing = true) {
            invalidateObservation()
            VirtualScreenSession.execute(
                context, owner, JSONObject().put("action", "launch")
                    .put("component", component).put("uri", uri), isCancelled, runId
            ).let { result ->
                val json = JSONObject(result.content).put("canvas", "virtual")
                    .put("display_id", VirtualScreenSession.displayFor(owner)?.displayId ?: JSONObject.NULL)
                    .put("session_id", VirtualScreenSession.displayFor(owner)?.sessionId ?: JSONObject.NULL)
                    .put("requires_observation", true)
                result.copy(content = json.toString())
            }
        }

    fun invalidateObservation() {
        snapshot = null
        riskObservation = null
        observedSession = null
        observedManualGeneration = -1L
    }

    private fun withDisplay(createIfMissing: Boolean = false,
        block: (VirtualDisplayInfo) -> AgentModelClient.ToolResult): AgentModelClient.ToolResult {
        check(!isCancelled()) { "DISPLAY_CANCELLED" }
        val settings = runBlocking { SettingsDataStore.settings() }
        require(settings.virtualScreenEnabled) { "VIRTUAL_SCREEN_DISABLED" }
        require(VirtualScreenSession.prepareForRun(owner, runId)) { "DISPLAY_BUSY" }
        if (!VirtualScreenSession.isActive(owner)) {
            if (!createIfMissing) return failure("DISPLAY_UNAVAILABLE", "本次后台屏已失效，请重新启动应用；未创建空屏或改用主屏")
            val created = VirtualScreenSession.execute(
                context, owner, JSONObject().put("action", "create")
                    .put("allowScreenOff", settings.virtualScreenOffEnabled), isCancelled, runId
            )
            if (!JSONObject(created.content).optBoolean("ok")) return created
        }
        return VirtualScreenSession.withDisplay(context, owner, isCancelled) { info ->
            uiTreeAvailability.updateScope(info)
            block(info)
        }
    }

    private fun dispatch(
        name: String,
        args: JSONObject,
        info: VirtualDisplayInfo
    ): AgentModelClient.ToolResult = when (name) {
        "observe_screen" -> observe(args, info)
        "tap_smart" -> tapSmart(args, info)
        "tap", "tap_area", "long_press", "swipe", "scroll" -> coordinateAction(name, args, info)
        "tap_element", "long_press_element", "scroll_element" -> nodeAction(name, args, info)
        "type_text" -> typeText(args, info)
        "input_text", "replace_text", "clear_text", "paste_text" -> textAction(name, args, info)
        "set_clipboard" -> {
            val text = args.getString("text")
            require(text.length <= 20000) { "TEXT_TOO_LONG" }
            clipboard = text
            AgentModelClient.ToolResult(
                JSONObject().put("ok", true).put("tool", name).put("scope", "virtual_run")
                    .toString()
            )
        }

        "get_clipboard" -> AgentModelClient.ToolResult(
            JSONObject().put("ok", true).put("text", clipboard)
                .put("scope", "virtual_run").toString(), sensitive = true
        )

        "press_key" -> {
            if (args.optString("button").equals("PASTE", true)) textAction(
                "paste_text",
                JSONObject().put("text", clipboard),
                info
            )
            else VirtualScreenSession.execute(
                context, owner, JSONObject().put("action", "key")
                    .put("button", args.getString("button").uppercase()), isCancelled, runId
            )
        }

        else -> failure("VIRTUAL_ACTION_UNSUPPORTED", "此 UI 操作不支持后台屏")
    }

    private fun observe(args: JSONObject, info: VirtualDisplayInfo): AgentModelClient.ToolResult {
        invalidateObservation()
        VirtualScreenSession.invalidateObservation(owner, runId)
        val options = AgentScreenObservationContract.resolve(args)
        val service = AgentAccessibilityService.current()
        val limit = options.maxNodes.coerceIn(1, 120)
        fun captureTree() = GuiActionRiskGuard.captureTree(service, info.displayId)?.takeIf {
            it.displayId == info.displayId && it.packageName == info.focusedPackage
        }
        var candidate = if (options.includeUiTree) {
            captureTree()
        } else null
        var nodes = candidate?.takeIf { it.nodes.isNotEmpty() }
        // Every requested observation probes again, including a previously empty window. Startup
        // retries count as one observation; only spaced empty observations hide node tools.
        var retry = 0
        while (options.includeUiTree && nodes == null && candidate != null &&
            !uiTreeAvailability.unavailableFor(info) && retry++ < 2) {
            waitCancellable(250)
            candidate = captureTree()
            nodes = candidate?.takeIf { it.nodes.isNotEmpty() }
        }
        if (options.includeUiTree) uiTreeAvailability.record(info, candidate?.windowId, nodes != null)
        val treeUnavailable = uiTreeAvailability.unavailableFor(info)
        val screen = JSONObject().put("width", info.width).put("height", info.height)
            .put("display_id", info.displayId)
        val json = JSONObject().put("ok", true).put("tool", "observe_screen")
            .put("display_id", info.displayId)
            .put("canvas", "virtual").put("session_id", info.sessionId)
            .put("screen", screen).put(
                "focus",
                JSONObject().put("package", info.focusedPackage).put("display_id", info.displayId)
            )
            .put(
                "execution_scope",
                JSONObject().put("type", "virtual_display").put("display_id", info.displayId)
                    .put("main_screen_locked", context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == true)
                    .put("note", "观察和输入仅针对这个后台屏。主屏的锁屏、指纹窗口（如 UDfinger）和全局 mCurrentFocus 不代表此后台屏被遮挡；依据本次观察和此后台屏工具的实际结果判断。")
            )
            .put("observation_id", nodes?.id ?: JSONObject.NULL)
            .put("observation_source", if (nodes != null) "accessibility" else JSONObject.NULL)
            .put("window_id", nodes?.windowId ?: JSONObject.NULL)
            .put("ui_tree_truncated", nodes?.let { it.truncated || it.nodes.size > limit } ?: false)
            .put("node_limit", options.maxNodes.coerceIn(1, 120))
            .put("ui_nodes", JSONArray(nodes?.nodes.orEmpty().take(limit).map(::nodeJson)))
            .put(
                "accessibility", JSONObject().put("available", nodes != null)
                    .put("ui_tree_disabled", treeUnavailable)
                    .put("ui_tree_pending", options.includeUiTree && nodes == null && !treeUnavailable)
                    .put("note", if (!options.includeUiTree)
                        "本次未请求 UI 树。"
                        else if (treeUnavailable)
                            "当前应用窗口多次返回空 UI 树，暂时停用节点工具；后续观察仍会探测，节点恢复或切换应用窗口后解除限制。使用截图与坐标工具；焦点文本可使用 Root 输入。"
                        else if (nodes == null)
                            "当前窗口尚无有效 UI 树，可能仍在加载；后续观察会重新探测。"
                        else "仅查询此后台屏窗口，不读取主屏窗口。")
            )
            .put(
                "coordinate_contract",
                JSONObject().put("coordinate_space_required", true)
                    .put("supported_coordinate_spaces", JSONArray(listOf("normalized", "screen", "screenshot")))
                    .put("screen", screen)
                    .put("note", "screen 与截图均为后台屏原始像素；所有 GUI 工具均针对该 display。")
            )
        val captureScreenshot = options.includeScreenshot ||
            (nodes == null && options.includeUiTree && !args.has("include_screenshot"))
        val capture = if (captureScreenshot) VirtualScreenSession.execute(
            context,
            owner,
            JSONObject().put("action", "observe"),
            isCancelled, runId
        ) else null
        val images = capture?.images.orEmpty()
        if (capture != null && !JSONObject(capture.content).optBoolean("ok")) {
            invalidateObservation()
            return capture
        }
        if (capture != null && images.isNotEmpty() && options.includeUiTree) {
            candidate = captureTree()
            nodes = candidate?.takeIf { it.nodes.isNotEmpty() }
            json.put("ui_nodes", JSONArray(nodes?.nodes.orEmpty().take(limit).map(::nodeJson)))
                .put("window_id", nodes?.windowId ?: JSONObject.NULL)
                .put("ui_tree_truncated", nodes?.let { it.truncated || it.nodes.size > limit } ?: false)
            val meta = JSONObject(capture.content)
            json.put("frame_id", meta.optLong("frameId")).put("captured_at_ms", meta.optLong("capturedAtMs"))
        }
        json.put(
            "screenshot",
            JSONObject().put("attached", images.isNotEmpty()).put("width", info.width)
                .put("height", info.height)
        )
        snapshot = nodes
        observedSession = info.sessionId
        observedManualGeneration = info.manualInputGeneration
        // 每次观察都刷新拦截缓存：坐标类点击要靠它反查「点到了什么」。
        val captured = if (images.isNotEmpty()) VirtualScreenSession.observationFor(owner, runId) else null
        val tree = nodes?.let { GuiActionRiskGuard.fromSnapshot(owner, runId, info.manualInputGeneration,
            info.width, info.height, it, info.sessionId, info.manualInputGeneration, publishedLimit = limit) }
        if (images.isNotEmpty() && (captured == null || captured.sessionId != info.sessionId ||
                captured.displayId != info.displayId || captured.manualGeneration != info.manualInputGeneration ||
                captured.width != info.width || captured.height != info.height ||
                tree != null && !GuiObservationSafety.sameWindow(captured, tree))) {
            VirtualScreenSession.invalidateObservation(owner, runId)
            invalidateObservation()
            return failure("STALE_WINDOW", "截图窗口已变化，请重新观察")
        }
        riskObservation = (tree ?: captured)?.let { evidence ->
            evidence.copy(validityMs = guiTurns.validityMs, frame = captured?.frame,
                capturedAtMs = captured?.capturedAtMs ?: evidence.capturedAtMs)
        }
        riskObservation?.let { VirtualScreenSession.rememberObservation(owner, runId, it) }
        json.put("observation_id", riskObservation?.id ?: JSONObject.NULL)
        // 撞上人机验证就当场摊牌，别让模型继续点「关闭」按钮浪费轮次。
        detectHumanVerification(nodes)?.let { hit ->
            json.put("human_verification_required", true)
            json.put("human_verification_hint", hit)
            json.put(
                "next_step",
                "当前页面在要求本人完成人机验证（滑块/短信等）。停止自动点击：把这一页交给用户，或改用主屏模式；验证通过后本会话通常会放行一段时间。",
            )
        }
        return AgentModelClient.ToolResult(json.toString(), images, sensitive = true)
    }

    private fun coordinateAction(
        name: String,
        args: JSONObject,
        info: VirtualDisplayInfo
    ): AgentModelClient.ToolResult {
        require(
            info.manualInputGeneration == 0L ||
                    (observedSession == info.sessionId && observedManualGeneration == info.manualInputGeneration)
        ) { "STALE_OBSERVATION" }
        detectHumanVerification(snapshot)?.let { hit ->
            return failure("HUMAN_VERIFICATION_REQUIRED", "当前页面要求本人完成人机验证（命中：$hit）；请用户接管")
        }
        fun point(x: String, y: String): Pair<Int, Int> = coordinatePoint(
            integer(args, x), integer(args, y), args.optString("coordinate_space"), info.width, info.height)

        val action = JSONObject().put(
            "action", when (name) {
                "scroll" -> "swipe"; "tap_area" -> "tap"; else -> name
            }
        )
        when (name) {
            "tap", "long_press" -> point("x", "y").let { (x, y) -> action.put("x", x).put("y", y) }
            "tap_area" -> {
                val first = point("x1", "y1");
                val second = point("x2", "y2")
                action.put("x", (first.first + second.first) / 2)
                    .put("y", (first.second + second.second) / 2)
            }

            "swipe" -> {
                val first = point("x1", "y1");
                val second = point("x2", "y2")
                action.put("x1", first.first).put("y1", first.second).put("x2", second.first)
                    .put("y2", second.second)
            }

            "scroll" -> {
                val direction =
                    requireNotNull(ScrollDirection.parse(args.optString("direction"))) { "INVALID_DIRECTION" }
                val gesture = requireNotNull(
                    direction.gestureWithin(
                        Rect(
                            0,
                            0,
                            info.width,
                            info.height
                        ),
                        requireNotNull(ScrollAmount.parse(args.optString("amount"))) { "INVALID_AMOUNT" }
                    )
                ) { "INVALID_COORDINATES" }
                action.put("x1", gesture.start.x).put("y1", gesture.start.y)
                    .put("x2", gesture.end.x).put("y2", gesture.end.y)
            }
        }
        val baseDuration = args.optInt("duration_ms", if (name == "long_press") 800 else 500)
        action.put(
            "durationMs", (baseDuration + Random.nextInt(-40, 41))
                .coerceIn(
                    if (name == "long_press") 300 else 100,
                    if (name == "long_press") 3000 else 2000
                )
        )
        val requested = args.optString("observation_id").takeIf(String::isNotBlank)
        // Only the current session permit may authorize an input. A local copy may already
        // have been invalidated by a raw action, user takeover, or an unknown result.
        val evidence = VirtualScreenSession.observationFor(owner, runId)
        val invalid = GuiRiskPolicy.validate(evidence, owner, runId, info.displayId,
            info.manualInputGeneration, SystemClock.elapsedRealtime(), requested)
        if (invalid != null || evidence?.sessionId != info.sessionId) {
            return failure(invalid ?: "STALE_OBSERVATION", "请先观察本次后台屏，旧坐标不可重用")
        }
        if (evidence?.frame == null) {
            return failure("SCREENSHOT_REQUIRED", "当前观察只有节点，没有截图。请优先使用同次观察的节点；如需坐标，请在同一后台屏重新观察并请求截图。未执行点击。")
        }
        return VirtualScreenSession.execute(context, owner, action, isCancelled, runId,
            riskObservation = evidence)
    }

    private fun refreshWindow(args: JSONObject, info: VirtualDisplayInfo): GuiActionRiskGuard.Refresh =
        GuiActionRiskGuard.refresh(VirtualScreenSession.observationFor(owner, runId), owner, runId,
            info.displayId, info.manualInputGeneration, args.optString("observation_id").takeIf(String::isNotBlank),
            info.width, info.height, info.sessionId, info.manualInputGeneration, info.focusedPackage)

    private fun requiredSnapshot(
        args: JSONObject,
        info: VirtualDisplayInfo,
        targetOnly: Boolean = false,
    ): GuiActionRiskGuard.Refresh {
        if (uiTreeAvailability.unavailableFor(info)) error("VIRTUAL_UI_TREE_UNAVAILABLE")
        val current = snapshot ?: error("NO_OBSERVATION")
        require(
            observedSession == info.sessionId && observedManualGeneration == info.manualInputGeneration &&
                    current.displayId == info.displayId && current.packageName == info.focusedPackage &&
                    current.id == args.optString("observation_id")
        ) { "STALE_OBSERVATION" }
        val evidence = VirtualScreenSession.observationFor(owner, runId)
        require(evidence != null && evidence === riskObservation && evidence.id == current.id) { "STALE_OBSERVATION" }
        return GuiActionRiskGuard.refresh(evidence, owner, runId, info.displayId, info.manualInputGeneration,
            current.id, info.width, info.height, info.sessionId, info.manualInputGeneration, info.focusedPackage,
            targetOnly = targetOnly,
            capture = { GuiActionRiskGuard.captureTree(AgentAccessibilityService.current(), info.displayId) })
    }

    private fun nodeAction(
        name: String,
        args: JSONObject,
        info: VirtualDisplayInfo
    ): AgentModelClient.ToolResult {
        val click = name == "tap_element" || name == "tap_smart"
        val evidenceAtStart = riskObservation
        val (live, match) = try {
            val fresh = requiredSnapshot(args, info, targetOnly = click)
            fresh to fresh.target(integer(args, "index"))
        } catch (e: GuiObservationFailure) {
            if (!click || e.code != "STALE_CONTENT") throw e
            return staleBeforeClick()
        }
        val nodes = live.snapshot
        val index = match.index
        if (match.recovered && detectHumanVerification(nodes) != null) {
            return failure("HUMAN_VERIFICATION_REQUIRED", "请重新观察并由用户完成验证，不要重放点击")
        }
        val node = nodes.nodes.single { it.index == index }
        if (name != "scroll_element") {
            live.reviewTarget(context, name, match)?.let { return AgentModelClient.ToolResult(it) }
        }
        check(!isCancelled()) { "DISPLAY_CANCELLED" }
        require(AgentInjectionGate.isOpen() && !UnifiedCanvasFacade.userControlling) { "USER_TAKEOVER" }
        val service = AgentAccessibilityService.current() ?: error("ACCESSIBILITY_UNAVAILABLE")
        val duration = args.optInt("duration_ms", 800).coerceIn(300, 3000)
        if (name == "scroll_element") {
            val direction =
                requireNotNull(ScrollDirection.parse(args.optString("direction"))) { "INVALID_DIRECTION" }
            val amount = requireNotNull(ScrollAmount.parse(args.optString("amount"))) { "INVALID_AMOUNT" }
            direction.gestureWithin(node.bounds, amount)?.let { gesture ->
                VirtualScreenSession.showNodeGesture(
                    info, "swipe", gesture.start.x, gesture.start.y, 500,
                    gesture.end.x, gesture.end.y
                )
            }
            val result = VirtualScreenSession.withAgentInput(owner, runId, info, isCancelled) { service.scrollNode(nodes, index, direction, amount) }
            return AgentModelClient.ToolResult(
                JSONObject().put("ok", result.ok).put("code", result.code)
                    .put("message", result.message).put("display_id", info.displayId)
                    .put("at_boundary", result.atBoundary)
                    .put("moved", result.moved).put("verified_by", result.verifiedBy).toString()
            )
        }
        if (VirtualScreenSession.observationFor(owner, runId) !== riskObservation || riskObservation == null ||
            SystemClock.elapsedRealtime() - nodes.capturedAtElapsedMs !in 0L..2_000L) error("STALE_OBSERVATION")
        VirtualScreenSession.showNodeGesture(
            info, if (name == "long_press_element") "long_press" else "tap",
            node.bounds.centerX(), node.bounds.centerY(), duration
        )
        val result = VirtualScreenSession.withAgentInput(owner, runId, info, isCancelled, beforeConsume = {
            check(evidenceAtStart != null && VirtualScreenSession.observationFor(owner, runId) === evidenceAtStart &&
                SystemClock.elapsedRealtime() - nodes.capturedAtElapsedMs in 0L..2_000L) { "STALE_OBSERVATION" }
        }) {
            if (name != "long_press_element") service.clickNode(nodes, index) else service.longClickNode(
                nodes,
                index,
                duration.toLong()
            )
        }
        val response = actionResult(result, info)
        if (!result.ok || match.recovered) {
            val json = JSONObject(response.content)
            if (result.ok) {
                json.put("recovered", true).put("recovery_hint", "已重新观察并核对同一控件，使用新节点点击一次。")
            } else {
                invalidateObservation()
                json.put("retryable", false).put("next_step", "请重新观察或截图核实结果，不要重放点击或旧坐标。")
            }
            return response.copy(content = json.toString())
        }
        return response
    }


    /** Select from the published tree, never from a newly discovered page. No second
     * injection via bounds/coordinates when a node dispatch fails. */
    private fun staleBeforeClick() = AgentModelClient.ToolResult(
        JSONObject().put("ok", false).put("code", "STALE_CONTENT").put("dispatched", false)
            .put("message", "控件已变化或无法唯一定位，点击未派发；请重新观察，连续失败时附截图核对，不要重放旧坐标。")
            .toString(), sensitive = true
    )

    private fun tapSmart(args: JSONObject, info: VirtualDisplayInfo): AgentModelClient.ToolResult {
        val text = args.optString("text").trim()
        val desc = args.optString("desc").trim()
        if (text.isBlank() && desc.isBlank()) {
            if (!args.has("x") || !args.has("y")) return failure("INVALID_ARGUMENTS", "需要文本、描述或坐标")
            return coordinateAction("tap", args, info)
        }
        val current = snapshot ?: error("NO_OBSERVATION")
        if (args.has("observation_id") && args.optString("observation_id") != current.id) error("STALE_OBSERVATION")
        val matched = current.nodes.singleOrNull {
            (text.isBlank() || it.text == text) && (desc.isBlank() || it.desc == desc)
        } ?: return staleBeforeClick()
        val selected = JSONObject(args.toString()).put("observation_id", current.id).put("index", matched.index)
        val result = nodeAction("tap_smart", selected, info)
        val json = JSONObject(result.content)
        if (json.optBoolean("ok")) json.put("tool", "tap_smart").put("method", "accessibility")
            .put("matched", matched.text.ifBlank { matched.desc })
        return result.copy(content = json.toString())
    }

    private fun typeText(args: JSONObject, info: VirtualDisplayInfo): AgentModelClient.ToolResult {
        val mode = args.optString("mode", "replace").trim().lowercase(Locale.ROOT).ifBlank { "replace" }
        require(mode in setOf("replace", "append")) { "INVALID_ARGUMENT" }
        if (mode == "append") {
            require(args.getString("text").isNotEmpty() && (!args.has("index") || args.isNull("index"))) { "INVALID_ARGUMENT" }
        }
        val written = textAction(if (mode == "replace") "replace_text" else "paste_text", args, info)
        val json = JSONObject(written.content).put("tool", "type_text").put("mode", mode)
        if (json.optBoolean("ok") && args.optBoolean("submit")) {
            val submitted = VirtualScreenSession.withAgentInput(owner, runId, info, isCancelled) {
                VirtualScreenSession.execute(context, owner,
                    JSONObject().put("action", "key").put("button", "ENTER"), isCancelled, runId)
            }
            val response = JSONObject(submitted.content)
            json.put("submitted", response.optBoolean("ok"))
            if (!response.optBoolean("ok")) json.put("submit_error", response.optString("code", "SUBMIT_FAILED"))
        }
        return written.copy(content = json.toString())
    }

    private fun afterAction(
        result: AgentModelClient.ToolResult,
        before: AgentAccessibilityService.NodeSnapshot?,
    ): AgentModelClient.ToolResult {
        val json = JSONObject(result.content)
        if (!json.optBoolean("ok")) return result
        invalidateObservation()
        val after = runCatching {
            // 动作刚落地时界面常还没重绘完：直接抓 after 会拿到动作前的画面，
            // screen_changed 因此频繁误报 false，模型就会以为「点了没生效」而重复点。
            // 先等界面稳定（连续两次树一致，最多约 420ms）再取快照。
            val observation = withDisplay { info ->
                awaitSettled(info)
                observe(JSONObject().put("include_screenshot", false)
                    .put("include_ui_tree", true).put("max_nodes", 30), info)
            }
            snapshot.takeIf { JSONObject(observation.content).optBoolean("ok") }
        }.getOrNull() ?: return result
        val changed = before == null || before.nodes != after.nodes || before.packageName != after.packageName
        json.put("after", JSONObject().put("observation_id", after.id).put("display_id", after.displayId)
            .put("package", after.packageName).put("screen_changed", changed)
            .put("package_changed", before != null && before.packageName != after.packageName)
            .put("window_changed", before != null && before.windowId != after.windowId)
            .put("ui_tree_truncated", after.truncated || after.nodes.size > 30)
            .put("ui_nodes", JSONArray(after.nodes.take(30).map(::nodeJson))))
        return result.copy(content = json.toString(), sensitive = true)
    }

    /** 点下去就会真花钱/真提交的按钮；命中就先挂起，等用户在流体云上点「确认」。 */
    private val riskyClickKeywords = listOf(
        "确认支付", "立即支付", "确认付款", "提交订单", "确认下单",
        "立即购买", "确认购买", "确认转账", "立即付款",
    )

    /** 人机验证页的关键词：只认强特征，避免把聊天里的「验证码」误判成风控页。 */
    private val humanVerificationKeywords = listOf(
        "拖动下方滑块", "拖动滑块", "请完成拼图", "完成拼图", "滑动验证",
        "人机验证", "安全验证", "请验证身份", "身份验证", "请输入验证码", "验证码已发送",
    )

    private fun detectHumanVerification(nodes: AgentAccessibilityService.NodeSnapshot?): String? {
        val snapshot = nodes ?: return null
        for (node in snapshot.nodes) {
            val haystack = node.text + " " + node.desc
            humanVerificationKeywords.firstOrNull { haystack.contains(it) }?.let { return it }
        }
        return null
    }

    /** 等界面稳定：连续两次节点树一致就返回，最多等 [maxMs]。 */
    private fun awaitSettled(info: VirtualDisplayInfo, maxMs: Long = 420) {
        val service = AgentAccessibilityService.current() ?: return
        val deadline = SystemClock.elapsedRealtime() + maxMs
        var previous: AgentAccessibilityService.NodeSnapshot? = null
        while (true) {
            val current = runCatching { service.captureNodeSnapshot(30, info.displayId) }.getOrNull()
            if (current != null && previous != null &&
                current.packageName == previous.packageName && current.nodes == previous.nodes
            ) return
            previous = current
            if (SystemClock.elapsedRealtime() >= deadline) return
            SystemClock.sleep(120)
        }
    }

    private fun textAction(
        name: String,
        args: JSONObject,
        info: VirtualDisplayInfo
    ): AgentModelClient.ToolResult {
        val text = if (name == "clear_text") "" else args.getString("text")
        require(
            text.length <= when (name) {
                "input_text" -> 1000; "paste_text" -> 20000; else -> 4000
            }
        ) { "TEXT_TOO_LONG" }
        val replace = name in setOf(
            "replace_text",
            "clear_text"
        ) || (name == "input_text" && args.optString("mode") == "replace")
        val index = if (replace && args.has("index") && !args.isNull("index")) integer(
            args,
            "index"
        ) else null
        val live = if (index != null) requiredSnapshot(args, info) else null
        // 不带 index 时写当前焦点输入框：
        // 先用无障碍在本 display 的焦点节点上做 ACTION_SET_TEXT（QQ、美团这类自绘输入框都认），
        // 只有它明确失败（如输入框拒绝 SET_TEXT）才退回 root 粘贴（KEYCODE_PASTE）。
        // 之前一律走 root 粘贴，遇到不响应 KEYCODE_PASTE 的输入框就会「调用成功但一个字没进去」。
        if (index == null) {
            refreshWindow(args, info).target()
            val focused = AgentAccessibilityService.current()
            if (focused != null) {
                val direct = VirtualScreenSession.withAgentInput(owner, runId, info, isCancelled) {
                    if (replace) focused.setTextNode(null, null, text, info.displayId)
                    else focused.inputTextFocused(text, info.displayId)
                }
                if (direct.ok || direct.code != "ACTION_FAILED") return actionResult(direct, info)
            }
            return VirtualScreenSession.withAgentInput(owner, runId, info, isCancelled) {
                VirtualScreenSession.execute(context, owner, JSONObject().put("action", "text")
                    .put("text", text).put("replace", replace), isCancelled, runId)
            }
        }
        val service = AgentAccessibilityService.current()
            ?: return failure("ACCESSIBILITY_UNAVAILABLE", "节点输入不可用，请重新观察截图并定位输入框")
        val match = requireNotNull(live).target(index)
        return actionResult(VirtualScreenSession.withAgentInput(owner, runId, info, isCancelled) {
            service.setTextNode(live.snapshot, match.index, text, info.displayId)
        }, info)
    }

    private fun waitFor(name: String, args: JSONObject): AgentModelClient.ToolResult {
        val timeout = args.optInt("timeout_ms", 10000).coerceIn(500, 60000)
        val deadline = SystemClock.elapsedRealtime() + timeout
        val needle = args.optString(if (name == "wait_for_package") "package_name" else "text")
        require(needle.isNotBlank()) { "INVALID_ARGUMENT" }
        val regex = if (args.optString("match") == "regex") Regex(needle) else null
        do {
            val result = withDisplay { info ->
                val service = AgentAccessibilityService.current()
                val matched = if (name == "wait_for_package") {
                    val probe = VirtualScreenSession.execute(
                        context,
                        owner,
                        JSONObject().put("action", "probe"),
                        isCancelled, runId
                    )
                    val json = JSONObject(probe.content)
                    if (!json.optBoolean("ok")) return@withDisplay probe
                    json.optString("packageName") == needle
                } else {
                    val candidate = requireNotNull(service) { "ACCESSIBILITY_UNAVAILABLE" }
                        .captureNodeSnapshot(120, info.displayId)?.takeIf {
                            it.displayId == info.displayId && it.packageName == info.focusedPackage
                        }
                    uiTreeAvailability.record(info, candidate?.windowId, candidate?.nodes?.isNotEmpty() == true)
                    require(!uiTreeAvailability.unavailableFor(info)) { "VIRTUAL_UI_TREE_UNAVAILABLE" }
                    candidate?.nodes.orEmpty().any { node ->
                        (listOf(node.text) + if (args.optBoolean(
                                "include_desc",
                                true
                            )
                        ) listOf(node.desc) else emptyList()).any {
                            when (args.optString("match", "contains")) {
                                "exact" -> it == needle
                                "prefix" -> it.startsWith(needle)
                                "regex" -> regex!!.containsMatchIn(it)
                                "contains" -> it.contains(needle)
                                else -> error("INVALID_MATCH_MODE")
                            }
                        }
                    }
                }
                AgentModelClient.ToolResult(
                    JSONObject().put("ok", true).put("matched", matched).toString()
                )
            }
            val json = JSONObject(result.content)
            if (!json.optBoolean("ok") || json.optBoolean("matched")) return result
            waitCancellable(200)
        } while (SystemClock.elapsedRealtime() < deadline)
        return failure("TIMEOUT", "等待后台屏目标超时")
    }

    private fun waitCancellable(duration: Int) {
        var remaining = duration
        while (remaining > 0) {
            check(!isCancelled()) { "DISPLAY_CANCELLED" }
            Thread.sleep(minOf(remaining, 100).toLong())
            remaining -= 100
        }
    }

    private fun nodeJson(node: AgentAccessibilityService.UiNode): JSONObject = JSONObject()
        .put("index", node.index).put("text", node.text).put("desc", node.desc)
        .put("class", node.className)
        .put("package", node.packageName).put("view_id", node.viewId)
        .put(
            "bounds",
            JSONArray(
                listOf(
                    node.bounds.left,
                    node.bounds.top,
                    node.bounds.right,
                    node.bounds.bottom
                )
            )
        )
        .put("center", JSONObject().put("x", node.bounds.centerX()).put("y", node.bounds.centerY()))
        .put("clickable", node.clickable).put("long_clickable", node.longClickable)
        .put("scrollable", node.scrollable)
        .put("focused", node.focused).put("editable", node.editable).put("password", node.password)
        .put("enabled", node.enabled)
        .put("checked", node.checked ?: JSONObject.NULL).put("selected", node.selected).put("hint", node.hint)

    private fun actionResult(
        result: AgentAccessibilityService.NodeActionResult,
        info: VirtualDisplayInfo
    ) =
        AgentModelClient.ToolResult(
            JSONObject().put("ok", result.ok).put("code", result.code)
                .put("message", result.message)
                .put("method", result.method).put("verified", result.verified)
                .put("display_id", info.displayId).toString(), sensitive = true
        )

    private fun integer(args: JSONObject, key: String): Int {
        val value = args.get(key)
        require(
            value is Number && value.toDouble() == value.toInt().toDouble()
        ) { "INVALID_ARGUMENT" }
        return value.toInt()
    }

    companion object {
        private val AFTER_ACTION_TOOLS = setOf("tap", "tap_area", "tap_smart", "tap_element", "long_press", "long_press_element",
            "swipe", "scroll", "scroll_element", "type_text", "input_text", "replace_text", "clear_text", "paste_text", "press_key")

        internal fun coordinatePoint(x: Int, y: Int, coordinateSpace: String, width: Int, height: Int): Pair<Int, Int> {
            require(width > 0 && height > 0) { "INVALID_COORDINATES" }
            return when (coordinateSpace.trim().lowercase(Locale.ROOT)) {
                "normalized" -> {
                    require(x in 0..999 && y in 0..999) { "INVALID_COORDINATES" }
                    (x.toLong() * (width - 1) / 999).toInt() to (y.toLong() * (height - 1) / 999).toInt()
                }
                "screen", "screenshot" -> {
                    require(x in 0 until width && y in 0 until height) { "INVALID_COORDINATES" }
                    x to y
                }
                else -> error("INVALID_COORDINATE_SPACE")
            }
        }
    }

    private fun success(name: String) = AgentModelClient.ToolResult(
        JSONObject().put("ok", true).put("tool", name)
            .put("scope", "virtual_screen").toString()
    )

    private fun failure(code: String, message: String) = AgentModelClient.ToolResult(
        JSONObject().put("ok", false)
            .put("code", code).put("message", message).toString(), sensitive = true
    )
}
