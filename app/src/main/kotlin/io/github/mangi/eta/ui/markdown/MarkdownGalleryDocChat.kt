package io.github.mangi.eta.ui.markdown

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf

private data class GalleryDocChatContext(
    val message: MarkdownGalleryDocMessageIdentity,
    val trustedImageAttachments: Map<String, Uri>,
    val persistDocDrafts: Boolean,
)

private val LocalGalleryDocChat = staticCompositionLocalOf<GalleryDocChatContext?> { null }

/** Only wrap the completed assistant answer. The map must come from scoped, app-owned image metadata. */
@Composable
internal fun MarkdownGalleryDocChatHost(
    conversationKey: String,
    messageId: String,
    selectedCandidate: Int,
    trustedImageAttachments: Map<String, Uri> = emptyMap(),
    persistDocDrafts: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = remember(conversationKey, messageId, selectedCandidate, trustedImageAttachments, persistDocDrafts) {
        if (conversationKey.isBlank() || messageId.isBlank()) null else GalleryDocChatContext(
            MarkdownGalleryDocMessageIdentity(conversationKey, messageId, selectedCandidate),
            trustedImageAttachments.filter { (id, uri) ->
                markdownGalleryAttachmentId.matches(id) && uri.scheme == "content" && !uri.authority.isNullOrEmpty()
            },
            persistDocDrafts,
        )
    }
    CompositionLocalProvider(LocalGalleryDocChat provides context, content = content)
}

@Composable
internal fun WithoutMarkdownGalleryDocChat(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalGalleryDocChat provides null, content = content)
}

/** Call before the ordinary code renderer; false means keep the existing source fallback. */
@Composable
internal fun RenderMarkdownGalleryDocChatFence(block: MarkdownCode, realCloser: Boolean): Boolean {
    val context = LocalGalleryDocChat.current ?: return false
    if (!realCloser) return false
    val source = block.text.text
    when (block.language) {
        RichReplyCapabilities.choiceFence, RichReplyCapabilities.videoFence, "video" -> {
            if (!LocalCompletedChatRichReply.current) return false
            return key(context.message, block.offset, source, block.language) {
                RenderReplyCard(block.language == RichReplyCapabilities.choiceFence, source)
            }
        }
        RichReplyCapabilities.galleryFence -> {
            if (remember(source) { parseMarkdownGallery(source) } == null) return false
            key(context.message, block.offset, source, context.trustedImageAttachments) {
                val cacheScope = remember(context.message, block.offset, source) {
                    context.message.draftKey(block.offset, source)
                }
                MarkdownGalleryBlock(source, context.trustedImageAttachments, cacheScope = cacheScope)
            }
        }
        RichReplyCapabilities.docFence -> {
            val parsed = remember(source) { parseMarkdownDoc(source) } ?: return false
            val draftKey = remember(context.message, block.offset, source) { context.message.draftKey(block.offset, source) }
            key(draftKey) { MarkdownDocCard(parsed, draftKey = draftKey.takeIf { context.persistDocDrafts }) }
        }
        else -> return false
    }
    return true
}
