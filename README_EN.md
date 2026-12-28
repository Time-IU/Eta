# Eta Flow

[简体中文](README.md) · **English**

<img src="app/src/main/assets/branding/Eta-Flow.svg" width="112" alt="Flow icon">

**An Android assistant that brings conversation, voice, and device actions together.**

Eta Flow is an unofficial fork of [Mangi-11/Eta](https://github.com/Mangi-11/Eta). The new name distinguishes this fork’s app, releases, and support channel from upstream Eta. It does not signal an upstream rename or endorsement. Thanks to the Eta contributors and to [Oo0520/Eta-por](https://github.com/Oo0520/Eta-por), whose work is incorporated in part.

[v4.2.5-rc.47 (pre-release)](https://github.com/Time-IU/Eta/releases/tag/v4.2.5-rc.47) · [Feature demos](docs/ETA_FLOW_DEMOS.md) · [Build guide](BUILD.md) · [Third-party notices](THIRD_PARTY.md)

## Brand and icons

| Flow · default | Orbit · optional | Spark · optional |
| :---: | :---: | :---: |
| <img src="app/src/main/assets/branding/Eta-Flow.svg" width="84" alt="Flow icon"> | <img src="app/src/main/assets/branding/Eta-Orbit.svg" width="84" alt="Orbit icon"> | <img src="app/src/main/assets/branding/Eta-Spark.svg" width="84" alt="Spark icon"> |
| Blue primary mark, reflecting the move from conversation to action. | Purple alternative for a distinctive shortcut. | Warm alternative for a brighter home screen. |

Three designs, one app: these are not separate versions or feature tiers. Choose one under **Settings → Appearance → Home screen icon**. The app’s own notification glyph follows the selection. The images show the original SVG artwork; launcher masking may differ.

## Compared with upstream Eta v4.0.0

The comparison uses [Mangi-11/Eta v4.0.0](https://github.com/Mangi-11/Eta/tree/v4.0.0) (`26e98351`) and covers highlights through rc.47. Changes come from this fork, selected Eta-por integrations, and later upstream work. This is not an exhaustive diff or an authorship claim.

| Area | What changed | Demo |
| --- | --- | --- |
| Rich replies | Native charts, Mermaid, SVG and interactive cards; completed overlay replies can preview SVG and Mermaid inline. | [Example](docs/ETA_FLOW_DEMOS.md#rich-replies) |
| Local speech | Editable wake phrases, multi-template speaker matching and test diagnostics; default phrase: 你好，埃塔. TTS settings follow COUI or MIUIX. | [Example](docs/ETA_FLOW_DEMOS.md#voice) |
| Appearance and chat | Switchable icons, an independent glass title bar, and per-chat tool profiles. | [Example](docs/ETA_FLOW_DEMOS.md#appearance) |
| Collaboration and context | Per-chat collaboration with permissions retained by the main assistant; context is packed in complete turns within the model budget. | [Example](docs/ETA_FLOW_DEMOS.md#collaboration) |
| Background operation | Refined background preview and takeover, distinguishing unconfirmed actions from completed ones. | [Example](docs/ETA_FLOW_DEMOS.md#background) |
| Diagnostics and backups | Crash retention defaults to three, with options for 1, 3, 5, or 10. Automatic backups use lightweight JSON. | [Example](docs/ETA_FLOW_DEMOS.md#maintenance) |

> **Release scope:** Android 14 or newer. The signed APK was built from a local working tree, not the GitHub tag; the generated source archives are not the APK build inputs. Targeted speech and wake-word tests passed; two broader UI tests did not pass. Theme layout, wake recognition, and overlay auto-send still need on-device verification.

## What You Can Ask Eta

- **Power-button screen Q&A & in-place actions** — *Long-press the power button to ask directly about what's on screen, or have Eta fill out forms, write and submit delivery reviews, and handle other tasks right in the current app.*
- **On-device Android tinkering & Magisk modules** — *"Inspect my phone's current system properties and config files, write a Magisk module tailored to this device, package it, and flash it directly."*
- **Device troubleshooting & live debugging** — *Hit a weird phone issue like battery drain, missing notifications, permission conflicts, or an app crash? Have Eta inspect system state, pull recent logcat logs, or analyze the APK to pinpoint and resolve it.*
- **Vibe Coding right on your phone** — *Write code, build projects, clone repos, and run tests anywhere using a full Linux environment and Android's own root shell, or run Claude Code and Codex in the touch PTY terminal; when building Android apps or system modules, the agent can inspect live device state, system internals, and even decompile system components right on the device.*
- **Tap into Xiaobu Memory & personal data** — *"Pull my saved Xiaohongshu guides, Douyin video summaries, bills, and flight orders from Xiaobu Memory, build next week's itinerary into my calendar, and set an alarm for departure morning."*
- **Run cross-app tasks quietly in the background** — *Skip hunting through menus in unfamiliar or rarely used apps—for example, "Open my airline app, find seat selection, and pick a window seat while I keep watching my video; hand it over at the confirmation screen."*
- **Scheduled briefings & parallel research** — *"Every morning at 8 AM, compile yesterday's notifications and today's schedule and alert me on changes—or spin up multiple Subagents to research in parallel."*
- **Emotional companionship & character roleplay** — *Create your own character or import SillyTavern cards with worldbooks and isolated story memory; backed by your phone's personal context, your companion understands your daily life and can check your schedule, set alarms, or operate apps directly.*

## See It in Action

Existing project screenshots, not rc.47 device acceptance results.

| Native Power-Button Wake | Background Virtual Display | Live Virtual Display Preview & Takeover |
| :---: | :---: | :---: |
| ![Native Power-Button Wake](docs/Screenshots/assistant_wake.jpg) | ![Background Virtual Display](docs/Screenshots/virtual_display_capsule.jpg) | ![Live Virtual Display Preview & Takeover](docs/Screenshots/virtual_display_preview.jpg) |

| Comprehensive Personal Context | Mobile Vibe Coding | Touch PTY Terminal |
| :---: | :---: | :---: |
| ![Comprehensive Personal Context](docs/Screenshots/personal_context.jpg) | ![Mobile Vibe Coding](docs/Screenshots/vibe_coding.jpg) | ![Touch PTY Terminal](docs/Screenshots/terminal_tui.jpg) |

| Settings | Breeno Takeover (Legacy) | Characters & Companionship |
| :---: | :---: | :---: |
| ![Settings](docs/Screenshots/settings.jpg) | ![Breeno Takeover (Legacy)](docs/Screenshots/chat_breeno_analysis.jpg) | ![Characters & Companionship](docs/Screenshots/characters.jpg) |

## Core Capabilities

### System-Level Assistant & Personal Context

- **Comprehensive Personal Context**: Retrieves notification history, calendar, location, SMS & OTPs, contacts, call logs, photos (OCR text & visual search), recordings, clipboard, health summaries, and chat images. On ColorOS, Eta also connects directly to **Xiaobu Memory** and **ColorOS Aggregated Search Service (DMP)**—opening up your saved Xiaohongshu / Douyin / Bilibili posts and video summaries, voice notes, memory collections, bills, itineraries, delivery orders, notes, recording summaries, and saved places to any model you choose.
- **Native System & 1st-Party Actions**: Calls Android and first-party app APIs directly to manage calendars, alarms, timers, system notes, and device controls (brightness, volume, DND, flashlight, Wi-Fi, Bluetooth, hotspot, NFC, app freezing, etc.).
- **Native Digital Assistant & Entry Points**: Set Eta as Android's default digital assistant for power-button wake with screen context (succeeding earlier Xposed hooks for Breeno and Super XiaoAI); supports Android 16+ Live Updates / Fluid Cloud / Super Island, hold-to-talk ASR (Qwen / Doubao / MiMo / DeepSeek), and multi-engine TTS; compatible ROMs add power-button routing (Eta, Gemini, or OEM default, with automatic default-assistant syncing) and Google Circle to Search (handle long press / two-finger press).
- **GUI & Background Virtual Display**: Combines accessibility and lossless screenshots for cross-app control; operates in place on the main screen, or defaults to a silent trusted background virtual display with Root or LSPosed, with a live miniature preview in the top capsule for instant takeover or one-tap handoff to the main screen.

### Autonomous Orchestration & Mobile Toolbox

- **Parallel Subagents**: Runs multiple isolated Subagents concurrently (built-in `explore`, `coder`, `plan`, plus custom templates), with optional lighter Secondary Model selection and live step inspection in chat.
- **Scheduled Tasks**: Supports one-time, recurring, and Cron background execution with change-only alerts or silent archiving—creatable and manageable directly in conversation.
- **Mobile Terminal, Linux & Vibe Coding**: Delivers full desktop-grade Coding Agent capabilities—file editing, search, and shell execution—backed by a complete Alpine / Debian Linux environment (rootless PRoot or root chroot) so you can write code and build projects freely on your phone; also includes a PTY console independently redesigned and built for mobile touch devices that runs TUIs such as Claude Code and Codex, alongside background daemons and file management.
- **Web Browser & AI Image Generation**: Web search plus a takeover-ready built-in browser; native text-to-image and image editing across 6 providers (Gemini, OpenAI, xAI, Doubao, Qwen, SiliconFlow) with chat cards and a gallery.

### Models, Extensions & Daily UX

- **Model Ecosystem**: Supports OpenAI (Chat Completions / Responses), Anthropic, and Gemini (including Google Cloud Vertex AI) protocols; includes 12 built-in providers, custom endpoints, `models.dev` catalog import, and **Codex (ChatGPT) / Grok subscription sign-in**.
- **Emotional Companionship & Tavern Ecosystem**: Create custom characters and stay compatible with the SillyTavern ecosystem—supporting PNG / JSON character card import & export, user personas, embedded worldbooks, isolated story memory, and in-place editing/regeneration—while still accessing your phone's personal context and tools.
- **Memory & Extensions**: Local `MEMORY.md` long-term memory, Skills from GitHub or ZIP, and remote Streamable HTTP MCP tools.
- **Native Polish**: Mid-run queuing and steering, conversation branching, native LaTeX math rendering, a native **Miuix** UI, and English / Simplified / Traditional Chinese localization.

## Where Eta Fits

Most mobile AI tools today fall into two camps:

- **Built-in OEM assistants** have native power-button entry points, first-party APIs, and private on-device data, but remain closed—locked to vendor models and predefined workflows.
- **Third-party mobile agents** already do well with BYOK models, Linux sandboxes, Skills, and standard OS permissions, yet most remain standalone apps built on generic interfaces—rarely reaching deep into Android internals, OEM ecosystems, or system-level entry points.

**Eta aims to bridge both worlds**: pairing open model choice and full autonomous agent capabilities (parallel Subagents, scheduled tasks, a touch PTY terminal & Linux, AI image generation, Skills, MCP, and Tavern character companionship) with deep Android and ROM integration—bringing a native digital assistant entry point, trusted background virtual display, comprehensive personal context, and root-level device control into one runtime.

> Read the full story behind Eta, mobile AI ecosystem boundaries, and our long-term vision in **[Why I Built Eta](docs/WHY_ETA_EN.md)**.

## Permissions & Device Support

- **Standard Device (No Root)**: Full chat & models, emotional companionship & Tavern character cards, AI image gen, Subagents, scheduled tasks, memory / Skills / MCP, web & browser, standard terminal & PRoot Linux, calendar / notifications / location / app usage, main-screen GUI, and Eta native digital assistant.
- **Rooted Device**: Background virtual display, system controls & native 1st-party actions (alarm management / notes), app management, deep personal context (SMS / calls / photo content search / health / chat images), and root shell & chroot.
- **LSPosed + Compatible ROM**: Background virtual display, ColorOS / HyperOS power-button routing (Eta or Gemini), direct Xiaobu Memory access, and Google Circle to Search (handle long press / two-finger press).

See [Device Support & Permissions](docs/ROOTLESS_SUPPORT.md) for full details.

## Getting Started

1. Download and install the APK from [fork Releases](https://github.com/Time-IU/Eta/releases), then open **Model providers** to configure an API key (or sign in with Codex / Grok) and add a model.
2. Open **Permissions** to grant the permissions you need, and enable autostart and lock Eta in Recents in your system settings.
3. *(Optional)* Open **Linux tool environment** to install a Linux distribution and common tools.
4. *(Optional, for Root / LSPosed devices)* Grant Root access to Eta, activate the Eta module in LSPosed Manager, select the required scopes, and reboot your device.

> **Privacy note**: Task context, images, and tool outputs are sent to your configured model provider. Raw results from sensitive and MCP tools are excluded from local chat history. Conversations support Markdown export; automatic backups use lightweight JSON, without full ZIP restore.

## Documentation

*(Implementation docs below are in Chinese unless noted otherwise.)*

- [Why I Built Eta](docs/WHY_ETA_EN.md) — Motivation, mobile AI ecosystem observations, and Agentic OS vision *(English)*
- [Device Support & Permissions](docs/ROOTLESS_SUPPORT.md) — Rootless / Root / LSPosed scope and background limits
- [Technical Implementation](docs/TECHNICAL.md) — Device tools, personal data retrieval, browser, terminal, and system integration
- [Agent Runtime](docs/AGENT_RUNTIME.md) — Agent loop, providers, steering, file tools, and recovery
- [Voice Setup](docs/VOICE.md) — Online speech recognition and synthesis configuration
- [Characters](docs/CHARACTERS.md) — Tavern card compatibility, worldbooks, and story memory
- [HyperOS System Entry](docs/HYPEROS_SYSTEM_ENTRY.md) — Power-button routing and Circle to Search on HyperOS
- [Native Terminal Components](docs/TERMINAL_NATIVE.md) — Building bundled PTY and PRoot components

## Pull Requests and Contributing

For Eta Flow issues, use the [fork issue tracker](https://github.com/Time-IU/Eta/issues) and include your device, version, and steps to reproduce. Use [upstream Issues](https://github.com/Mangi-11/Eta/issues) for issues verified in upstream Eta.

## Star History

<p align="center">
  <a href="https://www.star-history.com/#Mangi-11/Eta&amp;Date">
    <picture>
      <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=Mangi-11/Eta&amp;type=Date&amp;theme=dark">
      <img src="https://api.star-history.com/svg?repos=Mangi-11/Eta&amp;type=Date" alt="Eta Star History" width="800">
    </picture>
  </a>
</p>

## References and Acknowledgements

- [Pi Coding Agent](https://github.com/earendil-works/pi): the main reference for Eta's agent runtime, including the agent loop, tool calling, steering, and transcript state management.
- [OmniBot](https://github.com/omnimind-ai/OmniBot): a reference project for AI agents on Android.
- [libxposed API](https://github.com/libxposed/api): the modern Xposed API.
- [Miuix](https://github.com/compose-miuix-ui/miuix): UI component library.

## License

Copyright © 2026 [蛮吉 (Mangi-11)](https://github.com/Mangi-11)

This project is open source under GPL-3.0; see [LICENSE](LICENSE) for details.

<sub>Community: <a href="https://linux.do">LINUX DO</a></sub>

## Custom baseline: v3.4.4 Performance / Compact Preview (historical)

These figures and results describe the earlier unofficial COUI-based v3.4.4 preview, not this merge. The signed APK is reduced from 59.7 MB to 28.1 MB (52.9%) using R8/resource shrinking without removing speech engines, features or UI styles. Streaming Markdown render-target parsing is coalesced at a bounded cadence; network, persisted messages and final text are unchanged.

[Changes and verification limits](docs/publication-perf-compact/release-notes.md) · [Build](BUILD.md) · [Third-party notices](THIRD_PARTY.md)

Release denotes the build type, not complete device acceptance. No measured CPU/FPS improvement is claimed. Existing custom signing certificate retained; back up before upgrading. Preserves Mangi-11/Eta, Oo0520/Eta-por and third-party source/license notices. Public upload does not establish that combined-source licensing review is complete. No private CI history or signing keys are included.
