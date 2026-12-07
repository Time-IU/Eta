# eta-ui / eta-task core integration contract

This patch intentionally adds isolated protocol, state projection, Compose blocks, resources and tests only. The existing shared Markdown parser/model/renderer, capabilities registry, and `ChatMessageItem` are not changed. Until the host renderer adds routing, these blocks are not automatically displayed from chat fences.

## Fence payloads (version 1)

`eta-ui` accepts exactly one JSON object with `version: 1`, `title`, `submitLabel`, and 1–20 `fields`. Field types are `text`, `textarea`, `number`, `choice`, `segmented`, `select`, `boolean`, `switch`, `checkbox` (alias `checkbox_group`), and `slider`. Choice, segmented, select and checkbox require `options`. IDs are unique and stable. `required` defaults to `false` when omitted; an explicit value must be a JSON boolean. There are no action, endpoint, tool, or command fields. Unknown keys are rejected.

```eta-ui
{"version":1,"title":"Preferences","submitLabel":"Confirm","fields":[{"id":"nickname","label":"Nickname","type":"text","required":true},{"id":"mode","label":"Mode","type":"choice","required":true,"options":["Quiet","Full"]}]}
```

`eta-task` accepts `version`, `title`, and 1–32 task definitions (`id`, `title`, optional `detail`). Status and execution fields are rejected. Model-authored content only supplies the display plan; it is never evidence of progress.

```eta-task
{"version":1,"title":"Release checklist","tasks":[{"id":"tests","title":"Run tests"},{"id":"review","title":"Review changes"}]}
```

## Hookup points for the host renderer

1. After the Markdown parser produces a closed code block and exact fence info string, pass only the block body to `parseMarkdownForm` or `parseMarkdownTaskPlan`; invalid payloads should remain ordinary code blocks. Keep this routing in the parser/rendering integration patch, not in `ChatMessageItem` if a smaller Markdown-local hook is available.
2. Render a valid form with `MarkdownFormBlock(form, style)`. Its callback is invoked only by the visible explicit confirm gesture after validation. The host may place the returned values in a user-visible draft/message composer and require a separate user confirmation before sending. Never invoke a tool, setting mutation, or workflow from this callback or from rendering/parsing.
3. Render a task plan with `MarkdownTaskBlock(plan, trustedSnapshot, style)`. `trustedSnapshot` must come from an existing authenticated in-process task runtime or persisted task receipt adapter—not model text, chat history, or a synthetic UI default. Pass `null` until such a source exists; all tasks then show Pending. Filter task IDs against the plan; missing and foreign IDs do not imply completion. The block is display-only and does not start, retry, cancel, or mutate tasks.
4. For actual live updates, observe the authoritative existing runtime/persistence and recompose with a fresh snapshot. This isolated core deliberately adds no scheduler, polling worker, task persistence, or task creation path.

## Public-to-package API (internal Kotlin symbols)

- `parseMarkdownForm(String): MarkdownForm?`
- `MarkdownFormBlock(form, style, onConfirmed)`
- `parseMarkdownTaskPlan(String): MarkdownTaskPlan?`
- `MarkdownTaskBlock(plan, snapshot, style)`
- `TrustedMarkdownTaskSnapshot(source, receipts)`

No cross-module/public API was introduced. The host routing and trusted receipt adapter are intentionally left for the integrator because their existing ownership points live in shared files excluded from this patch.
