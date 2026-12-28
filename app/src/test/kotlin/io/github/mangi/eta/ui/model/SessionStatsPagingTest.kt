package io.github.mangi.eta.ui.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionStatsPagingTest {
    @Test fun onlyMatchingRunSupplementCarriesUsageAcrossPage() {
        val usage = TokenUsageUi(inputTokens = 22)
        val prefix = advanceSessionStats(SessionStatsPrefixState(), listOf(AgentMessageUi("assistant-run-1", "", usage = usage)))
        fun latest(id: String) = latestContextUsage(listOf(UserMessageUi(id, "")), null, prefix).latestUsage
        assertEquals(usage, latest("user-run-supplement-1"))
        assertNull(latest("user-other-supplement-1"))
    }

    @Test fun everyWindowMatchesWholeSessionIncludingCompactionPayback() {
        val messages = listOf(
            UserMessageUi("u", "text"),
            AgentMessageUi("a", "", usage = TokenUsageUi(contextTokens = 8000, inputTokens = 8000)),
            SystemNoticeMessageUi("c", SystemNoticeCode.ContextCompaction, archiveId = "archive",
                usage = TokenUsageUi(inputTokens = 8000, outputTokens = 300)),
            AgentMessageUi("b", "", usage = TokenUsageUi(inputTokens = 500, cachedTokens = 20)),
            AgentMessageUi("d", "", usage = TokenUsageUi(inputTokens = 600, cachedTokens = 50)),
            UserMessageUi("new", "pending"),
        )
        val full = latestContextUsage(messages, null)
        assertNull(full.contextTokens)
        assertNull(full.latestUsage)
        assertEquals(480, full.sessionStats.compactionRepayTokens)
        for (split in 0..messages.size) {
            val prefix = advanceSessionStats(SessionStatsPrefixState(), messages.take(split))
            repeat(2) { assertEquals(full, latestContextUsage(messages.drop(split), null, prefix)) }
        }
    }
}
