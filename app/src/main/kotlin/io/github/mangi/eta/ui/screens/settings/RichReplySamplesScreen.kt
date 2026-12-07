package io.github.mangi.eta.ui.screens.settings

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.markdown.LocalChatRichReplyDraft
import io.github.mangi.eta.ui.markdown.LocalCompletedChatRichReply
import io.github.mangi.eta.ui.markdown.MarkdownContent
import io.github.mangi.eta.ui.markdown.MarkdownGalleryDocChatHost
import io.github.mangi.eta.ui.markdown.MarkdownTone
import io.github.mangi.eta.ui.markdown.RichReplySamples
import io.github.mangi.eta.ui.markdown.StreamingGfmParserSession
import io.github.mangi.eta.ui.markdown.rememberMarkdownStyle
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun RichReplySamplesScreen(onBack: () -> Unit) {
    val style = rememberMarkdownStyle(MarkdownTone.Answer)
    val document = remember(style.inline) {
        StreamingGfmParserSession().parse(RichReplySamples.markdown, isComplete = true, style = style.inline).document
    }
    val context = LocalContext.current.applicationContext
    val attachments by produceState<Map<String, Uri>?>(null, context) {
        value = withContext(Dispatchers.IO) {
            try { sampleImages(context) } catch (_: IOException) { emptyMap() }
            catch (_: IllegalArgumentException) { emptyMap() }
        }
    }
    var previewDraft by remember { mutableStateOf<String?>(null) }
    ScaffoldPage(title = stringResource(R.string.rich_reply_samples_title), onBack = onBack) {
        item("samples") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text(stringResource(R.string.rich_reply_samples_intro), style = MiuixTheme.textStyles.body2)
                if (attachments?.isEmpty() == true) Text(stringResource(R.string.rich_reply_samples_images_failed))
                if (attachments != null) {
                    CompositionLocalProvider(
                        LocalCompletedChatRichReply provides true,
                        LocalChatRichReplyDraft provides { previewDraft = it },
                    ) {
                        MarkdownGalleryDocChatHost(
                            conversationKey = "built-in-rich-reply-samples",
                            messageId = "demo",
                            selectedCandidate = 0,
                            trustedImageAttachments = attachments.orEmpty(),
                            persistDocDrafts = false,
                        ) { MarkdownContent(document, style) }
                    }
                }
                previewDraft?.let {
                    Text(stringResource(R.string.rich_reply_samples_draft), Modifier.padding(top = 16.dp))
                    SelectionContainer { Text(it) }
                }
            }
        }
    }
}

private fun sampleImages(context: Context): Map<String, Uri> = listOf("sample-a", "sample-b", "sample-c", "sample-d").associateWith { id ->
    val dir = File(context.cacheDir, "shared_images/rich-reply-samples-v1")
    if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw IOException("Sample cache directory unavailable")
    val file = File(dir, "$id.png")
    if (!file.isFile) {
        val temp = File.createTempFile("sample-", ".png", dir)
        try {
            context.assets.open("rich-reply-samples/$id.png").use { source -> temp.outputStream().use { source.copyTo(it) } }
            if (!temp.renameTo(file) && !file.isFile) throw IOException("Sample image cache unavailable")
        } finally { temp.delete() }
    }
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
}
