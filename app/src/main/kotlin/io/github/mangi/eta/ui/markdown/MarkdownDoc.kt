package io.github.mangi.eta.ui.markdown

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Reader and editor share a local copy; only an explicit save writes it, never to message history. */
@Composable
internal fun MarkdownDocCard(
    original: MarkdownDoc,
    draftKey: String? = null,
    modifier: Modifier = Modifier,
    onEdited: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val notifyEdited by rememberUpdatedState(onEdited)
    val store = remember(context, draftKey) { draftKey?.let { MarkdownDocDraftStore(context, it) } }
    var reader by remember(store, original) { mutableStateOf(original) }
    var edit by remember(store, original) { mutableStateOf<MarkdownDoc?>(null) }
    var ready by remember(store, original) { mutableStateOf(store == null) }
    var saving by remember(store, original) { mutableStateOf(false) }
    var previewing by remember(store, original) { mutableStateOf(false) }
    var status by remember(store, original) { mutableStateOf<Int?>(null) }
    var exportContent by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(store, original) {
        if (store != null) {
            val result = withContext(Dispatchers.IO) { runCatching { store.read() } }
            result.getOrNull()?.let { reader = it }
            if (result.isFailure) status = R.string.markdown_doc_storage_failed
            ready = true
        }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        val snapshot = exportContent
        exportContent = null
        if (uri != null && snapshot == null) status = R.string.markdown_doc_export_failed
        if (uri != null && snapshot != null) scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    requireNotNull(context.contentResolver.openOutputStream(uri))
                        .bufferedWriter(Charsets.UTF_8).use { it.write(snapshot) }
                }
            }
            if (result.isFailure) status = R.string.markdown_doc_export_failed
        }
    }

    fun export(doc: MarkdownDoc) {
        exportContent = doc.content
        val stem = doc.title.map { if (it in "/\\:") '_' else it }.joinToString("")
            .trim().ifBlank { "document" }
        if (runCatching { exporter.launch("$stem.md") }.isFailure) {
            exportContent = null
            status = R.string.markdown_doc_export_failed
        }
    }

    val draft = edit
    MarkdownRichReplyCard(
        title = if (draft == null) reader.title else stringResource(R.string.markdown_rich_doc_edit),
        modifier = modifier,
        label = stringResource(R.string.markdown_rich_doc),
    ) {
        if (draft == null) {
            MarkdownRichReplyActions {
                MarkdownRichReplyAction(stringResource(R.string.markdown_rich_doc_edit), enabled = ready) {
                    edit = reader
                    previewing = false
                    status = null
                }
                MarkdownRichReplyAction(
                    stringResource(R.string.markdown_doc_export), enabled = ready && exportContent == null,
                ) {
                    export(reader)
                }
            }
        } else {
            val canonical = remember(draft) { canonicalMarkdownDocEdit(draft.title, draft.content) }
            if (!previewing) {
                MarkdownDocEditFields(draft, enabled = !saving, onChange = { edited ->
                    edit = edited
                    status = null
                })
            }
            if (canonical == null) DocStatus(R.string.markdown_doc_edit_invalid)
            MarkdownRichReplyActions {
                MarkdownRichReplyAction(
                    label = stringResource(if (store == null) R.string.markdown_rich_doc_apply else R.string.markdown_doc_save),
                    enabled = !saving && canonical != null,
                ) {
                    val snapshot = canonical ?: return@MarkdownRichReplyAction
                    if (store == null) {
                        reader = draft
                        edit = null
                        notifyEdited(snapshot)
                    } else {
                        saving = true
                        status = null
                        scope.launch {
                            val result = withContext(Dispatchers.IO) { runCatching { store.write(snapshot) } }
                            saving = false
                            if (result.isSuccess) {
                                reader = draft
                                edit = null
                                status = R.string.markdown_doc_saved
                                notifyEdited(snapshot)
                            } else status = R.string.markdown_doc_storage_failed
                        }
                    }
                }
                MarkdownRichReplyAction(
                    label = stringResource(if (previewing) R.string.markdown_doc_hide_preview else R.string.markdown_doc_preview),
                    enabled = !saving,
                ) { previewing = !previewing }
                MarkdownRichReplyAction(
                    stringResource(R.string.markdown_doc_export), enabled = !saving && exportContent == null,
                ) { export(draft) }
                MarkdownRichReplyAction(stringResource(R.string.markdown_rich_doc_cancel), enabled = !saving) {
                    edit = null
                    status = null
                }
            }
        }
        val feedback = when {
            !ready -> R.string.markdown_rich_doc_loading
            saving -> R.string.markdown_rich_doc_saving
            else -> status
        }
        feedback?.let { DocStatus(it) }
        if (draft == null && ready) MarkdownDocReadBody(reader.content)
        else if (draft != null && previewing) MarkdownDocReadBody(draft.content)
    }
}

@Composable
private fun DocStatus(message: Int) {
    Text(
        text = stringResource(message),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        style = MiuixTheme.textStyles.body2,
    )
}

@Composable
private fun MarkdownDocEditFields(doc: MarkdownDoc, enabled: Boolean, onChange: (MarkdownDoc) -> Unit) {
    val colors = MiuixTheme.colorScheme
    val style = rememberMarkdownStyle(MarkdownTone.Answer)
    val shape = RoundedCornerShape(10.dp)
    val field = Modifier.fillMaxWidth().background(colors.surface, shape)
        .border(1.dp, style.subtleBorderColor, shape)
    val titleLabel = stringResource(R.string.markdown_rich_doc_title)
    val bodyLabel = stringResource(R.string.markdown_rich_doc_source)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(titleLabel, color = colors.onSurface, style = MiuixTheme.textStyles.body2)
        BasicTextField(
            value = doc.title, enabled = enabled, singleLine = true, textStyle = style.body,
            cursorBrush = SolidColor(colors.primary),
            onValueChange = { value ->
                if (value.length <= 120 && value.none { it.isISOControl() }) onChange(doc.copy(title = value))
            },
            modifier = field.semantics { contentDescription = titleLabel }.padding(10.dp),
        )
        Text(bodyLabel, color = colors.onSurface, style = MiuixTheme.textStyles.body2)
        BasicTextField(
            value = doc.content, enabled = enabled, textStyle = style.code,
            cursorBrush = SolidColor(colors.primary),
            onValueChange = { value ->
                if (value.length <= markdownDocMaxContentChars && '\u0000' !in value) onChange(doc.copy(content = value))
            },
            modifier = field.heightIn(min = 120.dp, max = 360.dp)
                .semantics { contentDescription = bodyLabel }.padding(10.dp),
        )
    }
}

@Composable
private fun MarkdownDocReadBody(content: String) {
    if (content.isBlank()) {
        DocStatus(R.string.markdown_rich_doc_empty)
        return
    }
    val style = rememberMarkdownStyle(MarkdownTone.Answer)
    // New body/theme starts with a fresh state so a previous parse cannot flash after saving.
    key(content, style.inline) {
        val document by produceState<MarkdownDocument?>(null) {
            value = withContext(Dispatchers.Default) {
                val parsed = StreamingGfmParserSession().parse(content, isComplete = true, style = style.inline).document
                MarkdownDocument(parsed.blocks.map(::plainDocBlock), parsed.revealKeys, parsed.inlineStyle)
            }
        }
        val parsed = document
        if (parsed == null) DocStatus(R.string.markdown_rich_doc_rendering)
        else WithoutMarkdownGalleryDocChat { MarkdownContent(document = parsed, style = style) }
    }
}

// Keep Markdown structure and source runs; reconstruct code blocks without ANY rich dispatch metadata.
private fun plainDocBlock(block: MarkdownBlock): MarkdownBlock = when (block) {
    is MarkdownCode -> MarkdownCode(block.offset, null, block.text, sourceRuns = block.sourceRuns)
    is MarkdownList -> block.copy(items = block.items.map { it.copy(blocks = it.blocks.map(::plainDocBlock)) })
    is MarkdownQuote -> block.copy(blocks = block.blocks.map(::plainDocBlock))
    is MarkdownAlert -> block.copy(blocks = block.blocks.map(::plainDocBlock))
    else -> block
}
