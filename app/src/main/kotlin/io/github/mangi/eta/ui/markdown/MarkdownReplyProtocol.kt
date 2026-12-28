package io.github.mangi.eta.ui.markdown

import java.net.URI

private val unsafeEscape = Regex("%(?:0[0-9a-f]|1[0-9a-f]|7f|5c)", RegexOption.IGNORE_CASE)
private val mailAddress = Regex("[a-zA-Z0-9._+~-]+@[a-zA-Z0-9-]+(?:\\.[a-zA-Z0-9-]+)+")

private fun unsafeChar(c: Char) = c.isISOControl() || c.category == CharCategory.FORMAT ||
    c == '\u2028' || c == '\u2029'

/** URI and Android must agree on where the authority ends. Do not allow opaque web URLs. */
internal fun safeLinkUrl(url: String): String? = runCatching {
    require(url.length in 1..8192 && url.none(::unsafeChar) && '\\' !in url && !unsafeEscape.containsMatchIn(url))
    val value = url.trim(' ')
    val uri = URI(value)
    when (uri.scheme?.lowercase()) {
        "http", "https" -> {
            val host = requireNotNull(uri.host)
            require(uri.rawUserInfo == null && !host.endsWith('.') && '%' !in host)
            require(uri.port == -1 || uri.port in 1..65535)
            require(uri.rawAuthority == if (uri.port == -1) host else "$host:${uri.port}")
        }
        "mailto" -> require(uri.rawFragment == null && mailAddress.matches(uri.rawSchemeSpecificPart))
        else -> error("Unsupported link")
    }
    value
}.getOrNull()

/** IP literals can bypass the media client's DNS hook, including on redirects. */
internal fun mediaHostAllowed(host: String): Boolean = '.' in host && ':' !in host &&
    host.substringAfterLast('.').all(Char::isLetter) && host.lastOrNull()?.isLetter() == true &&
    !host.endsWith(".local", true) && !host.endsWith(".localhost", true)

internal data class MarkdownChoice(val title: String?, val options: List<String>)
internal data class MarkdownVideo(val title: String?, val address: String, val host: String)

private fun MarkdownGalleryDocJson.caption(): String = string().trim().also {
    require(it.length in 1..160 && it.none(::unsafeChar))
}

internal fun parseMarkdownChoice(source: String): MarkdownChoice? = runCatching {
    require(source.length <= 8192)
    val reader = MarkdownGalleryDocJson(source)
    var title: String? = null
    var options: List<String>? = null
    reader.fields { key ->
        when (key) {
            "version" -> reader.version()
            "title", "question" -> { require(title == null); title = reader.caption() }
            "options" -> options = reader.array(12) { reader.caption() }
            else -> error("Unknown choice field")
        }
    }
    reader.end()
    val values = requireNotNull(options)
    require(values.size >= 2 && values.distinct().size == values.size)
    MarkdownChoice(title, values)
}.getOrNull()

internal fun parseMarkdownVideo(source: String): MarkdownVideo? = runCatching {
    require(source.length <= 8192)
    val body = source.trim()
    var title: String? = null
    var url: String? = null
    if (body.startsWith('{')) {
        val reader = MarkdownGalleryDocJson(body)
        reader.fields { key ->
            when (key) {
                "version" -> reader.version()
                "title" -> title = reader.caption()
                "url", "src" -> { require(url == null); url = reader.string() }
                else -> error("Unknown video field")
            }
        }
        reader.end()
    } else url = body
    val address = requireNotNull(safeLinkUrl(requireNotNull(url)))
    val uri = URI(address)
    require(uri.host != null)
    require(uri.scheme == "https" && uri.port in listOf(-1, 443) && mediaHostAllowed(uri.host))
    MarkdownVideo(title, address, uri.host)
}.getOrNull()
