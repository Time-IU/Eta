package io.github.mangi.eta.ui.markdown

import java.security.MessageDigest

internal data class MarkdownGalleryDocMessageIdentity(
    val conversationKey: String,
    val messageId: String,
    val candidate: Int,
)

internal fun MarkdownGalleryDocMessageIdentity.draftKey(offset: Int, originalFenceBody: String): String =
    MessageDigest.getInstance("SHA-256").run {
        for (part in listOf(conversationKey, messageId, candidate.toString(), offset.toString(), originalFenceBody)) {
            update(part.length.toString().toByteArray(Charsets.UTF_8))
            update(':'.code.toByte())
            update(part.toByteArray(Charsets.UTF_8))
        }
        digest().joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }
