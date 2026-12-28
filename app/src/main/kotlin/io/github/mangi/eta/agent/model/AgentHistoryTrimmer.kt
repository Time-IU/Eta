package io.github.mangi.eta.agent.model

import org.json.JSONArray
import org.json.JSONObject

/**
 * 请求侧的确定性裁剪：只在这份要发给模型的历史上丢掉最老的若干「轮次」。
 * - 不调模型、不落库、不改界面；数据库与界面里的消息一条都不会少。
 * - 只在知道模型上下文窗口时才裁，普通工具档不设最低轮次。
 * - 以「用户轮次」为边界整轮丢，避免把工具调用与结果拆散。
 */
internal object AgentHistoryTrimmer {
    /** 纯聊天沿用原有的最低轮次。 */
    const val MIN_KEEP_ROUNDS = 10

    // Leave room for generation, provider framing and estimation error.
    private const val INPUT_SHARE = 0.80

    /** 粗略 token 估算：CJK 按 1 字 1 token，其余字符按 4 字符 1 token。 */
    fun estimateTokens(text: String): Int {
        if (text.isEmpty()) return 0
        var cjk = 0
        var other = 0
        for (ch in text) {
            if (ch.code >= 0x2E80) cjk++ else other++
        }
        return cjk + (other + 3) / 4
    }

    /** 单条消息的估算：直接按它的 JSON 体积折算，含 content / tool_calls / 模型思考。 */
    private fun estimateMessageTokens(message: JSONObject?): Int =
        if (message == null) 0 else {
            val parts = message.optJSONArray("content")
            val imageIndexes = (0 until (parts?.length() ?: 0)).filter { index ->
                parts?.optJSONObject(index)?.optString("type") == "image_url"
            }.toSet()
            if (imageIndexes.isEmpty()) estimateTokens(message.toString()) else {
                // Base64 transport bytes aren't language tokens. The provider's vision
                // tokenizer is unknown, so reserve a coarse per-image allowance.
                val textParts = JSONArray()
                for (index in 0 until parts!!.length()) {
                    if (index !in imageIndexes) textParts.put(parts.opt(index))
                }
                val textMessage = JSONObject()
                message.keys().forEach { key ->
                    if (key != "content") textMessage.put(key, message.opt(key))
                }
                textMessage.put("content", textParts)
                estimateTokens(textMessage.toString()) + imageIndexes.size * 1024
            }
        }

    data class Outcome(
        val omittedMessages: Int = 0,
        val omittedUserRounds: Int = 0,
    )

    /**
     * 就地裁剪 [messages] 中 [systemCount, messages.length()-1) 之间的历史。
     * 最后一条是当前用户输入，永不裁；索引小于 [systemCount] 的系统消息永不裁。
     */
    fun trimInPlace(
        messages: JSONArray,
        systemCount: Int,
        contextWindow: Int?,
        reservedTokens: Int = 0,
        minKeepRounds: Int = 0,
        legacyBudget: Boolean = false,
        estimateReservedTokens: () -> Int = { reservedTokens },
    ): Outcome {
        val window = contextWindow?.takeIf { it > 0 } ?: return Outcome()
        val historyEnd = messages.length() - 1
        if (historyEnd <= systemCount) return Outcome()
        val roundStarts = (systemCount until historyEnd)
            .filter { isUserTurn(messages.optJSONObject(it)) }
        if (legacyBudget && roundStarts.size <= minKeepRounds) return Outcome()

        val reserved = estimateReservedTokens().toLong()
        val fixed = if (legacyBudget) 0L else
            (0 until systemCount).sumOf { estimateMessageTokens(messages.optJSONObject(it)).toLong() } +
                estimateMessageTokens(messages.optJSONObject(historyEnd))
        val budget = (window * (if (legacyBudget) 0.55 else INPUT_SHARE)).toLong() - reserved - fixed
        if (legacyBudget && budget <= 0) return Outcome()

        // Spend budget on the newest complete turns first; summaries are archival
        // context and may use only the remainder, never displace a recent turn.
        var used = 0L
        var keptStart = historyEnd
        var droppedRounds = roundStarts.size
        for (i in roundStarts.indices.reversed()) {
            val start = roundStarts[i]
            var cost = 0L
            for (index in keptStart - 1 downTo start) {
                val item = messages.optJSONObject(index)
                if (isSummary(item)) continue
                cost += estimateMessageTokens(item)
                if (used + cost > budget && roundStarts.size - i > minKeepRounds) break
            }
            if (used + cost > budget && roundStarts.size - i > minKeepRounds) break
            used += cost
            keptStart = start
            droppedRounds--
        }
        if (legacyBudget && droppedRounds == 0) return Outcome()

        val keptSummaries = mutableSetOf<Int>()
        for (index in historyEnd - 1 downTo systemCount) {
            val item = messages.optJSONObject(index)
            if (!isSummary(item)) continue
            val cost = estimateMessageTokens(item)
            if (used + cost <= budget) {
                keptSummaries.add(index)
                used += cost
            }
        }

        // Compact in source order, preserving the relative order of turns and summaries.
        var writeIndex = systemCount
        for (index in systemCount until historyEnd) {
            val item = messages.opt(index)
            val keep = if (isSummary(item as? JSONObject)) index in keptSummaries else index >= keptStart
            if (!keep) continue
            if (writeIndex != index) messages.put(writeIndex, item)
            writeIndex++
        }
        val dropCount = historyEnd - writeIndex
        if (dropCount == 0) return Outcome()
        messages.put(writeIndex, messages.opt(historyEnd))
        for (index in historyEnd downTo writeIndex + 1) messages.remove(index)
        return Outcome(omittedMessages = dropCount, omittedUserRounds = droppedRounds)
    }

    private fun isSummary(message: JSONObject?): Boolean = message?.optBoolean("_eta_context_summary") == true

    private fun isUserTurn(message: JSONObject?): Boolean =
        message != null && message.optString("role") == "user" && !message.has("_eta_observation") && !isSummary(message)
}
