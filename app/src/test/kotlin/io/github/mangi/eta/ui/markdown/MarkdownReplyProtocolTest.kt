package io.github.mangi.eta.ui.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MarkdownReplyProtocolTest {
    @Test fun choiceIsOnlyVisibleDraftText() {
        val result = parseMarkdownChoice("""{"version":1,"question":"Pick","options":["A","B"]}""")
        assertEquals(MarkdownChoice("Pick", listOf("A", "B")), result)
        assertEquals("notes\n\nB", mergeConfirmedFormIntoDraft("notes", requireNotNull(result).options.last()))
        listOf(
            """{"options":["A","B"],"command":"run"}""",
            """{"options":["A","A"]}""",
            """{"options":["A","B"],"options":["X","Y"]}""",
            """{"options":["A","B\nC"]}""",
            """{"version":2,"options":["A","B"]}""",
        ).forEach { assertNull(it, parseMarkdownChoice(it)) }
    }

    @Test fun webLinksAndMailRejectAmbiguousAuthoritiesAndHeaders() {
        for (url in listOf("https://example.org:8443/path?x=1#top", "mailto:a+b@example.org", "http://example.org")) {
            assertEquals(url, safeLinkUrl(url))
        }
        listOf(
            "javascript:alert(1)", "https:evil", "https://user@example.org", "https://example.org:65536/",
            "https://example.org\\@localhost", "https://example.org/%0a", "https://example.org/\u202E",
            "mailto:a@example.org?bcc=b@example.org", "file:///tmp/a", "content://media/a",
        ).forEach { assertNull(it, safeLinkUrl(it)) }
    }

    @Test fun videoRequiresHttpsAndNeverAcceptsLocalSourcesOrCustomHeaders() {
        val url = "https://media.example.org/movie.mp4"
        assertEquals(url, parseMarkdownVideo(url)?.address)
        assertEquals("Movie", parseMarkdownVideo("""{"version":1,"title":"Movie","url":"$url"}""")?.title)
        listOf(
            "http://media.example.org/a", "https://127.0.0.1/a", "https://[::1]/a", "https://host.local/a",
            "file:///storage/a", "content://media/a", "https://example.org:123/a", "$url\n$url",
            """{"url":"$url","headers":{}}""",
        ).forEach { assertNull(it, parseMarkdownVideo(it)) }
    }

    @Test fun promptAndSamplesUseTheSameValidCardPayloads() {
        val caps = RichReplyCapabilities
        for (name in listOf(caps.choiceFence, caps.videoFence)) {
            val body = RichReplySamples.validBodies.getValue(name)
            check("$name：$body" in caps.modelInstructions)
            check(RichReplySamples.fence(name, body) in RichReplySamples.markdown)
        }
        check(checkNotNull(parseMarkdownChoice(caps.choiceExample)).options.last().length > 24)
        assertEquals("media.example.org", parseMarkdownVideo(caps.videoExample)?.host)
    }

    @Test fun longerVideoTimeoutKeepsGalleryNetworkGuards() {
        assertEquals(15_000, galleryHttp.callTimeoutMillis)
        assertEquals(120_000, videoHttp.callTimeoutMillis)
        assertEquals(20_000, videoHttp.readTimeoutMillis)
        check(videoHttp.dns === galleryHttp.dns && videoHttp.proxy == galleryHttp.proxy)
        check(!videoHttp.followRedirects && !videoHttp.followSslRedirects)
        check(videoHttp.interceptors == galleryHttp.interceptors)
    }
}
