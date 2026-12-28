package io.github.mangi.eta.agent.model

import io.github.mangi.eta.agent.model.catalog.AgentConversationToolCatalog
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.ProviderClientFactory
import io.github.mangi.eta.agent.model.provider.openai.OpenAiResponsesProvider
import org.json.JSONArray
import org.json.JSONObject

/** Request-only guidance: never write tool availability into durable summaries. */
internal object AgentHistoryGuidance {
    const val toolName = AgentConversationToolCatalog.READ_HISTORY
    private const val NOTICE = "部分较早历史未直接带入本次请求。确需核对时，用 conversation_history 的 query 按关键词检索，" +
        "或按 message_index 和 offset 分页展开当前会话已保存的脱敏记录；不要自动扫读全部历史。"
    private const val OLD_NOTICE = "如需核对原文细节、完整命令输出、路径、标识或数值，可调用 " +
        "conversation_history 按 query 检索或按 message_index 分页展开。"
    private val responsesManagedKeys = setOf("tools", "tool_choice")
    private val overrideKeys = responsesManagedKeys + setOf("toolConfig", "tool_config", "toolChoice", "functions", "function_call")
    val reserveTokens = AgentHistoryTrimmer.estimateTokens(notice().toString())

    private fun notice() = JSONObject().put("role", "system").put("content", NOTICE)

    fun hasSchema(tools: JSONArray): Boolean = (0 until tools.length()).any { index ->
        val function = tools.optJSONObject(index)?.optJSONObject("function") ?: return@any false
        function.optString("name") == toolName &&
            function.optJSONObject("parameters")?.optJSONObject("properties")?.has("query") == true
    }

    private fun hasToolOverrides(config: AgentModelClient.ModelConfig): Boolean {
        val extra = config.extraBodyJson.takeIf(String::isNotBlank)?.let { JSONObject(it) }
        val configuredKeys = overrideKeys.filter { key -> extra?.has(key) == true || config.customBody.any { it.key == key } }
        if (configuredKeys.isEmpty()) return false
        // Responses rewrites these fields after both merges; Chat Completions may honor them.
        return configuredKeys.any { it !in responsesManagedKeys } ||
            ProviderClientFactory.getClient(config) !== OpenAiResponsesProvider
    }

    fun project(messages: JSONArray, tools: JSONArray, config: AgentModelClient.ModelConfig, omitted: Boolean): JSONArray {
        val summaries = (0 until messages.length()).filter { messages.optJSONObject(it)?.optBoolean("_eta_context_summary") == true }
        val advertise = (omitted || summaries.isNotEmpty()) && hasSchema(tools) && !hasToolOverrides(config)
        if (!advertise && summaries.isEmpty()) return messages
        val result = JSONArray()
        var inserted = false
        for (index in 0 until messages.length()) {
            val message = messages.getJSONObject(index)
            if (advertise && !inserted && message.optString("role") != "system") {
                result.put(notice())
                inserted = true
            }
            val content = message.optString("content")
            if (index in summaries && content.startsWith("[Eta 上下文摘要 · 归档 ") && OLD_NOTICE in content.substringBefore("]\n")) {
                result.put(JSONObject(message.toString()).put("content", content.replaceFirst(OLD_NOTICE, "")))
            } else result.put(message)
        }
        return result
    }
}
