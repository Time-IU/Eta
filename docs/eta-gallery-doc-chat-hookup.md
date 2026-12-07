# eta-gallery / eta-doc chat hookup (isolated adapter)

This branch adds only adapter/protocol/editor files. It intentionally does not modify `MarkdownContent.kt`, `MarkdownDocumentBuilder.kt`, `MarkdownModel.kt`, `RichReplyCapabilities.kt`, or `ChatMessageItem.kt`.

## Minimal common-file hookup (owner/integrator applies)

1. Add `val hasRealCloser: Boolean = false` at the end of `MarkdownCode` in `MarkdownModel.kt`; pass `hasRealCloser = realCloser` in `MarkdownDocumentBuilder.codeFence` (the same `realCloser` used for chart/Mermaid). Do not set it for indented code. Reuse the equivalent field if the parallel integration adds one.
2. At the start of `MarkdownContent.kt`'s `MarkdownCodeBlock`, call `if (RenderMarkdownGalleryDocChatFence(block, block.hasRealCloser)) return`. The adapter returns false for invalid, unclosed, inactive, and unrelated fences. If chat find/speech needs to reveal the matching source, bypass the adapter when the block's `sourceRuns.projectSearchRange(...)` reports a match, preserving ordinary code source and its bindings.
3. At `AgentChatBody.kt`'s timeline `ChatMessageItem(...)` call, thread the existing `conversationKey` into a new default-null parameter on `ChatMessageItem`; forward it only in the real `AgentMessageUi` arm to `AgentMessageBlock`. In its `message.renderMarkdown` branch, inside `CustomMessageSelection`, wrap **only** the existing `StaticMarkdown` invocation in the host below when `revealComplete && !message.isStreaming && !assistantOverlay && !selectionMode && !conversationKey.isNullOrBlank()` (or reuse an equivalent completed-answer guard from the parallel pass). User/system/work-process/streaming preview remain untouched; no need to wrap non-answer rows in a reset.

```kotlin
MarkdownGalleryDocChatHost(
    conversationKey = conversationKey,
    messageId = message.id,
    selectedCandidate = message.selectedCandidate,
    // Keep the default emptyMap() until the runtime supplies authenticated, scoped metadata.
) { /* existing StaticMarkdown call, including parsed/highlight/searchHit */ }
```

`AgentMessageUi` does not currently expose a per-answer attachment ID → image URI mapping. `UserMessageUi.images` are user-row previews/data URLs, not assistant attachment metadata. `ToolActivityMessageUi.command` is a transport field; do not trust its raw `filePath` as gallery authority, and do not resolve arbitrary IDs by querying the global `GeneratedImageStore.findById`. A future bridge may project runtime-recorded, same-answer image IDs (verified against the store and current run/conversation ownership) to FileProvider `content://` URIs. Do not use the fence, source URLs, path links, arbitrary restored payload metadata, or other conversations as the lookup source. Keep the `attachment` variant unavailable and its prompt unadvertised until that bridge exists; an unknown ID never starts a read or a network call. Advertise gallery HTTPS/doc in `RichReplyCapabilities` only after the common hookup and verification.

The host must receive a stable conversation key and message ID. The editor draft key hashes conversation, message, candidate, fence offset and original body; explicit **Save local copy** persists to `noBackupFilesDir/eta-doc-drafts-v1` via `AtomicFile`, and are never written to chat history or sent to the agent. Unsaved edits are ephemeral. Saved copies are neither backed up nor exported with the conversation; they are not pruned automatically on message deletion. The editor's `onEdited` callback is a canonical payload callback for the owner only; do not treat it as a send/edit-message action.

## Source/attachment audit

- Gallery attachment payloads contain only IDs matching `[A-Za-z0-9_-]{1,96}`.
- The adapter filters supplied attachment maps again and accepts only `content://` URIs with an authority.
- HTTPS gallery entries require an HTTPS URI with a host, no userinfo, explicit port, fragment, or trailing-dot host. Loading is explicit; the dedicated client disables redirects and proxies, rejects nonpublic DNS results, and limits encoded bytes and decoded dimensions. Save/share use SAF/FileProvider (`shared_images/markdown_gallery`).
- `eta-doc` preview strips executable gallery/doc fence semantics before feeding the existing GFM renderer. Export is an explicit `CreateDocument(text/markdown)` action.

Owner verification: try a real, synthetic, and missing closer; verify a user/system or nested doc fence stays raw; click Load for a public image and confirm there are no requests until clicked; test unresolved IDs and private DNS; save a doc and reopen the same answer after scroll/restart, then switch conversation/candidate and verify isolation; verify export contains Markdown, not JSON. No device operation or full APK build was run.
