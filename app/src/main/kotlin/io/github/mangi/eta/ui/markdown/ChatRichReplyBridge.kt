package io.github.mangi.eta.ui.markdown

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import top.yukonga.miuix.kmp.basic.Text

/** Ordinary composer only. No send, queue, approval, or tool callbacks in this host. */
internal val LocalChatRichReplyDraft = staticCompositionLocalOf<((String) -> Unit)?> { null }

/** Set only around the completed assistant answer body, never around an entire timeline row. */
internal val LocalCompletedChatRichReply = staticCompositionLocalOf { false }

/** Returns false so the dispatcher can retain the ordinary, copyable code fence. */
@Composable
internal fun RenderChatMarkdownForm(form: MarkdownForm, style: MarkdownStyle): Boolean {
    if (!LocalCompletedChatRichReply.current) return false
    val onDraft = LocalChatRichReplyDraft.current ?: return false
    val label = stringResource(R.string.chat_rich_reply_add_to_draft)
    MarkdownFormBlock(form.copy(submitLabel = label), style) { values ->
        formatConfirmedMarkdownForm(form, values)?.let(onDraft)
    }
    return true
}

@Composable
internal fun RenderChatMarkdownTaskPlan(
    plan: MarkdownTaskPlan,
    style: MarkdownStyle,
    snapshot: TrustedMarkdownTaskSnapshot? = null,
): Boolean {
    if (!LocalCompletedChatRichReply.current) return false
    Column {
        if (snapshot == null) {
            Text(stringResource(R.string.chat_rich_reply_task_plan_only), style = style.table, color = style.secondaryColor)
        }
        MarkdownTaskBlock(plan, snapshot, style)
    }
    return true
}
