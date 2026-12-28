package io.github.mangi.eta.ui.markdown

import java.net.ProtocolException
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response

/** Runs inside one gallery call, so the existing timeout bounds the entire redirect chain. */
internal object MarkdownGalleryRedirects : Interceptor {
    private const val MAX_REDIRECTS = 3

    override fun intercept(chain: Interceptor.Chain): Response {
        var request = chain.request()
        val visited = mutableSetOf<HttpUrl>()
        repeat(MAX_REDIRECTS + 1) { hop ->
            val url = request.url
            if (!url.isHttps || !mediaHostAllowed(url.host) || url.encodedUsername.isNotEmpty() || url.encodedPassword.isNotEmpty()) {
                throw ProtocolException("Gallery requires HTTPS without credentials")
            }
            if (!visited.add(url.newBuilder().fragment(null).build())) {
                throw ProtocolException("Gallery redirect loop")
            }
            // Every new connection uses the gallery client's public-address-only DNS and no proxy.
            val response = chain.proceed(request)
            if (response.code !in listOf(301, 302, 303, 307, 308)) return response
            val next = response.use {
                if (hop == MAX_REDIRECTS) throw ProtocolException("Too many gallery redirects")
                val location = it.header("Location")?.takeIf(String::isNotBlank)
                location?.let(url::resolve) ?: throw ProtocolException("Invalid gallery redirect")
            }
            request = request.newBuilder().url(next).build()
        }
        throw ProtocolException("Too many gallery redirects")
    }
}
