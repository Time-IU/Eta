package io.github.mangi.eta.data.repository

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.data.model.AssistantOverlaySettings
import io.github.mangi.eta.data.model.ConversationTitleSettings
import io.github.mangi.eta.data.model.CustomHeader
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ModelReasoningCapabilities
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import io.github.mangi.eta.data.model.ProviderTypes
import io.github.mangi.eta.data.model.ProviderSourceTypes
import io.github.mangi.eta.data.model.ProviderAuthModes
import io.github.mangi.eta.data.model.OpenAiEndpointMode
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.data.model.SubagentModelIndex
import io.github.mangi.eta.data.model.SubagentProfileDefault
import io.github.mangi.eta.data.model.SubagentSettings
import io.github.mangi.eta.data.model.subagentModelKey
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class RuntimeConfigRepositoryTest {
    @Test
    fun lockedWakeNeverFallsBackFromExplicitOverlayModel() {
        val global = OpenAiCompatibleProviderSetting(
            id = "p", name = "Global", baseUrl = "https://example.invalid/v1",
            models = listOf(Model("g", "global", "Global")),
        )
        val overlay = global.copy(id = "q", models = listOf(Model("o", "overlay", "Overlay")))
        fun resolve(provider: OpenAiCompatibleProviderSetting) = RuntimeConfigRepository.resolveLockedWakeModel(
            listOf(global, provider), "o", "p", "g",
        )
        assertEquals("overlay", resolve(overlay)?.model)
        assertNull(resolve(overlay.copy(models = emptyList())))
        assertNull(resolve(overlay.copy(isEnabled = false)))
        assertNull(resolve(overlay.copy(models = listOf(overlay.models.single().copy(isEnabled = false)))))
    }

    @Test
    fun lockedWakeWithoutOverrideRequiresExactGlobalSelection() {
        val provider = OpenAiCompatibleProviderSetting(
            id = "p", name = "Global", baseUrl = "https://example.invalid/v1",
            models = listOf(Model("first", "first", "First"), Model("g", "global", "Global")),
        )
        fun resolve(providerId: String?, modelId: String?, overlay: String? = null) =
            RuntimeConfigRepository.resolveLockedWakeModel(listOf(provider), overlay, providerId, modelId)
        assertEquals("global", resolve("p", "g")?.model)
        assertEquals("global", resolve("p", "g", " ")?.model)
        assertNull(resolve("p", null))
        assertNull(resolve("p", "missing"))
        assertNull(resolve("other", "g"))
        assertNull(resolve(null, "g"))
    }

    @Test
    fun emptyProviderPromptStaysEmptyAcrossRuntimeSerialization() {
        val provider = OpenAiCompatibleProviderSetting(
            id = "prompt-provider", name = "测试", baseUrl = "https://example.invalid/v1",
        )
        val model = Model(id = "model", modelId = "fixture", displayName = "测试")
        for (prompt in listOf(null, "", "  ", "你是小满")) {
            val config = RuntimeConfigRepository.buildRuntimeConfig(provider.copy(systemPrompt = prompt), model)
            val restored = Json.decodeFromString<AgentModelClient.ModelConfig>(
                RuntimeConfigRepository.runtimeConfigJson(config),
            )
            assertEquals(prompt.orEmpty().trim(), restored.systemPrompt)
        }
    }

    @Test
    fun oauthConfigUsesBoundEndpointAndNeverSerializesApiKey() {
        val provider = OpenAiCompatibleProviderSetting(
            id = "oauth-provider",
            name = "订阅",
            baseUrl = "https://untrusted.invalid/v1",
            apiKey = "fixture-must-not-be-projected",
            authMode = ProviderAuthModes.XAI_GROK,
            endpointMode = OpenAiEndpointMode.CHAT_COMPLETIONS,
        )
        val config = RuntimeConfigRepository.buildRuntimeConfig(
            provider,
            Model(id = "local-model", modelId = "fixture-model", displayName = "测试"),
        )

        assertEquals("https://cli-chat-proxy.grok.com/v1", config.baseUrl)
        assertEquals(OpenAiEndpointMode.RESPONSES, config.openAiEndpointMode)
        assertEquals(ProviderSourceTypes.XAI, config.providerSourceType)
        assertEquals(ProviderAuthModes.XAI_GROK, config.authMode)
        assertEquals("", config.apiKey)
        val exported = RuntimeConfigRepository.runtimeConfigJson(config.copy(apiKey = "fixture-must-not-be-projected"))
        assertFalse(exported.contains("fixture-must-not-be-projected"))
        assertEquals("", Json.decodeFromString<AgentModelClient.ModelConfig>(exported).apiKey)
    }

    @Test
    fun previousRuntimeJsonDefaultsToApiKeyAuthentication() {
        val restored = Json.decodeFromString<AgentModelClient.ModelConfig>(
            """{"baseUrl":"https://example.invalid/v1","apiKey":"fixture-key","model":"fixture","systemPrompt":""}""",
        )
        assertEquals(ProviderAuthModes.API_KEY, restored.authMode)
        assertEquals("fixture-key", restored.apiKey)
    }

    @Test
    fun buildsStructuredRuntimeConfigFromProviderAndModel() {
        val provider = OpenAiCompatibleProviderSetting(
            id = "p1",
            name = "Provider",
            baseUrl = "https://api.example.com/v1",
            apiKey = "key",
            sourceType = ProviderSourceTypes.OPENAI,
            customHeaders = listOf(CustomHeader("x-provider", "1"))
        )
        val model = Model(
            id = "m1",
            modelId = "gpt-5.5",
            displayName = "GPT-5.5",
            contextWindow = 1_000_000,
            contextWindowOverride = 256_000,
            reasoning = true,
            reasoningOverride = true,
            reasoningCapabilitiesOverride = ModelReasoningCapabilities(
                supportedEfforts = listOf(ReasoningEffort.MINIMAL),
                canDisable = true,
            ),
            customHeaders = listOf(CustomHeader("x-model", "2"))
        )

        val config = RuntimeConfigRepository.buildRuntimeConfig(provider, model)
        val raw = RuntimeConfigRepository.runtimeConfigJson(config.copy(autoCompactionEnabled = false))
        val root = Json.parseToJsonElement(raw).jsonObject

        assertEquals(ProviderTypes.OPENAI_COMPATIBLE, root.getValue("providerType").jsonPrimitive.content)
        assertEquals("gpt-5.5", root.getValue("model").jsonPrimitive.content)
        assertEquals(256_000, config.contextWindow)
        assertEquals(listOf("x-provider", "x-model"), config.customHeaders.map { it.name })
        assertEquals(ReasoningEffort.DEFAULT, config.reasoningEffort)
        assertEquals(true, config.thinkingEnabled)
        assertEquals(
            listOf(
                ReasoningEffort.OFF,
                ReasoningEffort.DEFAULT,
                ReasoningEffort.MINIMAL,
            ),
            config.reasoningCapabilities?.selectableEfforts,
        )
        assertEquals("false", root.getValue("autoCompactionEnabled").jsonPrimitive.content)
        assertEquals(config.copy(autoCompactionEnabled = false), Json.decodeFromString<AgentModelClient.ModelConfig>(raw))
        assertEquals(config.autoCompactionEnabled,
            Json.decodeFromString<AgentModelClient.ModelConfig>(RuntimeConfigRepository.runtimeConfigJson(config)).autoCompactionEnabled)
    }

    @Test
    fun titleGenerationSettingsMinimizeOrApplyConfiguredReasoningEffort() {
        val disableableConfig = AgentModelClient.ModelConfig(
            baseUrl = "https://api.example.com/v1",
            apiKey = "key",
            model = "small-thinking",
            systemPrompt = "",
            thinkingEnabled = true,
            reasoningEffort = ReasoningEffort.HIGH,
            hostedWebSearchEnabled = true,
            autoCompactionEnabled = true,
            reasoningCapabilities = ModelReasoningCapabilities(
                supportedEfforts = listOf(ReasoningEffort.LOW, ReasoningEffort.MEDIUM, ReasoningEffort.HIGH),
                canDisable = true,
            ),
        )
        val autoDisabled = RuntimeConfigRepository.applyTitleGenerationSettings(
            disableableConfig,
            ConversationTitleSettings(enabled = true, reasoningEffort = null),
        )
        assertEquals(ReasoningEffort.OFF, autoDisabled.reasoningEffort)
        assertFalse(autoDisabled.thinkingEnabled)
        assertFalse(autoDisabled.hostedWebSearchEnabled)
        assertFalse(autoDisabled.autoCompactionEnabled)

        val explicitMedium = RuntimeConfigRepository.applyTitleGenerationSettings(
            disableableConfig,
            ConversationTitleSettings(enabled = true, reasoningEffort = ReasoningEffort.MEDIUM.wireValue),
        )
        assertEquals(ReasoningEffort.MEDIUM, explicitMedium.reasoningEffort)
        assertEquals(true, explicitMedium.thinkingEnabled)

        val mandatoryConfig = disableableConfig.copy(
            reasoningCapabilities = ModelReasoningCapabilities(
                supportedEfforts = listOf(ReasoningEffort.LOW, ReasoningEffort.HIGH),
                mandatory = true,
            ),
        )
        val autoLowest = RuntimeConfigRepository.applyTitleGenerationSettings(
            mandatoryConfig,
            ConversationTitleSettings(enabled = true, reasoningEffort = null),
        )
        assertEquals(ReasoningEffort.LOW, autoLowest.reasoningEffort)
        assertEquals(true, autoLowest.thinkingEnabled)

        val nonReasoningConfig = disableableConfig.copy(
            thinkingEnabled = false,
            reasoningEffort = ReasoningEffort.OFF,
            reasoningCapabilities = null,
        )
        val plainAuto = RuntimeConfigRepository.applyTitleGenerationSettings(
            nonReasoningConfig,
            ConversationTitleSettings(enabled = true, reasoningEffort = null),
        )
        assertEquals(ReasoningEffort.OFF, plainAuto.reasoningEffort)
        assertFalse(plainAuto.thinkingEnabled)
    }

    @Test
    fun assistantOverlaySettingsFollowDefaultOrApplyExplicitReasoningEffort() {
        val base = AgentModelClient.ModelConfig(
            baseUrl = "https://api.example.com/v1",
            apiKey = "key",
            model = "fast-overlay-model",
            systemPrompt = "",
            thinkingEnabled = true,
            reasoningEffort = ReasoningEffort.DEFAULT,
            reasoningCapabilities = ModelReasoningCapabilities(
                supportedEfforts = listOf(ReasoningEffort.LOW, ReasoningEffort.MEDIUM, ReasoningEffort.HIGH),
                canDisable = true,
            ),
        )

        val followDefaultThinkingOn = RuntimeConfigRepository.applyAssistantOverlaySettings(
            base = base,
            settings = AssistantOverlaySettings(modelId = null, reasoningEffort = null),
            defaultThinkingEnabled = true,
        )
        assertEquals(ReasoningEffort.DEFAULT, followDefaultThinkingOn.reasoningEffort)
        assertEquals(true, followDefaultThinkingOn.thinkingEnabled)

        val followDefaultThinkingOff = RuntimeConfigRepository.applyAssistantOverlaySettings(
            base = base,
            settings = AssistantOverlaySettings(modelId = null, reasoningEffort = null),
            defaultThinkingEnabled = false,
        )
        assertEquals(ReasoningEffort.OFF, followDefaultThinkingOff.reasoningEffort)
        assertFalse(followDefaultThinkingOff.thinkingEnabled)

        val explicitOff = RuntimeConfigRepository.applyAssistantOverlaySettings(
            base = base,
            settings = AssistantOverlaySettings(modelId = "m1", reasoningEffort = ReasoningEffort.OFF.wireValue),
            defaultThinkingEnabled = true,
        )
        assertEquals(ReasoningEffort.OFF, explicitOff.reasoningEffort)
        assertFalse(explicitOff.thinkingEnabled)

        val explicitLow = RuntimeConfigRepository.applyAssistantOverlaySettings(
            base = base,
            settings = AssistantOverlaySettings(modelId = "m1", reasoningEffort = ReasoningEffort.LOW.wireValue),
            defaultThinkingEnabled = false,
        )
        assertEquals(ReasoningEffort.LOW, explicitLow.reasoningEffort)
        assertEquals(true, explicitLow.thinkingEnabled)
    }

    @Test
    fun staleOrdinaryPreferenceFallsBackButExplicitOverridesNeverDo() {
        val primary = AgentModelClient.ModelConfig(
            providerId = "main", configuredModelId = "primary", baseUrl = "", apiKey = "", model = "main-api",
            systemPrompt = "", subagentTools = true, terminalTools = false, reasoningEffort = ReasoningEffort.LOW,
            reasoningCapabilities = ModelReasoningCapabilities(listOf(ReasoningEffort.LOW, ReasoningEffort.HIGH)),
        )
        val record = Model("record", "shared", "Secondary")
        val a = OpenAiCompatibleProviderSetting("a", "A", "", models = listOf(record))
        val b = a.copy(id = "b", isEnabled = false)
        val index = SubagentModelIndex(listOf(a, b))
        for (id in listOf("deleted", "shared", "record", subagentModelKey("b", "record"))) {
            val settings = SubagentSettings(modelId = id)
            val child = RuntimeConfigRepository.resolveSubagentConfig(primary, settings, index)
            assertEquals("main", child.providerId)
            assertEquals("primary", child.configuredModelId)
            assertEquals(ReasoningEffort.LOW, child.effectiveReasoningEffort)
            assertFalse(child.subagentTools)
            assertFalse(child.terminalTools)
            val failure = runCatching {
                RuntimeConfigRepository.resolveSubagentConfig(primary, settings, index, overrideModelId = id)
            }.exceptionOrNull()
            assertEquals(IllegalArgumentException::class.java, failure?.javaClass)
            val commanderFailure = runCatching {
                RuntimeConfigRepository.resolveCommanderConfig(primary, SubagentProfileDefault(id), index)
            }.exceptionOrNull()
            assertEquals(IllegalArgumentException::class.java, commanderFailure?.javaClass)
        }
        val followed = RuntimeConfigRepository.resolveCommanderConfig(primary, SubagentProfileDefault(), index)
        assertEquals("main", followed.providerId)
        assertEquals(ReasoningEffort.LOW, followed.effectiveReasoningEffort)
        val pinned = RuntimeConfigRepository.resolveCommanderConfig(
            primary, SubagentProfileDefault(subagentModelKey("a", "record")), index,
        )
        assertEquals("a", pinned.providerId)
        assertEquals(primary.subagentTools, pinned.subagentTools)
        assertFalse(pinned.terminalTools)
        val selected = RuntimeConfigRepository.resolveSubagentConfig(
            primary, SubagentSettings(modelId = "missing"), index, overrideModelId = subagentModelKey("a", "record"),
        )
        assertEquals("a", selected.providerId)
        assertFalse(selected.subagentTools)
        assertFalse(selected.terminalTools)
    }

    @Test
    fun legacyAndGranularSubagentSettingsRoundTripTogether() {
        val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
        val legacy = json.decodeFromString<io.github.mangi.eta.data.model.SubagentSettings>(
            """{"modelId":"saved-internal-model","reasoningEffort":"high","allowedModelIds":["api-model"]}""",
        )
        assertEquals("saved-internal-model", legacy.modelId)
        assertEquals(ReasoningEffort.HIGH, legacy.resolvedReasoningEffort)
        assertEquals(listOf("api-model"), legacy.effectiveGrants.map { it.modelId })
        assertEquals(8, legacy.maxParallel)
        val configured = legacy.copy(maxParallel = 3, maxRounds = 12, failureAbortThreshold = 2,
            allowModelSelection = true,
            allowedGrants = listOf(io.github.mangi.eta.data.model.SubagentModelGrant("chosen-api", listOf("low", "high"))),
            profileDefaults = mapOf("coder" to io.github.mangi.eta.data.model.SubagentProfileDefault("chosen-api", "low")))
        val restored = json.decodeFromString<io.github.mangi.eta.data.model.SubagentSettings>(
            json.encodeToString(io.github.mangi.eta.data.model.SubagentSettings.serializer(), configured))
        assertEquals(configured, restored)
        assertEquals("saved-internal-model", restored.modelId)
        assertEquals(listOf("chosen-api"), restored.effectiveGrants.map { it.modelId })
        assertEquals(listOf("low", "high"), restored.effectiveGrants.single().allowedEfforts)
        assertEquals("low", restored.profileDefaults.getValue("coder").effort)
    }

}
