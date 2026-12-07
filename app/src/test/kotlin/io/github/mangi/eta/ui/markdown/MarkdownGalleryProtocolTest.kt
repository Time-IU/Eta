package io.github.mangi.eta.ui.markdown

import org.junit.Assert.*
import org.junit.Test

class MarkdownGalleryProtocolTest {
    @Test fun acceptsOnlyExplicitAttachmentOrHttpsImages() {
        val parsed = parseMarkdownGallery("""{"version":1,"items":[{"kind":"attachment","id":"img_1","alt":"photo"},{"kind":"https","url":"https://example.org/a.png","alt":"remote"}]}""")
        assertEquals(2, parsed?.items?.size)
        assertEquals(MarkdownGalleryItem.Kind.Attachment, parsed?.items?.first()?.kind)
    }
    @Test fun rejectsUnknownFieldsDuplicateKeysAndUnsafeUris() {
        assertNull(parseMarkdownGallery("""{"version":1,"items":[],"extra":1}"""))
        assertNull(parseMarkdownGallery("""{"version":1,"version":1,"items":[]}"""))
        assertNull(parseMarkdownGallery("""{"version":1,"items":[{"kind":"https","url":"http://bad.example/x","alt":"x"}]}"""))
        assertNull(parseMarkdownGallery("""{"version":1,"items":[{"kind":"attachment","id":"content://secret","alt":"x"}]}"""))
        assertNull(parseMarkdownGallery("""{"version":1,"items":[{"kind":"https","url":"https://u:p@example.org/x","alt":"x"}]}"""))
    }
    @Test fun rejectsEmptyAndOversizedGallery() {
        assertNull(parseMarkdownGallery("""{"version":1,"items":[]}"""))
        val item = """{"kind":"attachment","id":"i","alt":""}"""
        assertNull(parseMarkdownGallery("""{"version":1,"items":[${(1..13).joinToString(",") { item }}]}"""))
    }
}
