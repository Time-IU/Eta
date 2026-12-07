package io.github.mangi.eta.ui.markdown

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import top.yukonga.miuix.kmp.basic.Text

/** Explicit renderer entry points suitable for a Markdown fence dispatcher; source is the raw fence body. */
@Composable
internal fun MarkdownGalleryBlock(
    source: String,
    trustedAttachments: Map<String, Uri> = emptyMap(),
    modifier: Modifier = Modifier,
    cacheScope: String? = null,
) {
    MarkdownRichReplyCard(title = stringResource(R.string.markdown_rich_gallery), modifier = modifier) {
        MarkdownGalleryContent(source, trustedAttachments, cacheScope)
    }
}

/** onEdited receives a canonical payload only when the user applies the edit. */
@Composable
internal fun MarkdownDocBlock(source: String, onEdited: (String) -> Unit = {}, modifier: Modifier = Modifier) {
    val parsed = remember(source) { parseMarkdownDoc(source) }
    if (parsed == null) {
        Box(modifier) { Text(stringResource(R.string.markdown_doc_invalid)) }
    } else key(source) {
        MarkdownDocCard(parsed, modifier = modifier, onEdited = onEdited)
    }
}
