# eta-ui / eta-task host bridge

This patch wires the **host-owned** part only. It does not change `MarkdownContent.kt`, `MarkdownDocumentBuilder.kt`, `MarkdownModel.kt`, `RichReplyCapabilities.kt`, or `ChatMessageItem.kt`.

## Composer path

`AgentAppRoot` captures one `ChatDraftSession` and its conversation owner. `AgentHomeScreen` provides `LocalChatRichReplyDraft` only while the ordinary composer is valid (not message edit, branch, or drawer). A host fence dispatcher should call:

```kotlin
RenderChatMarkdownForm(form, style)
```

The existing `MarkdownFormBlock` invokes its callback only after the user presses the explicit confirm button. The bridge validates values, serializes only declared user values, and calls `AgentAppState.appendRichReplyDraft`. That method verifies conversation/session identity, loaded state, and ordinary-composer mode, then merges into the persisted draft and increments the existing input sync version. It does **not** call submit, queue, tool, approval, or workflow code. The user must press the normal Send control afterward.

## Exact main integration instruction (shared files intentionally untouched)

1. `MarkdownModel.kt`: add nullable `form: MarkdownForm? = null` and `taskPlan: MarkdownTaskPlan? = null` to the end of `MarkdownCode`.
2. `MarkdownDocumentBuilder.kt`, `codeFence`: add named arguments to `MarkdownCode(...)`:

   ```kotlin
   form = if (realCloser && language == "eta-ui") parseMarkdownForm(text) else null,
   taskPlan = if (realCloser && language == "eta-task") parseMarkdownTaskPlan(text) else null,
   ```

   Keep the existing `realCloser` test (`closer.endOffset <= originalSource.length`); do not use a streaming synthetic closer or the first word of the info string.
3. `ChatMessageItem.kt`, `AgentMessageBlock`, the `message.renderMarkdown` branch: immediately around the answer's `StaticMarkdown(...)` call (inside `CustomMessageSelection`), add `CompositionLocalProvider(LocalCompletedChatRichReply provides (!message.isStreaming && !assistantOverlay && !selectionMode))`. Import `io.github.mangi.eta.ui.markdown.LocalCompletedChatRichReply`. Do not provide this flag to `StreamingMarkdown`, reasoning, tools, or user messages.
4. `MarkdownContent.kt`, `MarkdownCodeBlock`, before `val chart = block.chart`, add:

   ```kotlin
   if (scope.searchHit == null && scope.highlight == null) {
       val form = block.form
       if (form != null && RenderChatMarkdownForm(form, scope.style)) return
       val plan = block.taskPlan
       if (plan != null && RenderChatMarkdownTaskPlan(plan, scope.style)) return
   }
   ```

   Keep the existing source fallback for search/speech anchoring, unavailable hosts, incomplete fences, and invalid JSON. Confirm copy/selection behaviour in the shared renderer's regression checks. Until these edits are applied, both fences remain ordinary code. If advertising formats in `RichReplyCapabilities`, describe `eta-ui` as add-to-draft only and `eta-task` as plan-only with no inferred progress. Do not announce either before routing lands.

## Authoritative task receipt path

`ChatTaskRunReceiptBridge.kt` is a display-only adapter. There is currently no app-owned fence-item-to-run association. `archiveConversationKey` can identify a conversation (and is shared across executions in DEDICATED mode); it does not identify which checklist item belongs to a run. The host may create a `ChatTaskRunBindings` record only when it has an actual task/run association, keyed by `(conversationId, assistantMessageId, fenceOffset)`, and map each declared plan task ID to the exact scheduled task ID and exact run ID. Then obtain rows from `ScheduledTaskRepository.observeRuns(taskId)` or `getRun(runId)` and call `projectScheduledMarkdownTaskReceipts(...)`.

Pass the result as `snapshot` to `RenderChatMarkdownTaskPlan`. Pass `null` when there is no exact authenticated association, no matching persisted receipt, duplicate run mapping, or a skipped/missing row. A model-authored `status`, chat text, generated task ID, `ScheduledTaskRunner.activeTaskIds`, or synthetic default is not an authoritative receipt. Each unmatched item remains Pending, and a fully unbound block is labeled plan-only; it must never be rendered as progress or completion.

No polling, scheduler start, retry, cancel, persistence mutation, or automatic send is in this bridge.
