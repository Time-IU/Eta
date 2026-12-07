package io.github.mangi.eta.ui.markdown

import java.net.URI

internal data class MarkdownGalleryItem(val kind: Kind, val value: String, val alt: String) {
    enum class Kind { Attachment, Https }
}

internal data class MarkdownGallery(val items: List<MarkdownGalleryItem>)

internal val markdownGalleryAttachmentId = Regex("[A-Za-z0-9_-]{1,96}")

/** The wire can nominate an opaque attachment ID, never a content or file URI. */
internal fun parseMarkdownGallery(source: String): MarkdownGallery? = runCatching {
    require(source.length <= 16_384 && source.toByteArray(Charsets.UTF_8).size <= 16_384)
    val reader = MarkdownGalleryDocJson(source)
    var hasVersion = false
    var items: List<MarkdownGalleryItem>? = null
    reader.fields { key ->
        when (key) {
            "version" -> { reader.version(); hasVersion = true }
            "items" -> items = reader.array(12) {
                var kind: String? = null
                var id: String? = null
                var url: String? = null
                var alt: String? = null
                reader.fields { itemKey ->
                    when (itemKey) {
                        "kind" -> kind = reader.string()
                        "id" -> id = reader.string()
                        "url" -> url = reader.string()
                        "alt" -> alt = reader.string()
                        else -> error("Unknown item field")
                    }
                }
                val caption = requireNotNull(alt).also { require(it.length <= 160) }
                when (kind) {
                    "attachment" -> {
                        require(url == null)
                        val value = requireNotNull(id).also { require(markdownGalleryAttachmentId.matches(it)) }
                        MarkdownGalleryItem(MarkdownGalleryItem.Kind.Attachment, value, caption)
                    }
                    "https" -> {
                        require(id == null)
                        val value = requireNotNull(url).also { require(it.length in 1..2048) }
                        val uri = URI(value)
                        // Exact authority rejects credentials, explicit/empty ports and parser disagreement.
                        require(uri.scheme == "https" && uri.host != null && uri.rawAuthority == uri.host &&
                            uri.host.any(Char::isLetter) && !uri.host.endsWith('.') && '.' in uri.host &&
                            uri.rawFragment == null)
                        MarkdownGalleryItem(MarkdownGalleryItem.Kind.Https, value, caption)
                    }
                    else -> error("Unknown item kind")
                }
            }
            else -> error("Unknown gallery field")
        }
    }
    reader.end()
    require(hasVersion)
    MarkdownGallery(requireNotNull(items).also { require(it.isNotEmpty()) })
}.getOrNull()
