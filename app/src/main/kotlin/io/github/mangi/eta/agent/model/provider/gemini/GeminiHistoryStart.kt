package io.github.mangi.eta.agent.model.provider.gemini

import org.json.JSONArray
import org.json.JSONObject

internal object GeminiHistoryStart {
    fun find(messages: JSONArray, native: (JSONObject) -> JSONArray?): Int {
        var user = messages.length()
        var chain: Int? = null
        var explicit: Int? = null
        for (index in 0 until messages.length()) {
            val message = messages.optJSONObject(index) ?: continue
            if (GeminiEphemeralState.isRunStart(message)) explicit = index
            when (message.optString("role")) {
                "user" -> if (!message.optBoolean("_eta_observation")) user = index
                "assistant" -> {
                    val parts = native(message)
                    val calls = parts != null && (0 until parts.length()).any {
                        val part = parts.optJSONObject(it)
                        part?.has("functionCall") == true || part?.optString("type") == "function_call"
                    }
                    // A supplement does not end an active native tool chain. A final answer does.
                    if (calls) chain = chain ?: minOf(user, index) else {
                        chain = null
                        user = messages.length()
                    }
                }
            }
        }
        return explicit ?: chain ?: user
    }
}
