package io.github.mangi.eta.ui.markdown

import org.junit.Assert.*
import org.junit.Test

class MarkdownGalleryDocChatContractTest {
    @Test fun rejectsEscapedDuplicateAndNonStringTokens() {
        assertNull(parseMarkdownGallery("""{"version":1,"items":[{"kind":"attachment","id":"i","\u0069d":"j","alt":""}]}"""))
        assertNull(parseMarkdownGallery("""{"version":1,"items":[{"kind":"attachment","id":123,"alt":""}]}"""))
        assertNull(parseMarkdownDoc("""{"version":1,"title":"T","content":null}"""))
    }

    @Test fun rejectsNoncanonicalHttpsAuthority() {
        for (url in listOf("https://u@example.com/a", "https://example.com:/a", "https://example.com:443/a", "https://127.0.0.1/a")) {
            assertNull(url, parseMarkdownGallery("""{"version":1,"items":[{"kind":"https","url":"$url","alt":""}]}"""))
        }
    }

    @Test fun editsRoundTripWithWireLimit() {
        for (text in listOf("# Report\n`x`", "中文\n🖼", "quotation: \" backslash: \\")) {
            assertEquals(MarkdownDoc("Title", text), canonicalMarkdownDocEdit("Title", text)?.let(::parseMarkdownDoc))
        }
        assertNull(canonicalMarkdownDocEdit("", "body"))
        assertNull(canonicalMarkdownDocEdit("T", "漢".repeat(50_000)))
    }

    @Test fun savedCopiesAreScopedToChatCandidateOffsetAndSource() {
        val identity = MarkdownGalleryDocMessageIdentity("conversation", "message", 0)
        val original = identity.draftKey(7, "original")
        assertEquals(original, identity.copy().draftKey(7, "original"))
        assertEquals(64, original.length)
        assertNotEquals(original, identity.copy(conversationKey = "other").draftKey(7, "original"))
        assertNotEquals(original, identity.copy(messageId = "other").draftKey(7, "original"))
        assertNotEquals(original, identity.copy(candidate = 1).draftKey(7, "original"))
        assertNotEquals(original, identity.draftKey(8, "original"))
        assertNotEquals(original, identity.draftKey(7, "changed"))
    }
}
