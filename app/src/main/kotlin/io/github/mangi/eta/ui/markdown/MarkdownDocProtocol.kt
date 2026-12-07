package io.github.mangi.eta.ui.markdown

import kotlinx.serialization.json.JsonPrimitive

internal data class MarkdownDoc(val title: String, val content: String)
internal const val markdownDocMaxWireBytes = 128 * 1024
internal const val markdownDocMaxContentChars = 96 * 1024

/** Strict eta-doc v1: exactly {"version":1,"title":"…","content":"…"}. */
internal fun parseMarkdownDoc(source: String): MarkdownDoc? = runCatching {
    require(source.length <= markdownDocMaxWireBytes && source.toByteArray(Charsets.UTF_8).size <= markdownDocMaxWireBytes)
    var hasVersion = false
    var title: String? = null
    var content: String? = null
    val reader = MarkdownGalleryDocJson(source)
    reader.fields { key ->
        when (key) {
            "version" -> { reader.version(); hasVersion = true }
            "title" -> title = reader.string()
            "content" -> content = reader.string()
            else -> error("Unknown document field")
        }
    }
    reader.end()
    require(hasVersion)
    MarkdownDoc(requireNotNull(title), requireNotNull(content)).also { require(it.hasValidFields()) }
}.getOrNull()

private fun MarkdownDoc.hasValidFields(): Boolean =
    title.length in 1..120 && title.none { it.isISOControl() } &&
        Charsets.UTF_8.newEncoder().canEncode(title) &&
        Charsets.UTF_8.newEncoder().canEncode(content) &&
        content.length <= markdownDocMaxContentChars && '\u0000' !in content

internal fun encodeMarkdownDoc(title: String, content: String): String =
    "{\"version\":1,\"title\":${JsonPrimitive(title)},\"content\":${JsonPrimitive(content)}}"

internal fun canonicalMarkdownDocEdit(title: String, content: String): String? {
    if (!MarkdownDoc(title, content).hasValidFields()) return null
    return encodeMarkdownDoc(title, content).takeIf { it.toByteArray(Charsets.UTF_8).size <= markdownDocMaxWireBytes }
}
