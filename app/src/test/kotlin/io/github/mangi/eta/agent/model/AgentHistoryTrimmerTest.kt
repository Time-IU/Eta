package io.github.mangi.eta.agent.model

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class AgentHistoryTrimmerTest {
    @Test fun keepsWholeNewestRoundsWithSystemAndCurrentInputIntact() {
        val system = message("system", "system")
        val old = message("user", "old".repeat(3_000))
        val recent = message("user", "recent")
        val tool = message("tool", "result")
        val newest = message("user", "newest")
        val current = message("user", "current")
        val messages = JSONArray().put(system).put(old).put(recent).put(tool).put(newest).put(current)
        assertEquals(AgentHistoryTrimmer.Outcome(1, 1), AgentHistoryTrimmer.trimInPlace(messages, 1, 300, minKeepRounds = 1))
        assertEquals(5, messages.length())
        listOf(system, recent, tool, newest, current).forEachIndexed { i, expected -> assertSame(expected, messages.getJSONObject(i)) }
    }

    @Test fun skipsSerializingToolBudgetWhenTooFewRoundsCouldBeTrimmed() {
        val messages = JSONArray().put(message("user", "old")).put(message("user", "current"))
        assertEquals(AgentHistoryTrimmer.Outcome(), AgentHistoryTrimmer.trimInPlace(messages, 0, 300, minKeepRounds = 10, legacyBudget = true) {
            error("unused tool budget should not be estimated")
        })
    }

    @Test fun fixedInputAndSchemaCanConsumeEntireBudgetWithoutDroppingCurrentInput() {
        val system = message("system", "system".repeat(30))
        val current = message("user", "current".repeat(30))
        val messages = JSONArray().put(system).put(message("user", "prior"))
            .put(message("assistant", "call").put("tool_calls", JSONArray().put(JSONObject())))
            .put(message("tool", "result")).put(current)
        assertEquals(AgentHistoryTrimmer.Outcome(3, 1),
            AgentHistoryTrimmer.trimInPlace(messages, 1, 170, reservedTokens = 75))
        assertSame(system, messages.getJSONObject(0))
        assertSame(current, messages.getJSONObject(1))
    }

    @Test fun preservesAnAffordableSummaryBeforeRetainedTurns() {
        val summary = message("assistant", "folded").put("_eta_context_summary", true)
        val recent = message("user", "recent")
        val current = message("user", "current")
        val messages = JSONArray().put(summary).put(message("user", "old".repeat(1000))).put(recent).put(current)
        assertEquals(AgentHistoryTrimmer.Outcome(1, 1), AgentHistoryTrimmer.trimInPlace(messages, 0, 200))
        assertSame(summary, messages.getJSONObject(0))
        assertSame(recent, messages.getJSONObject(1))
        assertSame(current, messages.getJSONObject(2))
    }

    @Test fun interleavedSummaryCannotDisplaceNewestWholeToolTurn() {
        val recent = message("user", "recent")
        val call = message("assistant", "call").put("tool_calls", JSONArray().put(JSONObject()))
        val result = message("tool", "result")
        val summary = message("assistant", "folded".repeat(1000)).put("_eta_context_summary", true)
        val current = message("user", "current")
        val messages = JSONArray().put(recent).put(call).put(result).put(summary).put(current)
        assertEquals(AgentHistoryTrimmer.Outcome(1, 0), AgentHistoryTrimmer.trimInPlace(messages, 0, 200))
        assertEquals(4, messages.length())
        listOf(recent, call, result, current).forEachIndexed { i, expected -> assertSame(expected, messages.getJSONObject(i)) }
    }

    private fun message(role: String, content: String) = JSONObject().put("role", role).put("content", content)
}
