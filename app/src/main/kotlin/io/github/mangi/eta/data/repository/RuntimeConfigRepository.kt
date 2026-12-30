package io.github.mangi.eta.data.repository

import android.content.SharedPreferences
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.data.datastore.SettingsDataStore
import io.github.mangi.eta.data.model.GeminiEndpointMode
import io.github.mangi.eta.data.model.GeminiProviderSetting
import io.github.mangi.eta.data.model.AnthropicProviderSetting
import io.github.mangi.eta.data.model.AssistantOverlaySettings
import io.github.mangi.eta.data.model.ConversationTitleSettings
import io.github.mangi.eta.data.model.CustomProviderSetting
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ModelReasoningCapabilities
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import io.github.mangi.eta.data.model.OpenAiEndpointMode
import io.github.mangi.eta.data.model.ProviderSetting
import io.github.mangi.eta.data.model.ProviderAuthModes
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.data.model.SubagentSettings
import io.github.mangi.eta.data.model.SubagentModelIndex
import io.github.mangi.eta.data.model.SubagentProfileDefault
import io.github.mangi.eta.data.model.enabledModel
import io.github.mangi.eta.data.model.runtimeProviderType
import io.github.mangi.eta.data.model.selectedOrFirstModel
import io.github.mangi.eta.data.provider.GeminiModelCapabilities
import io.github.mangi.eta.data.provider.ProviderSourceRegistry
import io.github.mangi.eta.data.provider.ProviderConnectionProfile
import io.github.mangi.eta.data.provider.ReasoningCapabilityResolver
import io.github.libxposed.service.XposedService
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal object RuntimeConfigRepository {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun selectedProviderIdFlow() = SettingsDataStore.selectedProviderIdFlow()

    fun selectedModelIdFlow() = SettingsDataStore.selectedModelIdFlow()

    fun cachedSelectedProviderId(): String? = SettingsDataStore.cachedSettingsOrNull()?.selectedProviderId

    fun cachedSelectedModelId(): String? = SettingsDataStore.cachedSettingsOrNull()?.selectedModelId

    fun subagentSettingsFlow() = SettingsDataStore.subagentSettingsFlow()

    suspend fun setSubagentSettings(settings: SubagentSettings) {
        SettingsDataStore.setSubagentSettings(settings)
    }

    suspend fun compareAndSetSubagentSettings(expected: SubagentSettings, next: SubagentSettings): Boolean =
        SettingsDataStore.compareAndSetSubagentSettings(expected, next)

    fun conversationTitleSettingsFlow() = SettingsDataStore.conversationTitleSettingsFlow()

    suspend fun setConversationTitleSettings(settings: ConversationTitleSettings) {
        SettingsDataStore.setConversationTitleSettings(settings)
    }

    fun assistantOverlaySettingsFlow() = SettingsDataStore.assistantOverlaySettingsFlow()

    suspend fun setAssistantOverlaySettings(settings: AssistantOverlaySettings) {
        SettingsDataStore.setAssistantOverlaySettings(settings)
    }

    /**
     * 解析全局对话浮窗助手（电源键 / 系统助手入口）实际运行所用的模型与思考配置。
     *
     * 指定了独立浮窗模型且仍启用时优先使用，否则平滑回退到全局主模型；
     * 思考等级未显式指定时跟随全局默认思考开关与模型默认档位。
     */
    suspend fun assistantOverlayRuntimeConfig(): AgentModelClient.ModelConfig? {
        val settings = SettingsDataStore.assistantOverlaySettings()
        val customModelId = settings.modelId?.takeIf { it.isNotBlank() }
        val base = if (customModelId != null) {
            ProviderRepository.ensureBuiltInsMerged()
            ProviderRepository.allProviders().enabledModel(customModelId)?.let { (provider, model) ->
                buildRuntimeConfig(provider, model)
            }
        } else {
            null
        } ?: currentRuntimeConfig() ?: return null
        return applyAssistantOverlaySettings(base, settings)
    }

    /** 锁屏问答只读取已有选择，指定模型失效时不得把问题转发给其他模型。 */
    suspend fun lockedWakeQuestionRuntimeConfig(): AgentModelClient.ModelConfig? {
        val overlay = SettingsDataStore.assistantOverlaySettings()
        val global = if (overlay.modelId.isNullOrBlank()) SettingsDataStore.settings() else null
        val base = resolveLockedWakeModel(
            ProviderRepository.allProviders(), overlay.modelId, global?.selectedProviderId, global?.selectedModelId,
        ) ?: return null
        return applyAssistantOverlaySettings(base, overlay)
    }

    internal fun resolveLockedWakeModel(
        providers: List<ProviderSetting>,
        overlayModelId: String?,
        selectedProviderId: String?,
        selectedModelId: String?,
    ): AgentModelClient.ModelConfig? {
        val target = if (!overlayModelId.isNullOrBlank()) {
            providers.enabledModel(overlayModelId)
        } else {
            if (selectedProviderId.isNullOrBlank() || selectedModelId.isNullOrBlank()) return null
            providers.filter { it.id == selectedProviderId }.enabledModel(selectedModelId)
        } ?: return null
        return buildRuntimeConfig(target.provider, target.model)
    }

    internal fun applyAssistantOverlaySettings(
        base: AgentModelClient.ModelConfig,
        settings: AssistantOverlaySettings,
        defaultThinkingEnabled: Boolean = Prefs.isEnabled(Prefs.Keys.AGENT_THINKING_ENABLED),
    ): AgentModelClient.ModelConfig {
        val explicitEffort = settings.resolvedReasoningEffort
        val capabilities = base.reasoningCapabilities
        val effort = when {
            explicitEffort != null -> when {
                capabilities != null -> capabilities.normalize(explicitEffort)
                explicitEffort == ReasoningEffort.OFF -> ReasoningEffort.OFF
                else -> base.effectiveReasoningEffort
            }
            !defaultThinkingEnabled -> capabilities?.normalize(ReasoningEffort.OFF) ?: ReasoningEffort.OFF
            else -> base.effectiveReasoningEffort
        }
        return base.copy(
            thinkingEnabled = effort.enablesReasoning,
            reasoningEffort = effort,
        )
    }

    /**
     * 解析对话标题生成所用的模型与思考配置。
     *
     * 关闭自动标题时返回 `null`；若指定了独立标题模型且仍启用则优先使用，否则平滑回退到
     * 会话当前模型（或全局默认模型）。思考等级未显式指定时默认取最低可用档位以节省 Token。
     */
    suspend fun titleGeneratorConfig(
        conversationModelId: String? = null,
    ): AgentModelClient.ModelConfig? {
        val settings = SettingsDataStore.conversationTitleSettings()
        if (!settings.enabled) return null
        val customModelId = settings.modelId?.takeIf { it.isNotBlank() }
        val base = if (customModelId != null) {
            ProviderRepository.ensureBuiltInsMerged()
            ProviderRepository.allProviders().enabledModel(customModelId)?.let { (provider, model) ->
                buildRuntimeConfig(provider, model)
            }
        } else {
            null
        } ?: runtimeConfigFor(conversationModelId) ?: return null
        return applyTitleGenerationSettings(base, settings)
    }

    internal fun applyTitleGenerationSettings(
        base: AgentModelClient.ModelConfig,
        settings: ConversationTitleSettings,
    ): AgentModelClient.ModelConfig {
        val explicitEffort = settings.resolvedReasoningEffort
        val capabilities = base.reasoningCapabilities
        val effort = when {
            explicitEffort != null -> when {
                capabilities != null -> capabilities.normalize(explicitEffort)
                explicitEffort == ReasoningEffort.OFF -> ReasoningEffort.OFF
                else -> base.effectiveReasoningEffort
            }
            capabilities != null -> {
                val selectable = capabilities.selectableEfforts
                if (ReasoningEffort.OFF in selectable) {
                    ReasoningEffort.OFF
                } else {
                    selectable.filter { it != ReasoningEffort.DEFAULT }
                        .minByOrNull(ReasoningEffort::rank)
                        ?: ReasoningEffort.DEFAULT
                }
            }
            else -> base.effectiveReasoningEffort
        }
        return base.copy(
            terminalTools = false,
            browserTools = false,
            deviceDirectTools = false,
            deviceSensitiveReadTools = false,
            deviceSensitiveActionTools = false,
            subagentTools = false,
            hostedWebSearchEnabled = false,
            autoCompactionEnabled = false,
            thinkingEnabled = effort.enablesReasoning,
            reasoningEffort = effort,
        )
    }

    private suspend fun subagentIndex(modelId: String?): SubagentModelIndex {
        if (modelId.isNullOrBlank()) return SubagentModelIndex(emptyList())
        ProviderRepository.ensureBuiltInsMerged()
        return SubagentModelIndex(ProviderRepository.allProviders())
    }

    suspend fun commanderConfig(
        primary: AgentModelClient.ModelConfig,
        choice: SubagentProfileDefault,
    ): AgentModelClient.ModelConfig = resolveCommanderConfig(primary, choice, subagentIndex(choice.modelId))

    /** Preserve the parent permission ceiling when switching providers. */
    internal fun resolveCommanderConfig(
        primary: AgentModelClient.ModelConfig,
        choice: SubagentProfileDefault,
        index: SubagentModelIndex,
    ): AgentModelClient.ModelConfig {
        val base = if (choice.modelId.isBlank()) primary else {
            resolveSubagentConfig(primary, SubagentSettings(), index, overrideModelId = choice.modelId)
        }
        val effort = commanderEffort(base.reasoningCapabilities, base.effectiveReasoningEffort, choice.effort)
        return base.copy(
            subagentTools = primary.subagentTools,
            hostedWebSearchEnabled = false,
            thinkingEnabled = effort.enablesReasoning,
            reasoningEffort = effort,
        )
    }

    internal fun commanderEffort(
        capabilities: ModelReasoningCapabilities?,
        inherited: ReasoningEffort,
        wire: String,
    ): ReasoningEffort {
        if (wire.isBlank()) return inherited
        val requested = requireNotNull(ReasoningEffort.fromWireValue(wire))
        require(requested in capabilities?.selectableEfforts.orEmpty()) { "指挥官模型不支持此推理等级" }
        return requested
    }

    suspend fun subagentRuntimeConfig(
        primaryConfig: AgentModelClient.ModelConfig,
        overrideModelId: String? = null,
        overrideEffortWire: String? = null,
    ): AgentModelClient.ModelConfig {
        val settings = if (overrideModelId == null) SettingsDataStore.subagentSettings() else SubagentSettings()
        val index = subagentIndex(overrideModelId ?: settings.modelId)
        return resolveSubagentConfig(primaryConfig, settings, index, overrideModelId, overrideEffortWire)
    }

    internal fun resolveSubagentConfig(
        primaryConfig: AgentModelClient.ModelConfig,
        settings: SubagentSettings,
        index: SubagentModelIndex,
        overrideModelId: String? = null,
        overrideEffortWire: String? = null,
    ): AgentModelClient.ModelConfig {
        // Only the ordinary saved preference is best-effort. An authorized override or a
        // pinned commander must never silently run on another provider (including primary).
        val resolvedSecondary = if (overrideModelId == null) index.resolve(settings.modelId) else {
            requireNotNull(index.resolve(overrideModelId)) { "指定的模型不可用或不唯一，请重新选择" }
        }
        val base = resolvedSecondary?.let { (provider, model) ->
            buildRuntimeConfig(provider, model)
        } ?: primaryConfig
        val explicitEffort = if (overrideModelId != null || overrideEffortWire != null) {
            overrideEffortWire?.let { ReasoningEffort.fromWireValue(it) }
        } else settings.resolvedReasoningEffort
        val effort = when {
            explicitEffort != null -> {
                val capabilities = base.reasoningCapabilities
                when {
                    capabilities != null -> capabilities.normalize(explicitEffort)
                    explicitEffort == ReasoningEffort.OFF -> ReasoningEffort.OFF
                    else -> base.effectiveReasoningEffort
                }
            }
            resolvedSecondary != null -> base.effectiveReasoningEffort
            else -> primaryConfig.effectiveReasoningEffort
        }
        return base.copy(
            terminalTools = primaryConfig.terminalTools,
            browserTools = primaryConfig.browserTools,
            deviceDirectTools = primaryConfig.deviceDirectTools,
            deviceSensitiveReadTools = primaryConfig.deviceSensitiveReadTools,
            deviceSensitiveActionTools = primaryConfig.deviceSensitiveActionTools,
            subagentTools = false,
            thinkingEnabled = effort.enablesReasoning,
            reasoningEffort = effort,
            autoCompactionEnabled = primaryConfig.autoCompactionEnabled,
        )
    }

    suspend fun selectedProvider(): ProviderSetting? {
        val settings = ProviderRepository.repairSelection()
        return settings.selectedProviderId?.let { ProviderRepository.providerById(it) }
    }

    suspend fun setSelectedProviderId(id: String?) {
        val settings = SettingsDataStore.settings()
        val provider = id?.let { ProviderRepository.providerById(it) }
            ?.takeIf { it.isEnabled }
        val activeModel = provider
            ?.takeIf { it.id == settings.selectedProviderId }
            ?.models
            ?.firstOrNull { it.id == settings.selectedModelId && it.isEnabled }
        val rememberedModelId = provider?.let {
            SettingsDataStore.selectedModelIdForProvider(it.id)
        }
        val model = activeModel ?: provider?.selectedOrFirstModel(rememberedModelId)
        SettingsDataStore.setSelection(
            providerId = provider?.id,
            modelId = model?.id,
        )
        ProviderRepository.repairSelection()
    }

    suspend fun setSelectedModelId(id: String?) {
        val provider = id?.let { ProviderRepository.providerByModelId(it) }
            ?.takeIf { it.isEnabled }
        val model = provider?.models?.firstOrNull { it.id == id && it.isEnabled }
        SettingsDataStore.setSelection(
            providerId = provider?.id,
            modelId = model?.id,
        )
        ProviderRepository.repairSelection()
    }

    suspend fun currentRuntimeConfig(): AgentModelClient.ModelConfig? {
        ProviderRepository.ensureBuiltInsMerged()
        val settings = ProviderRepository.repairSelection()
        val provider = settings.selectedProviderId?.let { ProviderRepository.providerById(it) } ?: return null
        val model = provider.selectedOrFirstModel(settings.selectedModelId) ?: return null
        return buildRuntimeConfig(provider, model)
    }

    /**
     * 入口侧把用户开关并到运行配置上，供自动任务、语音等非界面入口使用。
     *
     * [buildRuntimeConfig] 只描述模型与凭据，工具开关取的是 [AgentModelClient.ModelConfig]
     * 的默认值（终端与敏感读取默认关闭）。Runtime 侧的 AgentRuntimePolicy 只做「与本机
     * 权限取交集」，无法把默认关闭的开关放大回来，所以入口必须自己带上用户开关。
     */
    fun withEntryToolPermissions(
        config: AgentModelClient.ModelConfig,
    ): AgentModelClient.ModelConfig = config.copy(
        terminalTools = Prefs.isEnabled(Prefs.Keys.AGENT_TERMINAL_TOOLS),
        browserTools = Prefs.isEnabled(Prefs.Keys.AGENT_BROWSER_TOOLS),
        deviceDirectTools = Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_DIRECT_TOOLS),
        deviceSensitiveReadTools = Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_SENSITIVE_READ_TOOLS),
        deviceSensitiveActionTools = Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_SENSITIVE_ACTION_TOOLS),
        subagentTools = Prefs.isEnabled(Prefs.Keys.AGENT_SUBAGENT_ENABLED),
    )

    /** 会话绑定的模型仍可用时使用它，否则回落到默认模型。 */
    suspend fun runtimeConfigFor(modelId: String?): AgentModelClient.ModelConfig? {
        ProviderRepository.ensureBuiltInsMerged()
        ProviderRepository.allProviders().enabledModel(modelId)?.let { (provider, model) ->
            return buildRuntimeConfig(provider, model)
        }
        return currentRuntimeConfig()
    }

    suspend fun oauthRuntimeConfigFor(
        providerId: String,
        authMode: String,
        modelName: String,
    ): AgentModelClient.ModelConfig? {
        if (!ProviderAuthModes.isOAuth(authMode)) return null
        val provider = ProviderRepository.providerById(providerId)
            ?.takeIf { it.isEnabled && it.authMode == authMode } ?: return null
        val model = provider.models.firstOrNull { it.isEnabled && it.modelId == modelName } ?: return null
        return buildRuntimeConfig(provider, model)
    }

    suspend fun syncToRemotePreferences(service: XposedService?): Boolean {
        val prefs = Prefs.remotePreferencesForUi(service) ?: return false
        val config = currentRuntimeConfig() ?: return clearRuntimeConfig(prefs)
        return writeRuntimeConfig(prefs, config)
    }

    suspend fun ensureDefaults(service: XposedService?) {
        ProviderRepository.ensureBuiltInsMerged()
        ProviderRepository.repairSelection()
        syncToRemotePreferences(service)
    }

    fun runtimeConfigJson(config: AgentModelClient.ModelConfig): String =
        json.encodeToString(if (config.authMode == ProviderAuthModes.API_KEY) config else config.copy(apiKey = ""))

    fun buildRuntimeConfig(provider: ProviderSetting, model: Model): AgentModelClient.ModelConfig {
        // 尊重用户清空提示词的选择：留空就是留空，不再回填默认提示词。
        // 角色卡会话由角色卡提示词接管；运行规则与工具边界在 AgentPromptBuilder 里另行拼接。
        val systemPrompt = provider.systemPrompt.orEmpty().trim()
        val sourceType = ProviderSourceRegistry.resolve(provider)
        val profile = ProviderConnectionProfile.forAuthMode(provider.authMode)
        val endpointMode = profile?.endpointMode ?: provider.endpointMode()
        val reasoningCapabilities = reasoningCapabilities(provider, model)
        return AgentModelClient.ModelConfig(
            providerId = provider.id,
            providerName = provider.name,
            providerType = profile?.providerType ?: provider.runtimeProviderType,
            providerSourceType = sourceType,
            baseUrl = profile?.baseUrl ?: provider.baseUrl.trim(),
            apiKey = provider.apiKey.trim().takeIf { provider.authMode == ProviderAuthModes.API_KEY }.orEmpty(),
            authMode = provider.authMode,
            model = model.modelId.trim(),
            configuredModelId = model.id,
            modelDisplayName = model.displayName.trim(),
            contextWindow = model.effectiveContextWindow,
            autoCompactionEnabled = Prefs.isEnabled(Prefs.Keys.AGENT_AUTO_COMPACTION_ENABLED),
            subagentTools = Prefs.isEnabled(Prefs.Keys.AGENT_SUBAGENT_ENABLED),
            systemPrompt = systemPrompt,
            anthropicVersion = (provider as? AnthropicProviderSetting)?.anthropicVersion
                ?: AnthropicProviderSetting.DEFAULT_ANTHROPIC_VERSION,
            openAiEndpointMode = endpointMode,
            geminiEndpointMode = (provider as? GeminiProviderSetting)?.endpointMode
                ?.let(GeminiEndpointMode::normalize)
                ?: GeminiEndpointMode.AI_STUDIO,
            vertexProject = (provider as? GeminiProviderSetting)?.vertexProject?.trim().orEmpty(),
            vertexLocation = (provider as? GeminiProviderSetting)?.vertexLocation?.trim()
                ?.ifBlank { GeminiProviderSetting.DEFAULT_VERTEX_LOCATION }
                ?: GeminiProviderSetting.DEFAULT_VERTEX_LOCATION,
            hostedWebSearchEnabled = provider.hostedWebSearchEnabled,
            thinkingEnabled = reasoningCapabilities != null,
            reasoningEffort = reasoningCapabilities?.let { ReasoningEffort.DEFAULT }
                ?: ReasoningEffort.OFF,
            reasoningCapabilities = reasoningCapabilities,
            customHeaders = provider.customHeaders + model.customHeaders,
            customBody = provider.customBody + model.customBody,
        )
    }

    fun reasoningCapabilities(provider: ProviderSetting, model: Model): ModelReasoningCapabilities? {
        if (provider is GeminiProviderSetting) {
            if (provider.isVertexAi) return GeminiModelCapabilities.resolveVertexReasoning(model)
            return GeminiModelCapabilities.resolveReasoning(model)
        }
        val sourceType = ProviderSourceRegistry.resolve(provider)
        val inferOpenAiCatalog = sourceType == io.github.mangi.eta.data.model.ProviderSourceTypes.CUSTOM &&
            provider.endpointMode() == OpenAiEndpointMode.RESPONSES
        return ReasoningCapabilityResolver.resolve(
            sourceType = if (inferOpenAiCatalog) {
                io.github.mangi.eta.data.model.ProviderSourceTypes.OPENAI
            } else {
                sourceType
            },
            model = model,
            inferExactCatalogModel = inferOpenAiCatalog,
        )
    }

    private fun ProviderSetting.endpointMode(): String = when (this) {
        is OpenAiCompatibleProviderSetting -> endpointMode
        is CustomProviderSetting -> endpointMode
        is AnthropicProviderSetting, is GeminiProviderSetting -> ""
    }

    private fun writeRuntimeConfig(
        prefs: SharedPreferences,
        config: AgentModelClient.ModelConfig,
    ): Boolean =
        runCatching {
            prefs.edit()
                .putString(Prefs.Keys.AGENT_RUNTIME_CONFIG_JSON, runtimeConfigJson(config))
                .commit()
        }.getOrDefault(false)

    private fun clearRuntimeConfig(prefs: SharedPreferences): Boolean =
        runCatching {
            prefs.edit()
                .remove(Prefs.Keys.AGENT_RUNTIME_CONFIG_JSON)
                .commit()
        }.getOrDefault(false)
}
