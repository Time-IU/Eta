package io.github.mangi.eta.agent.voice

import io.github.mangi.eta.agent.model.LocalToolProfile
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentProviderClient
import io.github.mangi.eta.agent.model.provider.AssistantBlockKind
import io.github.mangi.eta.agent.model.provider.AssistantStopReason
import io.github.mangi.eta.agent.model.provider.ProviderClientFactory
import io.github.mangi.eta.agent.model.provider.ProviderEvent
import io.github.mangi.eta.agent.model.provider.ProviderRequest
import io.github.mangi.eta.agent.model.provider.ProviderRequestPurpose
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.data.model.ProviderAuthModes
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/** 不进入 Agent 会话、消息存储或工具调度；每次提问独立创建请求和取消控制器。 */
internal object LockedWakeQuestion {
    private const val NEED_TOOL = "[NEED_TOOL]"
    private const val INSTRUCTION = "仅凭通用知识，用提问语言简短回答，只输出适合朗读的纯文本。" +
        "若需要工具、联网、实时信息、个人数据或执行操作，只输出 $NEED_TOOL。"

    suspend fun ask(text: String, allowed: () -> Boolean): String? =
        request(text, allowed, RuntimeConfigRepository::lockedWakeQuestionRuntimeConfig, ProviderClientFactory::getClient)

    internal suspend fun request(
        text: String,
        allowed: () -> Boolean,
        loadConfig: suspend () -> AgentModelClient.ModelConfig?,
        providerFor: (AgentModelClient.ModelConfig) -> AgentProviderClient,
        timeoutMs: Long = 15_000L,
    ): String? = try {
        withTimeoutOrNull(timeoutMs) {
            if (!isLockedWakeGeneralQuestion(text) || !allowed()) return@withTimeoutOrNull null
            val base = loadConfig() ?: return@withTimeoutOrNull null
            // 借用厂商助手无法控制历史、工具或消息留存；未知鉴权通道也不回退。
            if (base.authMode != ProviderAuthModes.API_KEY && !ProviderAuthModes.isOAuth(base.authMode)) {
                return@withTimeoutOrNull null
            }
            val config = base.copy(
                systemPrompt = "", customHeaders = emptyList(), customBody = emptyList(), extraBodyJson = "",
                hostedWebSearchEnabled = false, supportsSearchSuggestions = false,
                terminalTools = false, browserTools = false, deviceDirectTools = false,
                deviceSensitiveReadTools = false, deviceSensitiveActionTools = false,
                subagentTools = false, autoCompactionEnabled = false,
            )
            val controller = AgentRunController()
            val work = async(Dispatchers.IO) {
                val provider = providerFor(config)
                val request = ProviderRequest(
                    config = config,
                    messages = JSONArray()
                        .put(JSONObject().put("role", "system").put("content", INSTRUCTION))
                        .put(JSONObject().put("role", "user").put("content", text.trim())),
                    tools = JSONArray(),
                    purpose = ProviderRequestPurpose.LOCKED_WAKE_QUESTION,
                    localToolProfile = LocalToolProfile.CHAT,
                    sendAllowed = { isActive && allowed() },
                )
                if (!allowed()) return@async null
                val response = provider.complete(request, controller) { event ->
                    check(when (event) {
                        is ProviderEvent.BlockStart -> event.kind != AssistantBlockKind.TOOL_CALL
                        is ProviderEvent.BlockDelta -> event.kind != AssistantBlockKind.TOOL_CALL
                        is ProviderEvent.BlockEnd -> event.kind != AssistantBlockKind.TOOL_CALL && event.sources.isEmpty()
                        is ProviderEvent.HostedToolStarted, is ProviderEvent.HostedToolFinished,
                        is ProviderEvent.SearchSuggestions -> false
                        is ProviderEvent.Completed -> AssistantStopReason.fromWireValue(event.reason) == AssistantStopReason.END_TURN
                        else -> true
                    })
                }
                val message = response.assistantMessage
                if (response.stopReason != AssistantStopReason.END_TURN || !message.isNull("function_call") ||
                    (!message.isNull("tool_calls") && message.optJSONArray("tool_calls")?.length() != 0)
                ) return@async null
                (message.opt("content") as? String)?.trim()?.takeIf {
                    it.isNotEmpty() && !it.contains(NEED_TOOL, ignoreCase = true) && allowed()
                }
            }
            try {
                work.await()
            } catch (cancelled: CancellationException) {
                controller.cancel()
                throw cancelled
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // HTTP 异常可能携带服务商回显的正文。
        null
    }
}
