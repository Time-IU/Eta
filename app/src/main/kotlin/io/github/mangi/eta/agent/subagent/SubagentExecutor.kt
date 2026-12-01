package io.github.mangi.eta.agent.subagent

import io.github.mangi.eta.R
import io.github.mangi.eta.agent.memory.AgentMemoryContext
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentProviderClient
import io.github.mangi.eta.agent.model.provider.ProviderClientFactory
import io.github.mangi.eta.agent.model.provider.AgentModelExecutionException
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.runtime.AgentRunCancelledException
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.runtime.AgentTokenUsage
import io.github.mangi.eta.agent.skill.SkillContext
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.data.model.enabledModel
import io.github.mangi.eta.data.model.enabledModelByApiId
import io.github.mangi.eta.agent.terminal.TerminalExecutionContext
import io.github.mangi.eta.agent.tool.AgentToolCapabilities
import io.github.mangi.eta.core.AppStrings
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * 执行单次 `subagent` 工具调用：管理独立子上下文、过滤工具目录、实时镜像内部步骤，并向父 Agent 返回结构化摘要。
 */
/**
 * 授权模型解析结果：内部 id（UUID，存储用）↔ 对外 modelId（主 Agent 看到并传回的）↔ 显示名。
 *
 * 两者混用是之前「授权了却选不中」「面板显示一串 UUID」的根因，这里统一收口。
 */
private data class GrantedModel(
    val uuid: String,
    val apiId: String,
    val displayName: String,
    val allowedEfforts: List<String>,
)

internal class SubagentExecutor(
    private val conversationKey: String,
    private val parentController: AgentRunController,
    private val configProvider: () -> AgentModelClient.ModelConfig,
    private val capabilitiesProvider: () -> AgentToolCapabilities,
    private val baseToolExecutor: AgentModelClient.ToolExecutor,
    private val skillContext: SkillContext,
    private val memoryContext: AgentMemoryContext,
    private val mcpTools: JSONArray,
    private val executionContext: TerminalExecutionContext?,
    private val onProgress: (AgentEvent.SubagentProgress) -> Unit,
    private val nanoTime: () -> Long = System::nanoTime,
    /** 主 Agent 指定模型时的配置来源（modelId, effortWire）；未开启放行时不会被调用。 */
    private val configForOverride: (suspend (String?, String?) -> AgentModelClient.ModelConfig)? = null,
    private val providerForConfig: (AgentModelClient.ModelConfig) -> AgentProviderClient = ProviderClientFactory::getClient,
) {
    private val latestSnapshots = ConcurrentHashMap<String, String>()

    fun latestSnapshotJson(toolCallId: String): String? = latestSnapshots[toolCallId]

    /** 同一主 Agent 下存活的子智能体计数（按对话隔离）；达到并行上限时拒绝新的派发。 */
    private val concurrencyKey: String get() = conversationKey

    fun execute(
        parentRound: Int,
        toolCall: AgentModelClient.ToolCall,
    ): AgentModelClient.ToolResult {
        val limit = runCatching {
            kotlinx.coroutines.runBlocking {
                io.github.mangi.eta.data.datastore.SettingsDataStore.subagentSettings()
            }.maxParallel
        }.getOrDefault(8)
        if (!SubagentConcurrency.tryAcquire(concurrencyKey, limit)) {
            return errorResult(
                "SUBAGENT_LIMIT_REACHED",
                "同一主 Agent 下已有 $limit 个子智能体在运行，本次派发被拒绝；" +
                    "请等现有子智能体结束，或在设置里调高并行上限。",
            )
        }
        return try {
            executeInternal(parentRound, toolCall)
        } finally {
            SubagentConcurrency.release(concurrencyKey)
        }
    }

    private fun executeInternal(
        parentRound: Int,
        toolCall: AgentModelClient.ToolCall,
    ): AgentModelClient.ToolResult {
        parentController.throwIfCancelled()
        val args = runCatching { JSONObject(toolCall.argumentsJson) }.getOrNull()
            ?: return errorResult("INVALID_ARGUMENTS", "subagent 参数必须是合法的 JSON 对象")

        val prompt = args.optString("prompt").trim()
        val description = args.optString("description").trim()
            .replace(Regex("\\s+"), " ")
            .takeUtf16Safe(120)
        if (prompt.isEmpty()) {
            return errorResult("INVALID_ARGUMENTS", "prompt 不能为空")
        }
        if (description.isEmpty()) {
            return errorResult("INVALID_ARGUMENTS", "description 不能为空")
        }

        val resumeId = args.optString("resume").trim()
        val requestedType = args.optString("subagent_type").trim().lowercase()
        val isResume = resumeId.isNotEmpty()

        if (isResume && requestedType.isNotEmpty()) {
            return errorResult(
                "RESUME_WITH_TYPE_UNAVAILABLE",
                "resume 续接已有 Subagent 时不得同时指定 subagent_type；请仅传递 resume 与 prompt。",
            )
        }

        val entry: SubagentSessionStore.Entry
        val priorHistory: List<AgentModelClient.ConversationMessage>
        if (isResume) {
            val existing = SubagentSessionStore.get(conversationKey, resumeId)
                ?: return errorResult(
                    "SUBAGENT_NOT_FOUND",
                    "未找到可续接的 Subagent：$resumeId（可能已过期或不属于当前会话）",
                )
            if (!existing.running.compareAndSet(false, true)) {
                return errorResult(
                    "SUBAGENT_ALREADY_RUNNING",
                    "Subagent $resumeId 当前正在运行中，无法并发续接",
                )
            }
            entry = existing
            priorHistory = existing.history
        } else {
            val catalog = SubagentProfileCatalog.listAll()
            val customRole = args.optString("role").trim()
            val customTools = args.optJSONArray("tools").toStringList()
            val profile = SubagentProfile.resolve(
                name = requestedType,
                catalog = catalog,
                customRole = customRole,
                customTools = customTools,
            )
            entry = SubagentSessionStore.create(conversationKey, profile)
            priorHistory = emptyList()
        }

        val profile = entry.profile
        val subagentId = entry.subagentId
        if (profile.allowScreenTools) {
            SubagentSessionStore.releaseRunning(conversationKey, subagentId)
            return errorResult("SUBAGENT_SCREEN_ISOLATION_UNAVAILABLE",
                "当前 GUI 按运行独占；screen 子代理需要独立 GUI 租约，暂不借用父运行权限。请由主 Agent 使用现有 GUI 工具完成。")
        }
        val childController = AgentRunController()
        val controllerBinding = parentController.register(childController::cancel)

        val requestedModel = args.optString("model").trim().takeIf {
            it.isNotBlank() && it.lowercase() !in setOf("default", "primary", "inherit", "auto")
        }
        val requestedEffort = args.optString("reasoning_effort").trim().takeIf { it.isNotBlank() }
        val subagentSettings = runCatching {
            kotlinx.coroutines.runBlocking {
                io.github.mangi.eta.data.datastore.SettingsDataStore.subagentSettings()
            }
        }.getOrNull()
        val allowModelPick = subagentSettings?.allowModelSelection == true
        val grants = if (allowModelPick) subagentSettings?.effectiveGrants.orEmpty() else emptyList()

        // 授权里存的是模型内部 id（UUID），主 Agent 看到并传回来的是对外 modelId（如 cn:hy3）。
        // 这里解析一次，后续统一用 GrantedModel，避免两套 id 混用。
        val providerModels = runCatching {
            kotlinx.coroutines.runBlocking {
                io.github.mangi.eta.data.repository.ProviderRepository.ensureBuiltInsMerged()
                io.github.mangi.eta.data.repository.ProviderRepository.allProviders()
            }
        }.getOrDefault(emptyList())
        val granted = grants.mapNotNull { grant ->
            // 优先按对外 id 解析（新数据），回退按内部 UUID（旧数据）。
            val resolved = providerModels.enabledModelByApiId(grant.modelId)
                ?: providerModels.enabledModel(grant.modelId)
                ?: return@mapNotNull null
            val selectable = resolved.model.reasoningCapabilities
                ?.selectableEfforts?.map { it.wireValue }.orEmpty()
            GrantedModel(
                // 内部调用仍需要真实 UUID；对外一律用 apiId。
                uuid = resolved.model.id,
                apiId = resolved.model.modelId,
                displayName = resolved.model.displayName.ifBlank { resolved.model.modelId },
                allowedEfforts = if (grant.allowedEfforts.isEmpty()) {
                    selectable
                } else {
                    selectable.filter { it in grant.allowedEfforts }
                },
            )
        }

        val requestedGrant = requestedModel?.let { raw ->
            granted.singleOrNull { it.apiId == raw || it.uuid == raw }
        }
        val autoGrant = if (allowModelPick && requestedModel == null) granted.firstOrNull() else null
        val selectedGrant = requestedGrant ?: autoGrant
        fun rejectConfig(code: String, message: String): AgentModelClient.ToolResult {
            SubagentSessionStore.releaseRunning(conversationKey, subagentId)
            controllerBinding.close()
            return errorResult(code, message)
        }
        if (allowModelPick && requestedModel != null && requestedGrant == null) {
            return rejectConfig("MODEL_NOT_AUTHORIZED", "模型没有被明确授权；请从子智能体设置已授权的完整模型 id 中选择。")
        }
        if (allowModelPick && requestedEffort != null) {
            val wire = ReasoningEffort.fromWireValue(requestedEffort)?.wireValue ?: requestedEffort
            val options = selectedGrant?.allowedEfforts.orEmpty()
            if (wire !in options) {
                return rejectConfig("SUBAGENT_EFFORT_UNSUPPORTED", "该授权模型不支持此思考档位；可选：${options.joinToString(", ")}。")
            }
        }
        val effectiveModelId = selectedGrant?.uuid
        val effectiveEffort = requestedEffort?.let { ReasoningEffort.fromWireValue(it)?.wireValue ?: it }
        val useOverride = allowModelPick && configForOverride != null && effectiveModelId != null
        if (allowModelPick && requestedModel != null && !useOverride) {
            return rejectConfig("SUBAGENT_CONFIG_ERROR", "当前运行无法应用授权模型，未改用其它模型。")
        }
        val resolvedConfig = runCatching {
            if (useOverride) {
                kotlinx.coroutines.runBlocking { configForOverride!!.invoke(effectiveModelId, effectiveEffort) }
            } else {
                configProvider()
            }
        }.getOrElse { throwable ->
            SubagentSessionStore.releaseRunning(conversationKey, subagentId)
            controllerBinding.close()
            return errorResult("SUBAGENT_CONFIG_ERROR", throwable.message ?: "无法加载 Subagent 模型配置")
        }
        val modelLabel = resolvedConfig.modelDisplayName.ifBlank { resolvedConfig.model }
        val effortLabel = resolvedConfig.effectiveReasoningEffort.wireValue
        val tracker = StepTracker(
            subagentId = subagentId,
            subagentType = profile.name,
            description = description,
            prompt = prompt.truncateWithEllipsis(MAX_SNAPSHOT_PROMPT_CHARS),
            model = modelLabel,
            effort = effortLabel,
            resumed = isResume,
        )

        var lastEmitNanos = 0L
        var lastEmittedJson: String? = null
        fun publishSnapshot(force: Boolean): String {
            val now = nanoTime()
            if (!force && lastEmittedJson != null && now - lastEmitNanos < PROGRESS_THROTTLE_NANOS) {
                return lastEmittedJson.orEmpty()
            }
            val encoded = tracker.snapshot().encodeForWire()
            if (!force && encoded == lastEmittedJson) {
                return encoded
            }
            lastEmitNanos = now
            lastEmittedJson = encoded
            latestSnapshots[toolCall.id] = encoded
            // 消息层的更新在切走会话时可能被丢掉，这里再存一份供界面兜底读取。
            SubagentRunRegistry.publishSnapshot(subagentId, toolCall.id, encoded)
            onProgress(
                AgentEvent.SubagentProgress(
                    round = parentRound,
                    toolCallId = toolCall.id,
                    subagentId = subagentId,
                    subagentType = profile.name,
                    snapshotJson = encoded,
                ),
            )
            return encoded
        }

        val childToolExecutor = AgentModelClient.ToolExecutor { subCall ->
            childController.throwIfCancelled()
            if (!profile.isToolAllowed(subCall.name)) {
                AgentModelClient.ToolResult(
                    content = JSONObject()
                        .put("ok", false)
                        .put("code", "SUBAGENT_TOOL_FORBIDDEN")
                        .put(
                            "message",
                            "当前 Subagent (${profile.name}) 不允许调用工具 ${subCall.name}",
                        )
                        .toString(),
                )
            } else {
                baseToolExecutor.execute(subCall)
            }
        }

        val subagentConfig = resolvedConfig.copy(
            systemPrompt = profile.buildSystemPrompt(),
            subagentTools = false,
            hostedWebSearchEnabled = false,
        )

        // 两道硬约束：轮次上限与重复动作中止。取值来自设置页，0 表示关闭重复检测。
        val guard = runCatching {
            kotlinx.coroutines.runBlocking {
                io.github.mangi.eta.data.datastore.SettingsDataStore.subagentSettings()
            }
        }.getOrNull()
        val maxRounds = (guard?.maxRounds ?: 40).coerceIn(1, 200)
        val failureAbort = (guard?.failureAbortThreshold ?: 5).coerceIn(0, 50)
        val guardLock = Any()
        var abortCode: String? = null
        var abortReason: String? = null
        var consecutiveFailures = 0

        return try {
            publishSnapshot(force = true)
            SubagentRunRegistry.register(
                conversationKey = conversationKey,
                subagentId = subagentId,
                controller = childController,
                ownsScreen = false, // Screen dispatch requires its own GUI lease and is rejected above.
            )
            val response = AgentModelClient.complete(
                config = subagentConfig,
                provider = providerForConfig(subagentConfig),
                prompt = prompt,
                toolExecutor = childToolExecutor,
                history = priorHistory,
                runController = childController,
                skillContext = skillContext,
                memoryContext = memoryContext,
                additionalTools = profile.filterTools(mcpTools),
                executionContext = executionContext,
                // The profile filters GUI tools; the parent canvas lease is never shared.
                capabilitiesProvider = capabilitiesProvider,
                sessionId = "$conversationKey-$subagentId",
                operationId = "${toolCall.id}-$subagentId",
                toolFilter = profile::filterTools,
                onEvent = { childEvent ->
                    synchronized(guardLock) {
                        if (abortCode == null) {
                            when (childEvent) {
                                is AgentEvent.RoundStarted -> {
                                    if (childEvent.round > maxRounds) {
                                        abortCode = "SUBAGENT_ROUND_LIMIT"
                                        abortReason = "已到轮次上限（$maxRounds 轮），子智能体被自动中止；" +
                                            "任务确实需要更多轮次时，可在子智能体设置里调高上限后重新派发。"
                                        childController.cancel()
                                    }
                                }

                                is AgentEvent.ToolFinished -> {
                                    // 只统计连续失败：滑屏、翻页这类正常任务本来就会重复很多次，
                                    // 按「重复动作」判定会把正常任务误杀。
                                    if (childEvent.success == false) {
                                        consecutiveFailures += 1
                                    } else {
                                        consecutiveFailures = 0
                                    }
                                    if (failureAbort > 0 && consecutiveFailures >= failureAbort) {
                                        abortCode = "SUBAGENT_FAILURE_ABORT"
                                        abortReason = "连续 $consecutiveFailures 次工具调用失败" +
                                            "（最后一次：${childEvent.name}），判断为无法推进，" +
                                            "子智能体被自动中止并回报。"
                                        childController.cancel()
                                    }
                                }

                                else -> Unit
                            }
                        }
                    }
                    val force = tracker.onChildEvent(childEvent)
                    publishSnapshot(force = force)
                },
            )
            childController.throwIfCancelled()
            val updatedHistory = priorHistory +
                AgentModelClient.buildUserHistoryMessage(prompt, emptyList()) +
                response.transcript
            SubagentSessionStore.complete(conversationKey, subagentId, updatedHistory)
            tracker.markCompleted(response.content)
            val terminalSnapshot = publishSnapshot(force = true)

            AgentModelClient.ToolResult(
                content = JSONObject()
                    .put("ok", true)
                    .put("subagent_id", subagentId)
                    .put("subagent_type", profile.name)
                    .put("description", description)
                    .put("model", modelLabel)
                    .put("effort", effortLabel)
                    .put("model_auto_selected", useOverride && autoGrant != null)
                    .put("status", SubagentActivitySnapshot.STATUS_COMPLETED)
                    .put("tool_calls", tracker.toolCount())
                    .put("summary", response.content)
                    .put(
                        "resume_hint",
                        "如需在此 Subagent 已有上下文基础上继续追问或深挖，可调用 subagent(resume=\"$subagentId\", prompt=\"...\", description=\"...\")。",
                    )
                    .toString(),
                command = terminalSnapshot,
            )
        } catch (throwable: Throwable) {
            val partial = (throwable as? AgentModelExecutionException)?.let { ex ->
                val partialHistory = priorHistory +
                    AgentModelClient.buildUserHistoryMessage(prompt, emptyList()) +
                    ex.transcript
                SubagentSessionStore.complete(conversationKey, subagentId, partialHistory)
                tracker.partialOutput()
            } ?: run {
                SubagentSessionStore.releaseRunning(conversationKey, subagentId)
                tracker.partialOutput()
            }

            // 命中硬约束时 childController 已被 cancel，这里要把它和「用户主动停止」区分开，
            // 否则回报会变成含糊的「已停止」，父 Agent 不知道该不该重试。
            val aborted = abortCode != null
            val cancelled = !aborted && (
                parentController.isCancelled ||
                    childController.isCancelled ||
                    throwable is AgentRunCancelledException
                )
            val errorMessage = when {
                aborted -> abortReason ?: "子智能体已中止"
                cancelled -> AppStrings.get(R.string.subagent_status_stopped, "已停止")
                else -> throwable.message ?: throwable.javaClass.simpleName
            }
            if (cancelled) {
                tracker.markCancelled(partial)
            } else {
                tracker.markFailed(errorMessage, partial)
            }
            val terminalSnapshot = publishSnapshot(force = true)

            if (parentController.isCancelled) {
                throw AgentRunCancelledException()
            }

            AgentModelClient.ToolResult(
                content = JSONObject()
                    .put("ok", false)
                    .put(
                        "code",
                        when {
                            aborted -> abortCode
                            cancelled -> "SUBAGENT_CANCELLED"
                            else -> "SUBAGENT_FAILED"
                        },
                    )
                    .put("subagent_id", subagentId)
                    .put("subagent_type", profile.name)
                    .put("description", description)
                    .put("model", modelLabel)
                    .put(
                        "status",
                        if (cancelled) {
                            SubagentActivitySnapshot.STATUS_CANCELLED
                        } else {
                            SubagentActivitySnapshot.STATUS_FAILED
                        },
                    )
                    .put("message", errorMessage)
                    .apply {
                        if (partial.isNotBlank()) put("partial_output", partial)
                        if (!cancelled) {
                            put(
                                "resume_hint",
                                "可调用 subagent(resume=\"$subagentId\", prompt=\"继续完成未完部分\", description=\"$description\") 恢复执行，或由主 Agent 直接接手。",
                            )
                        }
                    }
                    .toString(),
                command = terminalSnapshot,
            )
        } finally {
            SubagentRunRegistry.unregister(subagentId)
            controllerBinding.close()
        }
    }

    fun executeProfileManagement(toolCall: AgentModelClient.ToolCall): AgentModelClient.ToolResult {
        parentController.throwIfCancelled()
        val args = runCatching { JSONObject(toolCall.argumentsJson) }.getOrNull()
            ?: return errorResult("INVALID_ARGUMENTS", "subagent_profile 参数必须是合法的 JSON 对象")
        return when (val action = args.optString("action").trim().lowercase()) {
            "list" -> {
                val profiles = SubagentProfileCatalog.listAll()
                val items = JSONArray().also { array ->
                    profiles.forEach { profile ->
                        array.put(
                            JSONObject()
                                .put("name", profile.name)
                                .put("builtin", profile.builtin)
                                .put("description", profile.summary)
                                .put("when_to_use", profile.whenToUse)
                                .put("tools", JSONArray(profile.toolHighlights)),
                        )
                    }
                }
                AgentModelClient.ToolResult(
                    content = JSONObject()
                        .put("ok", true)
                        .put("action", "list")
                        .put("agents_dir", SubagentProfileCatalog.defaultAgentsDir().absolutePath)
                        .put("profiles", items)
                        .toString(),
                )
            }

            "get" -> {
                val name = args.optString("name").trim().lowercase()
                if (name.isEmpty()) return errorResult("INVALID_ARGUMENTS", "get 需要提供 name")
                val profile = SubagentProfileCatalog.get(name)
                    ?: return errorResult("SUBAGENT_NOT_FOUND", "未找到 Subagent Profile：$name")
                AgentModelClient.ToolResult(
                    content = JSONObject()
                        .put("ok", true)
                        .put("action", "get")
                        .put("name", profile.name)
                        .put("builtin", profile.builtin)
                        .put("description", profile.summary)
                        .put("when_to_use", profile.whenToUse)
                        .put("tools", JSONArray(profile.toolHighlights))
                        .put("disallowed_tools", JSONArray(profile.disallowedTools.toList()))
                        .put("prompt", profile.roleInstruction)
                        .apply { profile.filePath?.let { put("file_path", it) } }
                        .toString(),
                )
            }

            "save" -> {
                val name = args.optString("name").trim().lowercase()
                val description = args.optString("description").trim()
                val whenToUse = args.optString("when_to_use").trim()
                val prompt = args.optString("prompt").trim()
                val tools = args.optJSONArray("tools").toStringList()
                val disallowedTools = args.optJSONArray("disallowed_tools").toStringList()
                runCatching {
                    SubagentProfileCatalog.saveCustomProfile(
                        name = name,
                        description = description,
                        whenToUse = whenToUse,
                        tools = tools,
                        disallowedTools = disallowedTools,
                        prompt = prompt,
                    )
                }.fold(
                    onSuccess = { saved ->
                        AgentModelClient.ToolResult(
                            content = JSONObject()
                                .put("ok", true)
                                .put("action", "save")
                                .put("name", saved.name)
                                .put("description", saved.summary)
                                .put("tools", JSONArray(saved.toolHighlights))
                                .put("file_path", saved.filePath.orEmpty())
                                .put("message", "已保存自定义 Subagent \"${saved.name}\"，现在可直接通过 subagent(subagent_type=\"${saved.name}\", ...) 调用。")
                                .toString(),
                        )
                    },
                    onFailure = { error ->
                        errorResult("SUBAGENT_SAVE_FAILED", error.message ?: "保存自定义 Subagent 失败")
                    },
                )
            }

            "delete" -> {
                val name = args.optString("name").trim().lowercase()
                if (name.isEmpty()) return errorResult("INVALID_ARGUMENTS", "delete 需要提供 name")
                if (name in SubagentProfile.BUILTIN_NAMES) {
                    return errorResult("BUILTIN_SUBAGENT_IMMUTABLE", "内置 Subagent ($name) 不可删除")
                }
                val deleted = SubagentProfileCatalog.deleteCustomProfile(name)
                if (!deleted) {
                    return errorResult("SUBAGENT_NOT_FOUND", "未找到可删除的自定义 Subagent：$name")
                }
                AgentModelClient.ToolResult(
                    content = JSONObject()
                        .put("ok", true)
                        .put("action", "delete")
                        .put("name", name)
                        .toString(),
                )
            }

            else -> errorResult("INVALID_ARGUMENTS", "未知的 action：$action（可选：list, get, save, delete）")
        }
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return (0 until length())
            .mapNotNull { optString(it)?.trim()?.takeIf(String::isNotEmpty) }
    }

    private fun errorResult(code: String, message: String): AgentModelClient.ToolResult =
        AgentModelClient.ToolResult(
            content = JSONObject()
                .put("ok", false)
                .put("code", code)
                .put("message", message)
                .toString(),
        )

    private class StepTracker(
        private val subagentId: String,
        private val subagentType: String,
        private val description: String,
        private val prompt: String,
        private val model: String,
        private val effort: String,
        private val resumed: Boolean,
    ) {
        private val lock = Any()
        private val steps = mutableListOf<SubagentStepSnapshot>()
        private var totalToolSteps = 0
        private var status = SubagentActivitySnapshot.STATUS_RUNNING
        private var currentAction = AppStrings.get(R.string.subagent_i18n_action_thinking, "正在思考…")
        private val roundTexts = linkedMapOf<Int, StringBuilder>()
        private var finalOutput = ""
        private var errorText: String? = null
        private var latestTurnUsage: AgentTokenUsage? = null
        private var pendingStepUsage: AgentTokenUsage? = null
        private var compactionInputTokens = 0
        private var compactionCachedTokens = 0
        private var compactionCacheWriteTokens = 0
        private var compactionOutputTokens = 0
        private var compactionReasoningTokens = 0
        private var compactionLlmMs = 0L

        fun onChildEvent(event: AgentEvent): Boolean = synchronized(lock) {
            when (event) {
                is AgentEvent.RoundStarted -> {
                    pendingStepUsage = null
                    currentAction = if (event.round <= 1) {
                        AppStrings.get(R.string.subagent_i18n_action_thinking, "正在思考…")
                    } else {
                        AppStrings.get(R.string.subagent_i18n_action_thinking_round, "第 %1\$d 轮思考…", event.round)
                    }
                    true
                }

                is AgentEvent.AssistantBlockDelta -> when (event.kind) {
                    AgentEvent.AssistantBlockKind.THINKING -> {
                        val stepId = "thinking-${event.round}-${event.index}"
                        val existingIndex = steps.indexOfFirst { it.id == stepId }
                        if (existingIndex >= 0) {
                            val current = steps[existingIndex]
                            steps[existingIndex] = current.copy(
                                detail = (current.detail + event.delta).takeLastUtf16Safe(MAX_STEP_DETAIL_CHARS),
                                status = SubagentStepSnapshot.STATUS_RUNNING,
                            )
                        } else {
                            steps += SubagentStepSnapshot(
                                id = stepId,
                                kind = SubagentStepSnapshot.KIND_THINKING,
                                title = AppStrings.get(R.string.subagent_i18n_step_thinking, "思考"),
                                detail = event.delta.takeLastUtf16Safe(MAX_STEP_DETAIL_CHARS),
                                status = SubagentStepSnapshot.STATUS_RUNNING,
                            )
                        }
                        currentAction = AppStrings.get(R.string.subagent_i18n_action_thinking, "正在思考…")
                        false
                    }

                    AgentEvent.AssistantBlockKind.TEXT -> {
                        roundTexts.getOrPut(event.round) { StringBuilder() }.append(event.delta)
                        currentAction = AppStrings.get(R.string.subagent_i18n_action_summarizing, "正在整理汇报…")
                        false
                    }

                    AgentEvent.AssistantBlockKind.TOOL_CALL -> false
                }

                is AgentEvent.AssistantBlockEnd -> when (event.kind) {
                    AgentEvent.AssistantBlockKind.THINKING -> {
                        val stepId = "thinking-${event.round}-${event.index}"
                        val existingIndex = steps.indexOfFirst { it.id == stepId }
                        if (existingIndex >= 0) {
                            val current = steps[existingIndex]
                            steps[existingIndex] = current.copy(
                                detail = (event.replacementContent ?: current.detail)
                                    .trim()
                                    .takeLastUtf16Safe(MAX_STEP_DETAIL_CHARS),
                                status = SubagentStepSnapshot.STATUS_SUCCESS,
                            )
                        }
                        true
                    }

                    AgentEvent.AssistantBlockKind.TEXT -> {
                        if (event.replacementContent != null) {
                            roundTexts[event.round] = StringBuilder(event.replacementContent)
                        }
                        true
                    }

                    AgentEvent.AssistantBlockKind.TOOL_CALL -> false
                }

                is AgentEvent.ToolStarted -> {
                    finishRunningThinkingSteps()
                    val stepId = "tool-${event.round}-${event.toolCallId}"
                    val title = event.argsPreview.ifBlank { event.name }
                    val detail = event.command?.trim().orEmpty().takeUtf16Safe(MAX_STEP_DETAIL_CHARS)
                    if (steps.none { it.id == stepId }) {
                        totalToolSteps += 1
                        steps += SubagentStepSnapshot(
                            id = stepId,
                            kind = SubagentStepSnapshot.KIND_TOOL,
                            title = title,
                            detail = detail,
                            status = SubagentStepSnapshot.STATUS_RUNNING,
                            toolName = event.name,
                        )
                    }
                    currentAction = title
                    true
                }

                is AgentEvent.ToolFinished -> {
                    val stepId = "tool-${event.round}-${event.toolCallId}"
                    val existingIndex = steps.indexOfLast { it.id == stepId }
                    val stepStatus = if (event.success == false) {
                        SubagentStepSnapshot.STATUS_FAILED
                    } else {
                        SubagentStepSnapshot.STATUS_SUCCESS
                    }
                    if (existingIndex >= 0) {
                        val current = steps[existingIndex]
                        val combinedDetail = listOfNotNull(
                            current.detail.takeIf { it.isNotBlank() },
                            event.resultSummary.trim().takeIf { it.isNotBlank() },
                        ).joinToString("\n").takeUtf16Safe(MAX_STEP_DETAIL_CHARS)
                        steps[existingIndex] = current.copy(
                            status = stepStatus,
                            detail = combinedDetail,
                        )
                    }
                    currentAction = AppStrings.get(R.string.subagent_i18n_action_analyzing, "正在分析结果…")
                    true
                }

                is AgentEvent.UsageReceived -> {
                    if (event.usage.stepCount != null) {
                        latestTurnUsage = event.usage
                        pendingStepUsage = null
                    } else {
                        pendingStepUsage = event.usage
                    }
                    false
                }

                is AgentEvent.ContextCompaction -> {
                    if (event.phase == AgentEvent.ContextCompaction.PHASE_COMPLETED) {
                        event.usage?.let { usage ->
                            compactionInputTokens += usage.inputTokens ?: 0
                            compactionCachedTokens += usage.cachedTokens ?: 0
                            compactionCacheWriteTokens += usage.cacheWriteTokens ?: 0
                            compactionOutputTokens += usage.outputTokens ?: 0
                            compactionReasoningTokens += usage.reasoningTokens ?: 0
                            compactionLlmMs += usage.llmMs ?: 0L
                        }
                    }
                    false
                }

                else -> false
            }
        }

        fun markCompleted(content: String) = synchronized(lock) {
            finishRunningThinkingSteps()
            status = SubagentActivitySnapshot.STATUS_COMPLETED
            finalOutput = content.trim().takeUtf16Safe(MAX_OUTPUT_CHARS)
            val tools = toolCount()
            currentAction = if (tools > 0) {
                AppStrings.get(R.string.subagent_completed_with_tools, "完成 · %1\$d 次工具调用", tools)
            } else {
                AppStrings.get(R.string.subagent_status_completed, "完成")
            }
        }

        fun markFailed(error: String, partial: String) = synchronized(lock) {
            finishAllRunningSteps(SubagentStepSnapshot.STATUS_FAILED)
            status = SubagentActivitySnapshot.STATUS_FAILED
            errorText = error.takeUtf16Safe(1_000)
            if (partial.isNotBlank()) finalOutput = partial.takeUtf16Safe(MAX_OUTPUT_CHARS)
            currentAction = error.lineSequence().firstOrNull()?.takeUtf16Safe(80)
                ?: AppStrings.get(R.string.subagent_i18n_action_failed, "执行失败")
        }

        fun markCancelled(partial: String) = synchronized(lock) {
            finishAllRunningSteps(SubagentStepSnapshot.STATUS_FAILED)
            status = SubagentActivitySnapshot.STATUS_CANCELLED
            val stopped = AppStrings.get(R.string.subagent_status_stopped, "已停止")
            errorText = stopped
            if (partial.isNotBlank()) finalOutput = partial.takeUtf16Safe(MAX_OUTPUT_CHARS)
            currentAction = stopped
        }

        fun partialOutput(): String = synchronized(lock) {
            if (finalOutput.isNotBlank()) return finalOutput
            roundTexts.values
                .map { it.toString().trim() }
                .filter { it.isNotEmpty() }
                .joinToString("\n\n")
                .takeLastUtf16Safe(MAX_OUTPUT_CHARS)
        }

        fun toolCount(): Int = synchronized(lock) {
            totalToolSteps
        }

        fun snapshot(): SubagentActivitySnapshot = synchronized(lock) {
            val liveOutput = if (finalOutput.isNotBlank()) {
                finalOutput
            } else {
                roundTexts.values.lastOrNull()?.toString()?.trim().orEmpty().takeLastUtf16Safe(MAX_OUTPUT_CHARS)
            }
            val settled = latestTurnUsage
            val pending = pendingStepUsage
            val totalInput = (settled?.inputTokens ?: 0) + (pending?.inputTokens ?: 0) + compactionInputTokens
            val totalCached = (settled?.cachedTokens ?: 0) + (pending?.cachedTokens ?: 0) + compactionCachedTokens
            val totalCacheWrite = (settled?.cacheWriteTokens ?: 0) + (pending?.cacheWriteTokens ?: 0) + compactionCacheWriteTokens
            val totalOutput = (settled?.outputTokens ?: 0) + (pending?.outputTokens ?: 0) + compactionOutputTokens
            val totalReasoning = (settled?.reasoningTokens ?: 0) + (pending?.reasoningTokens ?: 0) + compactionReasoningTokens
            val totalLlmMs = (settled?.llmMs ?: 0L) + (pending?.llmMs ?: 0L) + compactionLlmMs
            val usageSnapshot = if (
                totalInput > 0 || totalCached > 0 || totalCacheWrite > 0 || totalOutput > 0 || totalLlmMs > 0L
            ) {
                SubagentUsageSnapshot(
                    inputTokens = totalInput,
                    cachedTokens = totalCached,
                    cacheWriteTokens = totalCacheWrite,
                    outputTokens = totalOutput,
                    reasoningTokens = totalReasoning,
                    llmMs = totalLlmMs,
                )
            } else null
            val retainedSteps = steps.takeLast(MAX_STEPS)
            SubagentActivitySnapshot(
                subagentId = subagentId,
                subagentType = subagentType,
                description = description,
                prompt = prompt,
                model = model,
                effort = effort,
                resumed = resumed,
                status = status,
                currentAction = currentAction,
                steps = retainedSteps,
                output = liveOutput,
                error = errorText,
                usage = usageSnapshot,
                totalToolSteps = totalToolSteps,
                omittedSteps = (steps.size - retainedSteps.size).coerceAtLeast(0),
            )
        }

        private fun finishRunningThinkingSteps() {
            for (index in steps.indices) {
                val step = steps[index]
                if (step.kind == SubagentStepSnapshot.KIND_THINKING &&
                    step.status == SubagentStepSnapshot.STATUS_RUNNING
                ) {
                    steps[index] = step.copy(status = SubagentStepSnapshot.STATUS_SUCCESS)
                }
            }
        }

        private fun finishAllRunningSteps(terminalStatus: String) {
            for (index in steps.indices) {
                val step = steps[index]
                if (step.status == SubagentStepSnapshot.STATUS_RUNNING) {
                    steps[index] = step.copy(status = terminalStatus)
                }
            }
        }
    }

    companion object {
        private const val PROGRESS_THROTTLE_NANOS = 200_000_000L
        private const val MAX_SNAPSHOT_PROMPT_CHARS = 4_000
        private const val MAX_STEP_DETAIL_CHARS = 2_000
        private const val MAX_OUTPUT_CHARS = 12_000
        private const val MAX_STEPS = 48
    }
}

/** 子智能体并行计数：同一主 Agent（按对话）下同时存活的子智能体总数。 */
internal object SubagentConcurrency {
    private val active = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()

    @Synchronized
    fun activeCount(key: String): Int = active[key]?.get() ?: 0

    @Synchronized
    fun tryAcquire(key: String, limit: Int): Boolean {
        if (limit <= 0) return false
        val counter = active.getOrPut(key) { java.util.concurrent.atomic.AtomicInteger() }
        while (true) {
            val current = counter.get()
            if (current >= limit) return false
            if (counter.compareAndSet(current, current + 1)) return true
        }
    }

    @Synchronized
    fun release(key: String) {
        val counter = active[key] ?: return
        if (counter.decrementAndGet() <= 0) active.remove(key, counter)
    }
}
