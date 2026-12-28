package io.github.mangi.eta.ui.markdown

import org.junit.Assert.*
import org.junit.Test

class MarkdownDocProtocolTest {
    @Test fun parsesAndRoundTripsEscapedMarkdown() {
        val encoded = encodeMarkdownDoc("A \"title\"", "# Heading\n\n`text`")
        assertEquals(MarkdownDoc("A \"title\"", "# Heading\n\n`text`"), parseMarkdownDoc(encoded))
    }
    @Test fun rejectsUnknownKeysBadVersionAndNonStrings() {
        assertNull(parseMarkdownDoc("""{"version":1,"title":"x","content":"y","extra":true}"""))
        assertNull(parseMarkdownDoc("""{"version":2,"title":"x","content":"y"}"""))
        assertNull(parseMarkdownDoc("""{"version":1,"title":"x","content":false}"""))
    }
    @Test fun boundsTitleAndContent() {
        assertNull(parseMarkdownDoc(encodeMarkdownDoc("", "x")))
        assertNull(parseMarkdownDoc(encodeMarkdownDoc("x", "a".repeat(96 * 1024 + 1))))
        assertNull(parseMarkdownDoc("x".repeat(128 * 1024 + 1)))
    }
}
