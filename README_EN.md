# Eta · Time-IU Custom Fork

[简体中文](README.md) | **English**

This unofficial fork of [Mangi-11/Eta](https://github.com/Mangi-11/Eta) incorporates selected work from [Oo0520/Eta-por](https://github.com/Oo0520/Eta-por). It uses independent version numbers and is not endorsed by upstream.

[Download v4.2.5-rc.13 (pre-release)](https://github.com/Time-IU/Eta/releases/tag/v4.2.5-rc.13) · [Release source](https://github.com/Time-IU/Eta/tree/v4.2.5-rc.13) · [Third-party notices](THIRD_PARTY.md)

## Compared with upstream Eta v4.0.0

The comparison baseline is [Mangi-11/Eta v4.0.0](https://github.com/Mangi-11/Eta/tree/v4.0.0) (`26e98351`). These highlights reflect fork changes, Eta-por integrations, and some later upstream work; they are not an exhaustive diff or a claim of original authorship.

| Area | Key differences in the fork |
| --- | --- |
| Rich chat replies | Native line, bar, and donut charts; offline Mermaid previews and fullscreen viewing; image grids; forms that fill the draft; editable documents with Markdown export; and enhanced syntax highlighting. See Rich Reply Samples in Settings. Forms do not send automatically, and plan cards are not execution receipts. |
| Image cache | Remote images still require a tap on first load. Successfully loaded images are cached locally and can be shown without a new request after switching chats, scrolling back, or restarting while the cache is intact. Proxy settings are unchanged. |
| Chat UI and context | COUI / Miuix customization, per-conversation drafts, gesture conflict handling for horizontally scrollable chat content, and refinements to context preparation and usage indicators. |
| Local speech | Multi-engine offline recognition and model download, import, and management. Model weights are not bundled with the APK. |
| Background canvas and tools | Changes to canvas handoff and how approval decisions are shown. Decision cards stay in the message stream; delivery is not shown as confirmed without a receipt. Tool management shows the current device's tools. |
| On-device builds | Import and verify Android build components in the Linux environment, with official Gradle download and Android SDK setup guidance. GitHub credential sync reports PRoot and chroot separately. |

**Verification**: Android 14 or later. This candidate passed a local offline Release build, 11 targeted regression tests, and APK signature verification. An in-place device upgrade and offline chat-switching test have not been performed on rc.13. GitHub Actions was not used to build it.

> The material below documents the historical 3.4.4 fork; it is not device validation of rc.13.

## Device Screenshots (`3.4.4+local.horizontal-regions`)

All screenshots below were captured directly from an installed **`3.4.4+local.horizontal-regions`** build. System status bars were cropped out and every image was inspected to ensure zero personal chats, API keys, credentials, or private identifiers remain.

| Chat Home & Task Tool Profiles | COUI Gestures & Unified Background Canvas |
| :---: | :---: |
| ![Device screenshot: clean chat view, tool-profile toggles, split status row, and task profile sheet](docs/custom/images/real-chat-and-profiles.png) | ![Device screenshot: COUI gesture sensitivity/3-20% commit distance sliders and unified background canvas settings](docs/custom/images/real-appearance-and-canvas.png) |

| Local Offline Speech (8 Models & Safe Management) | Dual-Tab Tool Access & 23-Trigger Automation |
| :---: | :---: |
| ![Device screenshot: local offline ASR, SenseVoice Q8_0 recommendation, download/import/delete weights, and pause auto-send](docs/custom/images/real-local-speech.png) | ![Device screenshot: tool availability/model scope dual tabs and 23-trigger automation screen](docs/custom/images/real-tools-automation.png) |

<details>
<summary>Settings-page long screenshot (click to expand)</summary>

<a href="docs/custom/images/real-settings-long.png"><img src="docs/custom/images/real-settings-long.png" alt="Eta device settings long screenshot: model providers, prompts and extensions, tools, vendor assistant takeover, general settings, permissions, background canvas, statistics and storage, and notifications and display" width="420"></a>

Click the image to view its original resolution.

</details>

---

## Comparison Against Upstream Eta v3.4.4

Comparison baseline: upstream [Mangi-11/Eta v3.4.4](https://github.com/Mangi-11/Eta/releases) (`83a25e71`) → current build **`3.4.4+local.horizontal-regions`** (`1612bc17`). This summary covers original customizations in this fork, capabilities integrated from [Oo0520/Eta-por](https://github.com/Oo0520/Eta-por), and selected upstream post-3.4.4 fixes/features merged prior to upstream v4.0.0.

### 1. UI & Interaction Architecture

- **Full-Hierarchy COUI Unification & Lossless Theme Switching**: Unified multi-level settings, editors, and 23 dialog hosts under native COUI styling/materials while retaining Miuix; grouped Root & system enhancements under Tools; restored monochrome default setting icons in Miuix mode.
- **Liquid Glass & Composer Refinement**: Added a Liquid Glass preview toggle for the composer bar and popups; unified panel surfaces; removed circular icon outlines on chat top-bar actions and removed the redundant top-right AI workspace shortcut icon & nav-bar gesture tutorials (workspace files remain accessible from the overflow menu).
- **Split Composer Status Row**: Left side displays non-clickable context usage (`used/limit`) and cache hit rate; right side displays full, clickable `MCP` and `Skills` indicators without ellipsis truncation.
- **Unified Message Action Menu & In-Place Sentence Selection**: Shared compact long-press menu for both user and assistant messages (Copy, Select Text, Read Aloud, Share, Delete, Quote & Follow Up, Save to Memory, Save as Skill, Continue in New Chat, Edit/Regenerate); double-tapping message text initiates in-place sentence selection with a streamlined `Copy / Read Aloud / Quote / Done` toolbar.
- **Clean Quoting, Reviewed Saves & Persistent Drafts**: Quotes use clean Markdown `>` blocks while preserving existing input drafts without auto-sending; manual Memory/Skill saves present an editable preview and read-back verification; composer drafts and edit states persist across drawer/settings navigation and chat switching until explicitly sent or cleared.
- **Overflow-Safe Model Picker**: Automatically switches to a searchable, wrapping bottom-sheet picker when long model names or large font scaling would clip in native menus.
- **Merged Conversation Search/Navigation & Categories**: Combined conversation navigation with full-history paginated text search (match counter, highlighted preview, jump to original message); added conversation categories, multi-select categorization, and pinning in the drawer; integrated native LaTeX rendering via RaTeX.

### 2. Gesture Isolation & Precision Controls

- **Chat-Wide Horizontal Scroll Region Isolation (`ChatHorizontalScrollRegion`)**: Unified pointer-retention across Markdown tables, non-wrapping code blocks, wide math formulas/fallbacks, tool command cards, horizontal image strips/action rows, attachment bars, status rows, quote-search inputs, HTML/WebView, and COUI tab viewports. Gestures starting inside these regions stay locked to the horizontal content—even when hitting edges, reversing direction, or dragging out—without accidentally opening the conversation drawer.
- **Exposed Gesture Sliders**: Added sliders in Appearance settings for drawer edge width, swipe sensitivity, and drawer commit distance (`3%–20%`) with threshold-crossing haptic feedback; removed the accidental left-swipe shortcut to AI Workspace.

### 3. Token-Saving Profiles, Models & Runtime Controls

- **Opt-In Task Tool Profiles**: Choose `All Tools`, `Code Troubleshooting`, or `Phone Operations` from the top bar (stored per provider/model), narrowing local tools for the next run without altering granted permissions or provider configurations.
- **Bounded Previews & On-Demand Older History**: Task profiles send labeled bounded previews for large terminal/log/search outputs with run-scoped pagination without re-running commands; non-chat profiles load up to the latest 16 messages by default while older turns remain accessible on demand via keyword or paged history lookup.
- **Google Cloud Vertex AI & Gemini Enhancements**: Native Vertex AI integration with streaming tool-call routing fixes; added Gemini `xhigh` reasoning level, Neon & Hydrogen presets, and a global default reasoning depth setting.
- **Workflow & Tool Governance**: In-run Steer message injection in main chat to preserve tool batches and prompt cache prefixes; dual-tab Tool Management (`Availability` / `Model Scope`) with per-category batch toggles; raised MCP tool discovery limit with truncation notices; 23-trigger Automation rules (including persistent-memory updates and task completion/failure, not RAM-pressure events); unified usage diagnostics; selective user-extension backup and a pure-JVM `skill-policy` module split.

### 4. Local Offline Speech & Read-Aloud

- **Single Local Offline ASR Entry with 8 Models**: Supports Qwen3-ASR-0.6B (Q4_K_M / Q5_K_M GGUF), SenseVoiceSmall (F16 / Q8_0 / Q4_K_M GGUF & INT8 ONNX), and Vosk Chinese models (`vosk-model-small-cn-0.22` & `vosk-model-cn-0.22` via `vosk-android 0.3.75` + `JNA 5.18.1`).
- **Recommendation & Safe Weight Deletion**: `SenseVoice Q8_0` is the sole recommended default (existing valid selections are preserved). Weights are never bundled in the APK—users download or import original archives with per-file SHA-256 verification and ~120s idle cache release, without silent cloud fallback. Installed weights can be safely deleted (`SecureDirectoryStream` + `NOFOLLOW_LINKS` + lock checks) while keeping engines and user archives intact.
- **Press-and-Hold Voice Input & Unified Energy VAD**: Supports hold-to-talk with release-to-send; unifies capture-side adaptive energy VAD pause-to-send across local, streaming, and file modes while preserving manual/hold semantics.
- **System TTS & Offline Playback Controls**: Narrow locale normalization for Oplus anomalies (`zho-CHN`, `eng-USA`), strict offline voice filtering, centered TTS setup controls, and pause/resume/seek/selected-text playback for message read-aloud.

### 5. Unified Background Canvas, Vendor Entry & Reliability

- **Unified Background Canvas**: Merged LingScreen and Virtual Screen into one engine/settings surface with centered Hook sync status, flicker-free toggles, screen-off execution controls, fallback approval, and conflict handling.
- **Authenticated Vendor Assistant Bridge**: Retained and hardened Breeno / XiaoAi conversation takeover with per-request verification of caller UID, Android user, pre-installed package, certificate lineage, and atomic cancellation gates while keeping `AgentRuntimeService` non-exported and same-UID isolated.
- **System Integration & Power-Key Fixes**: Added standard `RoleManager` digital assistant setup and status reporting, fixed HyperOS repeated power-key wake animations, and added a "Keep screen on while running" toggle.
- **Execution Notification Isolation & Task Wake Lock**: Moved standard notifications to a bounded coalescing worker queue (~200ms progress coalescing, deterministic cancel order) and added renewing partial CPU wake locks (`120s` acquire / `~60s` renew / immediate release on finish) for active agent runs and explicit background tasks.

### 6. Build Optimization & Key Bug Fixes

- **R8 Release Shrinking & Streaming Cadence**: Reduced the signed Release APK from ~59.7 MB (debug) to **28.1 MB** via R8 and resource shrinking while preserving all `arm64-v8a` native libraries and keeping `TarUtils`/Commons IO protected against ART soft-verification failures; coalesced streaming Markdown render-target parsing at a 48 / 80 / 120 ms cadence.
- **Notable Fixes**: Fixed `LazyColumn` duplicate-key crashes in asynchronous conversation search/jump-to-source; preserved valid context compaction summaries on edit/regenerate/branching; fixed multi-turn reasoning time overwrites, UTF-8 chunked read cursor advancement, collapsible expansion scroll conflict, enabling reasoning when default-off, `waitForText` fallback, accessibility `%1$d%%。` format crash, and global overlay drag-height/shadow overflow.
- **Synced Upstream Removals**: Removed Kimi Code / Kimi Web integration and legacy Gemini systemization modules in line with upstream (standard Kimi API and Gemini/Vertex routing remain intact).

---

## Download, Installation & Verification Limits

- **Release**: [`v3.4.4-por-horizontal-regions`](https://github.com/Time-IU/Eta/releases/tag/v3.4.4-por-horizontal-regions) (`Eta-v3.4.4-horizontal-regions.apk`)
- **Corresponding Full Source**: Use the [matching version tag](https://github.com/Time-IU/Eta/tree/v3.4.4-por-horizontal-regions) or the source archive attached to that release. This page describes that build; it does not imply that all application code has been merged into `main`.
- **Version / Package**: `3.4.4+local.horizontal-regions` / `io.github.mangi.eta` (Android 13+, ARM64)
- **Size / SHA-256**: `28,152,665` bytes / `cc14aded170ee6fa047ad47c3e6a72602baad6389ee79ba735feecc2f2b625df`
- **Custom Certificate SHA-256**: `a40da80a59d170caa950cf15c18c454d47a39b26989d8b640ecd745ba71bf5dc`

> **Before Installing**: This build uses a custom signing key different from official upstream releases. Back up your data inside the app before upgrading, and do not uninstall your daily driver build just to bypass signature mismatches.

- **Verification Scope**: Offline Release build, V3 signature verification, 429 non-signature payload equality check, ZIP integrity, strict ART verification (`exit 0`), 6 wake-lock pure-JVM tests, 6 targeted Gradle unit tests, and 8 horizontal-region/execution-safety contract checks passed (18 legacy navigation checks show the exact same 6 failures / 2 errors as baseline `0d734ad6`). Automated checks do not substitute for full multi-device, dual-theme, WebView edge-drag, multi-touch, or live microphone/Hook acceptance, and no measured token-savings or FPS percentages are claimed.

---

## Licensing, Attribution & Community Rules

1. **Primary License (GPL-3.0)**: Preserves upstream [Mangi-11/Eta](https://github.com/Mangi-11/Eta) commit history, copyright notices, and root [GNU GPL-3.0](LICENSE).
2. **Mixed-Source & Noncommercial Notices**: Integrates portions of [Oo0520/Eta-por](https://github.com/Oo0520/Eta-por), whose `PolyForm Noncommercial License 1.0.0` and `Required Notice: Copyright © 2026 蛮吉 (Mangi-11).` are preserved intact in [`docs/custom/source-licenses/Eta-por-LICENSE.txt`](docs/custom/source-licenses/Eta-por-LICENSE.txt). The root GPL-3.0 text does not override separate third-party or noncommercial terms; **public source upload does not constitute completed mixed-license legal clearance**, and commercial redistribution is prohibited.
3. **Third-Party Libraries & Models**: `transcribe.cpp / ggml` (MIT), `sherpa-onnx` (Apache-2.0), `ONNX Runtime` (MIT), `vosk-android` (Apache-2.0), `JNA` (Apache-2.0 OR LGPL-2.1-or-later), `COUI`, `AndroidLiquidGlass`, `RaTeX` (MIT), `Qwen3-ASR` (Apache-2.0), and `SenseVoiceSmall` (FunASR Model Open Source License v1.1) remain under their own licenses. See [`THIRD_PARTY.md`](THIRD_PARTY.md) and [`docs/THIRD_PARTY_NOTICES.md`](docs/THIRD_PARTY_NOTICES.md).
4. **Privacy & Publication Scope**: The source archive for the version above is packaged from its source-file inventory. Signing private keys, API/OAuth credentials, personal chat logs, recordings, and offline model weights are not intended publication content. This statement is not a comprehensive sensitive-data audit of all Git history or older release archives.
5. **Issue Reporting**: Please report fork-specific issues to [Time-IU/Eta Issues](https://github.com/Time-IU/Eta/issues) rather than upstream.
