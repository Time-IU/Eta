package io.github.mangi.eta.ui.components.custom

import androidx.compose.ui.text.AnnotatedString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class MessageCopyFeedbackTest {
    @Test fun writesUnchangedFullBodyOrSelectionExactlyOnceBeforeFeedback() {
        for (payload in listOf("  **正文**\n\n二行 👋\n", "正文\n二行")) {
            val feedback = MessageCopyFeedback()
            val writes = mutableListOf<AnnotatedString>()
            feedback.copy(payload) {
                assertNull(feedback.token)
                writes.add(it)
            }
            assertEquals(listOf(AnnotatedString(payload)), writes)
            assertNotNull(feedback.token)
        }
    }

    @Test fun repeatCopyRestartsFeedbackAndOldExpiryCannotDismissIt() {
        val feedback = MessageCopyFeedback()
        feedback.copy("same") { }
        val first = checkNotNull(feedback.token)
        feedback.copy("same") { }
        val second = checkNotNull(feedback.token)
        assertNotSame(first, second)
        feedback.expire(first)
        assertSame(second, feedback.token)
        feedback.expire(second)
        assertNull(feedback.token)
    }

    @Test fun failedClipboardWriteDoesNotPublishFeedback() {
        val feedback = MessageCopyFeedback()
        assertThrows(IllegalStateException::class.java) {
            feedback.copy("text") { error("write failed") }
        }
        assertNull(feedback.token)
    }
}
