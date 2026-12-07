package io.github.mangi.eta.ui.markdown

import java.net.ProtocolException
import java.lang.reflect.Proxy
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MarkdownGalleryRedirectsTest {
    private val requests = mutableListOf<String>()

    private fun request(vararg redirects: String?): Int {
        val initial = Request.Builder().url("https://picsum.photos/start").build()
        val chain = Proxy.newProxyInstance(
            Interceptor.Chain::class.java.classLoader, arrayOf(Interceptor.Chain::class.java),
        ) { _, method, args ->
            when (method.name) {
                "request" -> initial
                "proceed" -> {
                    val request = args!![0] as Request
                    val hop = requests.size
                    requests += request.url.toString()
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                        .code(if (hop < redirects.size) 302 else 200).message("test")
                        .body(byteArrayOf().toResponseBody())
                        .apply { redirects.getOrNull(hop)?.let { header("Location", it) } }
                        .build()
                }
                else -> error("Unexpected call: ${method.name}")
            }
        } as Interceptor.Chain
        return MarkdownGalleryRedirects.intercept(chain).use { it.code }
    }

    @Test fun followsCdnAndRelativeLocation() {
        assertEquals(200, request("https://fastly.picsum.photos/image?sig=x", "next?sig=y"))
        assertEquals(listOf("https://picsum.photos/start", "https://fastly.picsum.photos/image?sig=x",
            "https://fastly.picsum.photos/next?sig=y"), requests)
    }

    @Test fun directImagesStillWork() {
        assertEquals(200, request())
        assertEquals(1, requests.size)
    }

    @Test fun rejectsHttpBeforeContactingIt() {
        assertThrows(ProtocolException::class.java) { request("http://fastly.picsum.photos/image") }
        assertEquals(1, requests.size)
    }

    @Test fun rejectsCredentialsBeforeContactingTarget() {
        assertThrows(ProtocolException::class.java) { request("https://user:password@fastly.picsum.photos/image") }
        assertEquals(1, requests.size)
    }

    @Test fun rejectsMissingLocation() {
        assertThrows(ProtocolException::class.java) { request(null) }
        assertEquals(1, requests.size)
    }

    @Test fun rejectsLoopEvenWhenFragmentDiffers() {
        assertThrows(ProtocolException::class.java) { request("/start#again") }
        assertEquals(1, requests.size)
    }

    @Test fun stopsAfterThreeRedirects() {
        assertThrows(ProtocolException::class.java) { request("/a", "/b", "/c", "/d") }
        assertEquals(4, requests.size)
    }
}
