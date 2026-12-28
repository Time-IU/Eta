package io.github.mangi.eta.agent.model.provider.openai

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAiWireSchemaTest {
    private val config = AgentModelClient.ModelConfig(baseUrl = "https://example.invalid/v1", apiKey = "",
        model = "fixture", systemPrompt = "fixture")

    @Test fun bothEndpointsProjectIndependentObjectBranches() {
        val tools = JSONArray("""[{"type":"function","function":{"name":"test","parameters":{
            "type":"object","properties":{"x":{"type":"string"}},"oneOf":[{"required":["x"]}]}}}]""")
        val original = tools.toString()
        val messages = JSONArray("""[{"role":"user","content":"test"}]""")
        val chat = OpenAiChatCompletionsProvider.buildRequestJson(config, messages, tools)
        val responses = OpenAiResponsesProvider.buildRequestJson(config, messages, tools)
        val nested = chat.getJSONArray("tools").getJSONObject(0).getJSONObject("function")
        val flat = responses.getJSONArray("tools").getJSONObject(0)
        for (tool in listOf(nested, flat)) {
            val params = tool.getJSONObject("parameters")
            val branch = params.getJSONArray("oneOf").getJSONObject(0)
            assertTrue(branch.getJSONObject("properties").has("x"))
            branch.getJSONObject("properties").remove("x")
            assertTrue(params.getJSONObject("properties").has("x"))
        }
        assertEquals(original, tools.toString())
    }
}
