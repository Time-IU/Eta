package io.github.mangi.eta.agent.model.provider

import io.github.mangi.eta.agent.model.AgentHistoryTrimmer
import io.github.mangi.eta.agent.model.AgentHistoryGuidance
import io.github.mangi.eta.agent.model.AgentToolDirectory
import io.github.mangi.eta.agent.model.AgentToolResultPreviews
import io.github.mangi.eta.agent.model.AgentToolSchemaCompactor
import io.github.mangi.eta.agent.model.LocalToolProfile
import io.github.mangi.eta.agent.model.LocalToolProfileStore
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.prompt.AgentToolPolicyStore
import io.github.mangi.eta.agent.prompt.PromptCustomizationStore
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.memory.AgentMemoryContext
import io.github.mangi.eta.agent.skill.SkillContext
import io.github.mangi.eta.agent.roleplay.RoleplayRunContext
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.agent.tool.AgentToolCapabilities
import io.github.mangi.eta.agent.tool.AgentToolRequirements
import io.github.mangi.eta.data.model.AnthropicProviderSetting
import io.github.mangi.eta.data.model.CustomBody
import io.github.mangi.eta.data.model.CustomHeader
import io.github.mangi.eta.data.model.GeminiEndpointMode
import io.github.mangi.eta.data.model.GeminiProviderSetting
import io.github.mangi.eta.data.model.OpenAiEndpointMode
import io.github.mangi.eta.data.model.ModelReasoningCapabilities
import io.github.mangi.eta.data.model.ProviderAuthModes
import io.github.mangi.eta.data.model.ProviderTypes
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.data.provider.BuiltinProviders
import io.github.mangi.eta.data.provider.GeminiModelCapabilities
import io.github.mangi.eta.data.provider.ProviderSourceRegistry
import io.github.mangi.eta.data.provider.isLocalEndpoint
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import io.github.mangi.eta.agent.terminal.TerminalExecutionContext
import org.json.JSONArray
import org.json.JSONObject
import io.github.mangi.eta.agent.model.AgentContextSnapshot
import io.github.mangi.eta.agent.model.AgentConversationCodec
import io.github.mangi.eta.agent.model.AgentLoop
import io.github.mangi.eta.agent.model.AgentPromptBuilder
import io.github.mangi.eta.agent.model.AgentToolBatchRecovery
import io.github.mangi.eta.agent.model.AssistantScreenContextProjection
import io.github.mangi.eta.agent.model.format.AgentTraceFormatter
import io.github.mangi.eta.agent.model.provider.gemini.GeminiEphemeralState

internal object AgentModelClient {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }
    private val traceFormatter = AgentTraceFormatter()

    fun loadConfig(): ModelConfig {
        val runtimeJson = Prefs.getString(Prefs.Keys.AGENT_RUNTIME_CONFIG_JSON)
        if (runtimeJson.isNotBlank()) {
            runCatching {
                json.decodeFromString<ModelConfig>(runtimeJson)
            }.getOrNull()?.let { runtime ->
                val thinkingAllowed = Prefs.isEnabled(Prefs.Keys.AGENT_THINKING_ENABLED)
                val effort = if (thinkingAllowed) {
                    runtime.effectiveReasoningEffort
                } else {
                    ReasoningEffort.OFF
                }
                return runtime.copy(
                    terminalTools = Prefs.isEnabled(Prefs.Keys.AGENT_TERMINAL_TOOLS),
                    browserTools = Prefs.isEnabled(Prefs.Keys.AGENT_BROWSER_TOOLS),
                    deviceDirectTools = Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_DIRECT_TOOLS),
                    deviceSensitiveReadTools =
                        Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_SENSITIVE_READ_TOOLS),
                    deviceSensitiveActionTools =
                        Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_SENSITIVE_ACTION_TOOLS),
                    thinkingEnabled = effort.enablesReasoning,
                    reasoningEffort = effort,
                    autoCompactionEnabled = Prefs.isEnabled(Prefs.Keys.AGENT_AUTO_COMPACTION_ENABLED),
                    subagentTools = Prefs.isEnabled(Prefs.Keys.AGENT_SUBAGENT_ENABLED),
                )
            }
        }
        return ModelConfig(
            providerId = "builtin-openai",
            providerName = "OpenAI",
            providerType = ProviderTypes.OPENAI_COMPATIBLE,
            providerSourceType = ProviderSourceRegistry.resolve(
                providerId = "builtin-openai",
                baseUrl = "https://api.openai.com/v1",
                providerType = ProviderTypes.OPENAI_COMPATIBLE,
            ),
            baseUrl = "https://api.openai.com/v1",
            apiKey = "",
            model = "gpt-5.5",
            modelDisplayName = "GPT-5.5",
            systemPrompt = BuiltinProviders.DEFAULT_SYSTEM_PROMPT,
            autoCompactionEnabled = Prefs.isEnabled(Prefs.Keys.AGENT_AUTO_COMPACTION_ENABLED),
            subagentTools = Prefs.isEnabled(Prefs.Keys.AGENT_SUBAGENT_ENABLED),
            terminalTools = Prefs.isEnabled(Prefs.Keys.AGENT_TERMINAL_TOOLS),
            browserTools = Prefs.isEnabled(Prefs.Keys.AGENT_BROWSER_TOOLS),
            deviceDirectTools = Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_DIRECT_TOOLS),
            deviceSensitiveReadTools =
                Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_SENSITIVE_READ_TOOLS),
            deviceSensitiveActionTools =
                Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_SENSITIVE_ACTION_TOOLS),
            thinkingEnabled = Prefs.isEnabled(Prefs.Keys.AGENT_THINKING_ENABLED),
            reasoningEffort = ReasoningEffort.fromLegacy(
                Prefs.isEnabled(Prefs.Keys.AGENT_THINKING_ENABLED)
            ),
        )
    }

    internal fun resolveToolProfile(
        config: ModelConfig,
        snapshot: LocalToolProfile?,
        hasToolFilter: Boolean,
    ): LocalToolProfile = snapshot ?: LocalToolProfileStore.current(config.providerId, config.model).let {
        // Preserve legacy behavior for non-conversation callers with their own tool filter.
        if (it.isTaskTemplate && hasToolFilter) LocalToolProfile.FULL else it
    }

    fun complete(
        config: ModelConfig,
        prompt: String,
        toolExecutor: ToolExecutor,
        images: List<ModelImage> = emptyList(),
        history: List<ConversationMessage> = emptyList(),
        provider: AgentProviderClient = ProviderClientFactory.getClient(config),
        runController: AgentRunController = AgentRunController(),
        skillContext: SkillContext = SkillContext.EMPTY,
        memoryContext: AgentMemoryContext = AgentMemoryContext.DISABLED,
        additionalTools: JSONArray = JSONArray(),
        executionContext: TerminalExecutionContext? = null,
        capabilitiesProvider: () -> AgentToolCapabilities = { AgentToolCapabilities(rootAvailable = false) },
        sessionId: String = java.util.UUID.randomUUID().toString(),
        compactOnly: Boolean = false,
        operationId: String = sessionId,
        initialUserMessageId: String = "user-$operationId",
        initialSupplementIndex: Int = 0,
        roleplayContext: RoleplayRunContext? = null,
        rewriteReply: Boolean = false,
        assistantScreenContext: String = "",
        extraSystemContext: String = "",
        toolFilter: ((JSONArray) -> JSONArray)? = null,
        onContextSnapshot: (AgentContextSnapshot) -> Unit = {},
        onTranscript: (List<ConversationMessage>) -> Unit = {},
        restrictedToolNames: Set<String>? = null,
        resultPreviewSourceAllowed: ((String) -> Boolean)? = null,
        conversationToolProfile: LocalToolProfile? = null,
        onEvent: (AgentEvent) -> Unit = {}
    ): ModelResponse.Text {
        config.validate()
        // 自定义提示词与工具白名单是正式配置：每次 run 开始读一次，避免轮内改动让前缀反复失效。
        val customization = PromptCustomizationStore.load()
        val toolPolicy = AgentToolPolicyStore.load()
        val localProfile = resolveToolProfile(config, conversationToolProfile, restrictedToolNames != null || toolFilter != null)
        val requestConfig = localProfile.requestConfig(config)
        val resultPreviews = if (localProfile.isTaskTemplate && resultPreviewSourceAllowed != null && !compactOnly && !rewriteReply) {
            AgentToolResultPreviews()
        } else null
        val initialCapabilities = capabilitiesProvider()
        val prepared = AgentPromptBuilder.buildInitialMessages(
            requestConfig,
            prompt,
            images,
            history,
            skillContext,
            memoryContext,
            rootAvailable = initialCapabilities.rootAvailable,
            roleplayContext = roleplayContext,
            executionContext = executionContext,
            virtualScreenEnabled = initialCapabilities.virtualScreenEnabled,
            virtualScreenFallbackEnabled = initialCapabilities.virtualScreenFallbackEnabled,
            customization = customization,
            localProfile = localProfile,
            extraSystemContext = extraSystemContext,
        )
        val (messages, systemCount) = prepared
        if (rewriteReply) {
            messages.put(messages.length() - 1, AgentConversationCodec.userTextMessage(
                "请只改写下面这条角色回复，保持已有事实与实际工具结果，以当前角色设定改善表达。" +
                    "这不是重新执行任务；不得调用任何工具、重读设备、更新记忆或编造缺失证据。只输出替代正文。\n" +
                    "<reply_to_rewrite>\n$prompt\n</reply_to_rewrite>",
            ))
        } else if (!compactOnly) {
            messages.getJSONObject(messages.length() - 1).put("_eta_message_id", initialUserMessageId)
            AssistantScreenContextProjection.attach(messages.getJSONObject(messages.length() - 1), assistantScreenContext)
        }
        if (!compactOnly && config.providerType == ProviderTypes.GEMINI) {
            GeminiEphemeralState.markRunStart(messages.getJSONObject(messages.length() - 1))
        }
        if (compactOnly) messages.remove(messages.length() - 1)
        val transcript = JSONArray()
        // MCP 工具只在 run 开始时压一次：每轮重复解析这 190KB JSON 纯属浪费。
        val remoteToolNames = (0 until additionalTools.length()).mapNotNull { index ->
            additionalTools.optJSONObject(index)?.optJSONObject("function")?.optString("name")
                ?.takeIf { it.startsWith("mcp_") }
        }.toSet()
        val compactedAdditionalTools = if (additionalTools.length() == 0) {
            additionalTools
        } else {
            JSONArray(additionalTools.toString()).also { AgentToolSchemaCompactor.compactMcp(it) }

        }
        fun toolsFor(capabilities: AgentToolCapabilities): JSONArray {
            val built = AgentToolDirectory.build(
                terminalTools = config.terminalTools,
                browserTools = config.browserTools,
                deviceDirectTools = config.deviceDirectTools,
                deviceSensitiveReadTools = config.deviceSensitiveReadTools,
                deviceSensitiveActionTools = config.deviceSensitiveActionTools,
                skillGitHubDiscovery = true,
                skillGitHubInstall = true,
                memoryTools = memoryContext.enabled,
                memoryWritable = roleplayContext == null,
                capabilities = capabilities,
                localWebSearch = !config.usesHostedWebSearch,
                localProfile = localProfile,
                policy = toolPolicy,
                additionalTools = compactedAdditionalTools,
                restrictedToolNames = restrictedToolNames,
                rewriteReply = rewriteReply,
            )
            // 子代理用 toolFilter 在父工具目录上裁剪；主运行不传，走原样。
            val enabled = JSONArray().also { result ->
                for (index in 0 until built.length()) {
                    val schema = built.getJSONObject(index)
                    val name = schema.optJSONObject("function")?.optString("name").orEmpty()
                    if (Prefs.isToolEnabled(name) && (name != AgentHistoryGuidance.toolName ||
                            AgentToolPolicyStore.load().allows(name))) result.put(schema)
                }
            }
            return if (localProfile == LocalToolProfile.CHAT) enabled else toolFilter?.invoke(enabled) ?: enabled
        }
        val tools = toolsFor(initialCapabilities)
        val templateInitialTools = if (localProfile.isTaskTemplate) toolNames(tools) else null
        fun templateScoped(catalog: JSONArray): JSONArray {
            val allowed = templateInitialTools ?: return catalog
            return JSONArray().also { scoped ->
                for (i in 0 until catalog.length()) {
                    val entry = catalog.getJSONObject(i)
                    if (toolName(entry) in allowed) scoped.put(entry)
                }
            }
        }
        // 只在请求侧丢最老轮次：数据库与界面一条不删；系统提示、记忆与当前输入永不裁。
        val historyNoticeReserve = if (AgentHistoryGuidance.hasSchema(tools)) AgentHistoryGuidance.reserveTokens else 0
        val trimOutcome = if (rewriteReply || compactOnly) AgentHistoryTrimmer.Outcome() else
            AgentHistoryTrimmer.trimInPlace(
                messages = messages,
                systemCount = systemCount,
                contextWindow = config.knownContextWindow,
                minKeepRounds = if (localProfile == LocalToolProfile.CHAT) AgentHistoryTrimmer.MIN_KEEP_ROUNDS else 0,
                legacyBudget = localProfile == LocalToolProfile.CHAT,
                estimateReservedTokens = { AgentHistoryTrimmer.estimateTokens(tools.toString()) + historyNoticeReserve },
            )
        if (trimOutcome.omittedMessages > 0) {
            onEvent(AgentEvent.HistoryTrimmed(trimOutcome.omittedMessages, trimOutcome.omittedUserRounds))
        }
        onEvent(
            AgentEvent.RunStarted(
                initialImages = images.size,
                initialImageBytes = images.sumOf { it.bytes },
                toolCount = tools.length(),
                terminalTools = config.terminalTools
            )
        )
        // 工具目录与系统提示都是请求前缀，按轮重算会让一次瞬时状态抖动废掉整段缓存。
        // Root 授权真正变化时整体重建；其余能力只增不减：短暂不可用的工具仍保留，执行时自行报告错误码。
        var promptRootAvailable = initialCapabilities.rootAvailable
        var publishedTools = tools
        var promptVirtualScreenEnabled = initialCapabilities.virtualScreenEnabled
        var promptVirtualScreenFallbackEnabled = initialCapabilities.virtualScreenFallbackEnabled
        fun historyStillEnabled() = Prefs.isToolEnabled(AgentHistoryGuidance.toolName) &&
            AgentToolPolicyStore.load().allows(AgentHistoryGuidance.toolName)
        fun toolsForRound(): JSONArray {
            val capabilities = capabilitiesProvider()
            if (capabilities.rootAvailable != promptRootAvailable ||
                capabilities.virtualScreenEnabled != promptVirtualScreenEnabled ||
                capabilities.virtualScreenFallbackEnabled != promptVirtualScreenFallbackEnabled) {
                val systemMessages = AgentPromptBuilder.buildSystemMessages(
                    requestConfig, skillContext, memoryContext, capabilities.rootAvailable, roleplayContext, executionContext, extraSystemContext, capabilities.virtualScreenEnabled, capabilities.virtualScreenFallbackEnabled, customization, localProfile,
                )
                for (index in 0 until systemMessages.length()) {
                    messages.put(index, systemMessages.getJSONObject(index))
                }
                promptRootAvailable = capabilities.rootAvailable
                promptVirtualScreenEnabled = capabilities.virtualScreenEnabled
                promptVirtualScreenFallbackEnabled = capabilities.virtualScreenFallbackEnabled
                publishedTools = templateScoped(toolsFor(capabilities))
                return publishedTools
            }
            val published = toolNames(publishedTools)
            val added = templateScoped(toolsFor(capabilities)).let { fresh ->
                (0 until fresh.length()).map(fresh::getJSONObject).filter { toolName(it) !in published }
            }
            // Unlike transient device capabilities, an explicit history disable must not
            // leave a stale schema (and retrieval hint) in subsequent rounds.
            if (AgentHistoryGuidance.hasSchema(publishedTools) && !historyStillEnabled()) {
                publishedTools = JSONArray().also { filtered ->
                    for (i in 0 until publishedTools.length()) {
                        val entry = publishedTools.getJSONObject(i)
                        if (toolName(entry) != AgentHistoryGuidance.toolName) filtered.put(entry)
                    }
                }
            }
            if (added.isNotEmpty()) {
                publishedTools = JSONArray(publishedTools.toString()).also { merged -> added.forEach(merged::put) }
            }
            return publishedTools
        }
        val loop = AgentLoop(
            transcript = transcript,
            systemCount = systemCount,
            operationId = operationId,
            onContextSnapshot = if (rewriteReply) ({ _ -> }) else onContextSnapshot,
            onTranscript = onTranscript,
            sessionId = sessionId,
            config = requestConfig,
            messages = messages,
            tools = tools,
            provider = provider,
            toolExecutor = ToolExecutor { call ->
                if (!Prefs.isToolEnabled(call.name) || !toolPolicy.allows(call.name) ||
                    (call.name == AgentHistoryGuidance.toolName && !historyStillEnabled())) {
                    ToolResult(JSONObject().put("ok", false).put("code", "TOOL_NOT_ALLOWED_BY_POLICY")
                        .put("message", "该工具不在本次工具白名单中，未执行").toString())
                } else if (localProfile == LocalToolProfile.CHAT ||
                    (templateInitialTools != null && call.name !in templateInitialTools)) {
                    ToolResult(JSONObject().put("ok", false).put("code", "TOOL_NOT_ALLOWED_BY_PROFILE")
                        .put("message", "该工具不在本轮任务模板中，未执行").toString())
                } else if (restrictedToolNames != null && call.name !in restrictedToolNames) {
                    ToolResult(JSONObject().put("ok", false).put("code", "REVIEW_TOOL_DENIED")
                        .put("message", "此工具不属于自动复盘能力").toString())
                } else {
                    val unavailable = AgentToolRequirements.find(call.name)
                        ?.let { capabilitiesProvider().unavailableCode(call.name) }
                    if (unavailable == null) {
                        val refArgs = AgentToolResultPreviews.referenceArguments(call)
                        if (refArgs == null) {
                            toolExecutor.execute(call)
                        } else if (call.name == "read_file" && resultPreviews != null && resultPreviewSourceAllowed != null) {
                            val livePolicy = AgentToolPolicyStore.load()
                            val capabilities = capabilitiesProvider()
                            val fileAllowed = livePolicy.allows(call.name) && resultPreviewSourceAllowed(call.name)
                            resultPreviews.read(refArgs, capabilities.rootAvailable) { source ->
                                fileAllowed && Prefs.isToolEnabled(source) && toolPolicy.allows(source) &&
                                    livePolicy.allows(source) && templateInitialTools?.contains(source) == true &&
                                    resultPreviewSourceAllowed(source) && capabilities.unavailableCode(source) == null
                            }
                        } else {
                            ToolResult(JSONObject().put("ok", false).put("code", "UNSUPPORTED_FILE_REFERENCE")
                                .put("message", "结果引用只能由当前运行的 read_file 分页读取，本次未执行").toString(), sensitive = true)
                        }
                    } else {
                        ToolResult(
                            JSONObject().put("ok", false).put("code", unavailable)
                                .put("message", "该工具当前不可用（$unavailable），本次未执行").toString(),
                        )
                    }
                }
            },
            runController = runController,
            traceFormatter = traceFormatter,
            onEvent = onEvent,
            purpose = if (rewriteReply) ProviderRequestPurpose.REPLY_REWRITE else ProviderRequestPurpose.CHAT,
            localToolProfile = localProfile,
            roleplayContext = roleplayContext,
            initialSupplementIndex = initialSupplementIndex,
            remoteToolNames = remoteToolNames,
            toolsForRound = ::toolsForRound,
            historyOmitted = trimOutcome.omittedMessages > 0,
            resultPreviews = resultPreviews,
            previewRootAvailable = { capabilitiesProvider().rootAvailable },
        )
        val result = try {
            if (compactOnly) loop.compactOnly() else loop.run()
        } catch (throwable: Throwable) {
            throw AgentModelExecutionException(
                cause = throwable,
                contextSnapshot = if (rewriteReply) null else loop.contextSnapshot(),
                reasoningContent = loop.reasoningSnapshot(),
                transcript = AgentToolBatchRecovery.completeInterrupted(AgentConversationCodec.transcript(
                    transcript,
                    0,
                    loop.sensitiveToolCallIdsSnapshot(),
                )),
            )
        }
        return ModelResponse.Text(
            content = result.content,
            contextSnapshot = if (rewriteReply) null else loop.contextSnapshot(),
            reasoningContent = result.reasoningContent,
            transcript = AgentConversationCodec.transcript(
                transcript,
                0,
                result.sensitiveToolCallIds,
            ),
        )
    }

    private fun toolName(tool: JSONObject): String? = tool.optJSONObject("function")?.optString("name")

    private fun toolNames(tools: JSONArray): Set<String> =
        (0 until tools.length()).mapNotNullTo(mutableSetOf()) { toolName(tools.getJSONObject(it)) }

    private fun ModelConfig.validate() {
        require(baseUrl.isNotBlank()) {
            AppStrings.get(R.string.model_err_base_url_required, "请先配置 API 地址")
        }
        when {
            ProviderAuthModes.isBorrowedVendor(authMode) -> Unit
            authMode == ProviderAuthModes.API_KEY -> require(apiKey.isNotBlank() || baseUrl.isLocalEndpoint()) {
                AppStrings.get(R.string.model_err_api_key_required, "请先配置 API Key")
            }
            ProviderAuthModes.isOAuth(authMode) -> {
                require(providerId.isNotBlank()) {
                    AppStrings.get(
                        R.string.model_err_oauth_provider_required,
                        "账号登录缺少服务商标识，请重新选择服务商",
                    )
                }
                require(apiKey.isEmpty()) {
                    AppStrings.get(
                        R.string.model_err_oauth_api_key_forbidden,
                        "账号登录配置不能包含 API Key",
                    )
                }
            }
            else -> error(
                AppStrings.get(R.string.model_err_auth_mode_unsupported, "不支持的服务商认证方式")
            )
        }
        require(model.isNotBlank()) {
            AppStrings.get(R.string.model_err_model_required, "请先配置模型名")
        }
        require(
            reasoningCapabilities?.mandatory != true ||
                effectiveReasoningEffort != ReasoningEffort.OFF
        ) {
            AppStrings.get(
                R.string.model_err_mandatory_thinking,
                "当前模型强制启用思考，不能选择 Off 或禁用思考权限",
            )
        }
        if (extraBodyJson.isNotBlank()) {
            runCatching { JSONObject(extraBodyJson) }
                .getOrElse { throwable ->
                    error(
                        AppStrings.get(
                            R.string.model_err_extra_body_invalid,
                            "额外请求体 JSON 无效：%1\$s",
                            throwable.message ?: throwable.javaClass.simpleName,
                        )
                    )
                }
        }
    }

    fun buildUserHistoryMessage(
        text: String,
        images: List<ModelImage>,
    ): ConversationMessage =
        AgentConversationCodec.durableMessage(AgentConversationCodec.userMessage(text, images))

    internal fun summarizeOpenUriArguments(argumentsJson: String): String =
        traceFormatter.summarizeOpenUriArguments(argumentsJson)

    internal fun summarizeBrowserToolArguments(argumentsJson: String): String =
        traceFormatter.summarizeBrowserArguments(argumentsJson)

    internal fun summarizeToolResult(toolName: String, result: ToolResult): String =
        traceFormatter.summarizeResult(toolName, result)

    @Serializable
    data class ModelConfig(
        val providerId: String = "",
        val providerName: String = "",
        val providerType: String = ProviderTypes.OPENAI_COMPATIBLE,
        val providerSourceType: String = "",
        val baseUrl: String,
        val apiKey: String,
        val model: String,
        val modelDisplayName: String = "",
        val contextWindow: Int? = null,
        val systemPrompt: String,
        val anthropicVersion: String = AnthropicProviderSetting.DEFAULT_ANTHROPIC_VERSION,
        val openAiEndpointMode: String = OpenAiEndpointMode.CHAT_COMPLETIONS,
        val geminiEndpointMode: String = GeminiEndpointMode.AI_STUDIO,
        val vertexProject: String = "",
        val vertexLocation: String = GeminiProviderSetting.DEFAULT_VERTEX_LOCATION,
        val hostedWebSearchEnabled: Boolean = false,
        val supportsSearchSuggestions: Boolean = false,
        val terminalTools: Boolean = false,
        val browserTools: Boolean = true,
        val deviceDirectTools: Boolean = true,
        val deviceSensitiveReadTools: Boolean = false,
        val deviceSensitiveActionTools: Boolean = false,
        val thinkingEnabled: Boolean = false,
        val reasoningEffort: ReasoningEffort? = null,
        val reasoningCapabilities: ModelReasoningCapabilities? = null,
        val extraBodyJson: String = "",
        val customHeaders: List<CustomHeader> = emptyList(),
        val customBody: List<CustomBody> = emptyList(),
        val autoCompactionEnabled: Boolean = Prefs.Keys.BOOLEAN_DEFAULTS.getValue(Prefs.Keys.AGENT_AUTO_COMPACTION_ENABLED),
        val subagentTools: Boolean = Prefs.Keys.BOOLEAN_DEFAULTS.getValue(Prefs.Keys.AGENT_SUBAGENT_ENABLED),
        val authMode: String = ProviderAuthModes.API_KEY,
        val configuredModelId: String? = null,
    ) {
        val usesHostedWebSearch: Boolean
            get() = hostedWebSearchEnabled && when (providerType) {
                ProviderTypes.OPENAI_COMPATIBLE -> openAiEndpointMode == OpenAiEndpointMode.RESPONSES
                ProviderTypes.GEMINI -> GeminiEndpointMode.normalize(geminiEndpointMode) == GeminiEndpointMode.AI_STUDIO &&
                    supportsSearchSuggestions && GeminiModelCapabilities.supportsHostedSearch(model)
                else -> false
            }

        val hostedWebSearchToolName: String
            get() = if (providerType == ProviderTypes.GEMINI) "google_search" else "web_search"

        val effectiveReasoningEffort: ReasoningEffort
            get() = reasoningEffort ?: ReasoningEffort.fromLegacy(thinkingEnabled)

        /** 未知窗口不阻断对话：只关闭依赖窗口的自动压缩，手动压缩与服务商溢出错误照常可用。 */
        val knownContextWindow: Int?
            get() = contextWindow?.takeIf { it > 0 }
    }

    @Serializable
    data class ConversationMessage(
        val role: String,
        val content: String = "",
        val contentJson: String = "",
        val toolCallId: String = "",
        val reasoningContent: String = "",
        val toolCallsJson: String = "",
        val contextSummary: Boolean = false,
        val compactedUserTurns: Int = 0,
        val summaryThroughUserTurn: Int = 0,
        val messageId: String = "",
        val compactionArchiveId: String = "",
    )

    fun interface ToolExecutor {
        fun execute(toolCall: ToolCall): ToolResult
    }

    data class ToolCall(
        val id: String,
        val name: String,
        val argumentsJson: String,
        val round: Int = 1,
    )

    data class ToolResult(
        val content: String,
        val images: List<ModelImage> = emptyList(),
        /**
         * 敏感结果仍会供当前 Agent loop 使用，但工具参数与原始结果不会进入持久会话。
         * 最终 assistant 自己组织的答复不受此标记影响。
         */
        val sensitive: Boolean = false,
        val command: String? = null,
    )

    /** 图片引用：入口侧可为本地 URI/路径，进入模型协议前必须解析为远程 URL 或 data URL。 */
    data class ModelImage(
        val reference: String,
        val mimeType: String,
        val bytes: Int,
        val width: Int? = null,
        val height: Int? = null,
        val source: String = "unknown",
        /** 截图已具有可上传编码，跨进程物化时保留字节，不走附件转码。 */
        val preserveOriginal: Boolean = false,
    )

    sealed interface ModelResponse {
        data class Text(
            val content: String,
            val reasoningContent: String = "",
            val transcript: List<ConversationMessage> = emptyList(),
            val contextSnapshot: AgentContextSnapshot? = null,
        ) : ModelResponse
    }

}

internal class AgentModelExecutionException(
    cause: Throwable,
    val reasoningContent: String,
    val transcript: List<AgentModelClient.ConversationMessage>,
    val contextSnapshot: AgentContextSnapshot? = null,
) : RuntimeException(cause.message ?: cause.javaClass.simpleName, cause)
