package io.github.mangi.eta.ui.markdown

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Text

/** Read-only projection. No controls here can create, start, retry, or mutate a task. */
@Composable
internal fun MarkdownTaskBlock(
    plan: MarkdownTaskPlan,
    snapshot: TrustedMarkdownTaskSnapshot?,
    style: MarkdownStyle,
) {
    val statuses = authoritativeTaskStatuses(plan, snapshot)
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(plan.title, style = style.body, color = style.strongColor, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.semantics { heading() })
        plan.tasks.forEach { task ->
            val status = statuses.getValue(task.id)
            Column(Modifier.fillMaxWidth().padding(start = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.Top,
                ) {
                    Text(status.glyph, style = style.body, color = style.strongColor)
                    Text(task.title, modifier = Modifier.weight(1f), style = style.body, color = style.textColor)
                    Text(stringResource(status.label), style = style.table, color = style.secondaryColor, textAlign = TextAlign.End,
                        maxLines = 1)
                }
                task.detail?.let { Text(it, style = style.table, color = style.secondaryColor,
                    modifier = Modifier.padding(start = 26.dp)) }
            }
        }
    }
}

private val MarkdownTaskStatus.glyph: String get() = when (this) {
    MarkdownTaskStatus.Pending -> "○"
    MarkdownTaskStatus.Running -> "◷"
    MarkdownTaskStatus.Succeeded -> "✓"
    MarkdownTaskStatus.Failed -> "!"
    MarkdownTaskStatus.Cancelled -> "–"
}

private val MarkdownTaskStatus.label: Int get() = when (this) {
    MarkdownTaskStatus.Pending -> R.string.markdown_task_pending
    MarkdownTaskStatus.Running -> R.string.markdown_task_running
    MarkdownTaskStatus.Succeeded -> R.string.markdown_task_done
    MarkdownTaskStatus.Failed -> R.string.markdown_task_failed
    MarkdownTaskStatus.Cancelled -> R.string.markdown_task_cancelled
}
