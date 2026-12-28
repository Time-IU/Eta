package io.github.mangi.eta.agent.model.provider.gemini

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class GeminiToolTurnBoundaryTest {
    private fun batch() = JSONArray("""[
        {"role":"user","content":"old"},
        {"role":"assistant","content":"answer","_eta_vertex_parts":[{"text":"answer","thoughtSignature":"stale"}]},
        {"role":"user","content":"new"},
        {"role":"assistant","tool_calls":[{"id":"a"},{"id":"b"}],
         "_eta_vertex_parts":[{"functionCall":{"name":"read"}},{"functionCall":{"name":"read"}}]},
        {"role":"tool","tool_call_id":"b","content":"second"},
        {"role":"user","content":"supplement"}
    ]""")

    @Test fun outOfOrderResultsPrecedeSupplementInTheirOwnTurn() {
        val messages = batch().put(JSONObject("""{"role":"tool","tool_call_id":"a","content":"first"}"""))
        val result = VertexContentHistory.contents(messages)
        assertFalse(result.toString().contains("stale"))
        assertEquals(4, result.length())
        val parts = result.getJSONObject(2).getJSONArray("parts")
        assertEquals(2, parts.length())
        for ((i, value) in listOf("first", "second").withIndex()) {
            assertEquals(value, parts.getJSONObject(i).getJSONObject("functionResponse")
                .getJSONObject("response").getString("result"))
        }
        assertEquals("supplement", result.getJSONObject(3).getJSONArray("parts").getJSONObject(0).getString("text"))
    }

    @Test fun missingSiblingCannotBeSentAsCompleteBatch() {
        assertThrows(IllegalArgumentException::class.java) { VertexContentHistory.contents(batch()) }
    }

    @Test fun explicitNewRunBlocksPreviousInteractionSteps() {
        val messages = batch()
        GeminiEphemeralState.attachSteps(messages.getJSONObject(3), JSONArray("""[{"type":"function_call"}]"""))
        assertEquals(2, GeminiHistoryStart.find(messages, GeminiEphemeralState::steps))
        GeminiEphemeralState.markRunStart(messages.getJSONObject(5))
        assertEquals(5, GeminiHistoryStart.find(messages, GeminiEphemeralState::steps))
    }
}
