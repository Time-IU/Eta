# eta-gallery / eta-doc v1 integration contract

The renderers are standalone; see [chat hookup and source audit](eta-gallery-doc-chat-hookup.md) for the adapter and persistence behavior. The existing shared markdown parser/model/content/capability files were not changed by this implementation.

## Gallery

Fence body is strict JSON, UTF-8 <= 16 KiB, no unknown or duplicate keys:

```json
{"version":1,"items":[{"kind":"attachment","id":"attachment_key","alt":"caption"},{"kind":"https","url":"https://images.example.org/photo.jpg","alt":"remote"}]}
```

1–12 entries; each entry has exactly `kind`, one of `id` / `url`, and `alt`. Attachment keys must match `[A-Za-z0-9_-]{1,96}` and are resolved only by the application-supplied trusted map; the payload never provides a content/file URI. HTTPS URLs require host, no userinfo or explicit port. No load occurs on composition; each remote item has its own explicit Load action, no redirects, image MIME and 8 MiB response cap. An already loaded item exposes SAF Save and Android Share.

## Document

Fence body is strict JSON, <=128 KiB, exact keys and numeric version:

```json
{"version":1,"title":"Report","content":"# Report\n\nMarkdown body"}
```

Title <=120 chars; content <=96 KiB. Editing reports a canonical JSON payload through `onEdited`; preview uses the existing GFM streaming parser/renderer. Export is an explicit SAF `CreateDocument(text/markdown)` action and writes Markdown content.

## Handoff signatures

```kotlin
parseMarkdownGallery(source: String): MarkdownGallery?
MarkdownGalleryContent(source: String, trustedAttachments: Map<String, Uri> = emptyMap())
MarkdownGalleryBlock(source: String, trustedAttachments: Map<String, Uri> = emptyMap(), modifier: Modifier = Modifier)
parseMarkdownDoc(source: String): MarkdownDoc?
encodeMarkdownDoc(title: String, content: String): String
MarkdownDocContent(source: String, onEdited: (String) -> Unit = {})
MarkdownDocBlock(source: String, onEdited: (String) -> Unit = {}, modifier: Modifier = Modifier)
```

A dispatcher can call the `*Block` entry points with raw fence body as `source`. In the common block converter, add dedicated block variants or a source-backed representation, then dispatch to these composables; ensure only attachment IDs originating in trusted message attachment metadata are passed in `trustedAttachments`. Do not make attachment decoding/network calls from parsing or composition. Update `RichReplyCapabilities` prompting / fence registry only in the integrator's separately approved common-file pass.
