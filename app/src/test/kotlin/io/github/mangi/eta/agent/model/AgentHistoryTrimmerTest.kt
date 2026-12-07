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
        assertEquals(AgentHistoryTrimmer.Outcome(), AgentHistoryTrimmer.trimInPlace(messages, 0, 300) {
            error("unused tool budget should not be estimated")
        })
    }

    private fun message(role: String, content: String) = JSONObject().put("role", role).put("content", content)
}
