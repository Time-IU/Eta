package io.github.mangi.eta.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticRedactionTest {
    @Test fun redactsLegacyStackAndLogLinesIdempotently() {
        val report = listOf(
            "IllegalStateException: password=one two", "at App.main(App.kt:3)",
            "Authorization: Bearer abc", "{\"api_key\":\"abc\"}", "Cookie: sid=abc",
            "https://example.org/path?x=abc", "person@example.org", "sk-example1234",
            "-----BEGIN PRIVATE KEY-----", "abc", "-----END PRIVATE KEY-----",
        ).joinToString("\n")
        val result = DiagnosticRedaction.text(report)
        assertEquals(result, DiagnosticRedaction.text(result))
        assertTrue(result.contains("at App.main(App.kt:3)"))
        listOf("one", "two", "abc", "example", "PRIVATE KEY").forEach { assertFalse(result.contains(it)) }
    }
}
