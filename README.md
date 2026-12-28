# Eta Flow

**简体中文** · [English](README_EN.md)

<img src="app/src/main/assets/branding/Eta-Flow.svg" width="112" alt="Flow icon">

**让对话、语音与手机操作自然衔接的 Android 助手。**

Eta Flow 是 [Mangi-11/Eta](https://github.com/Mangi-11/Eta) 的非官方定制分支。更名是为了让安装包、发布记录和反馈入口与上游 Eta 清楚区分，并不意味着上游更名或为本分支背书。感谢 Eta 的作者和贡献者，以及 [Oo0520/Eta-por](https://github.com/Oo0520/Eta-por) 提供的部分实现。

[下载 v4.2.5-rc.47（预发行版）](https://github.com/Time-IU/Eta/releases/tag/v4.2.5-rc.47) · [功能演示](docs/ETA_FLOW_DEMOS.md) · [构建说明](BUILD.md) · [第三方声明](THIRD_PARTY.md)

## 品牌与图标

| Flow · 默认 | Orbit · 可选 | Spark · 可选 |
| :---: | :---: | :---: |
| <img src="app/src/main/assets/branding/Eta-Flow.svg" width="84" alt="Flow icon"> | <img src="app/src/main/assets/branding/Eta-Orbit.svg" width="84" alt="Orbit icon"> | <img src="app/src/main/assets/branding/Eta-Spark.svg" width="84" alt="Spark icon"> |
| 蓝色主标识，呼应从对话到操作的连贯体验。 | 紫色备选，让桌面入口有另一种辨识度。 | 暖色备选，适合明亮的桌面配色。 |

三套方案对应同一个应用，不是独立版本或功能档位。在「设置 → 外观 → 桌面图标」中选择，应用自身的通知图形会随之切换。上图使用 SVG 原稿，桌面裁切以启动器为准。

## 相比上游 Eta v4.0.0

以 [Mangi-11/Eta v4.0.0](https://github.com/Mangi-11/Eta/tree/v4.0.0) (`26e98351`) 为对照，选取截至 rc.47 的代表性变化。差异包含本分支修改、Eta-por 整合和部分后续上游改动，不是完整清单，也不把继承的能力算作原创。

| 领域 | 新增与优化 | 演示 |
| --- | --- | --- |
| 富回复 | 原生图表、Mermaid、SVG 及交互卡片；全局浮窗可内联预览已完成回复中的 SVG 和 Mermaid。 | [查看示例](docs/ETA_FLOW_DEMOS.md#rich-replies) |
| 本机语音 | 可编辑唤醒词、多模板声纹及测试诊断；默认「你好，埃塔」，播报设置分别适配 COUI 和 MIUIX。 | [查看示例](docs/ETA_FLOW_DEMOS.md#voice) |
| 外观与会话 | 可切换桌面图标、独立的首页顶栏标题玻璃、按会话保存的工具档。 | [查看示例](docs/ETA_FLOW_DEMOS.md#appearance) |
| 协作与上下文 | 按会话启用协作，主助手保留原授权并汇总成员结果；近期上下文按模型预算保留完整轮次。 | [查看示例](docs/ETA_FLOW_DEMOS.md#collaboration) |
| 后台操作 | 改进后台屏、小窗预览与接管交互，区分尚未确认与实际完成。 | [查看示例](docs/ETA_FLOW_DEMOS.md#background) |
| 诊断与备份 | 崩溃记录默认 3 份，可选 1、3、5、10；自动备份仅生成轻量 JSON。 | [查看示例](docs/ETA_FLOW_DEMOS.md#maintenance) |

> **发布与验证范围**：最低 Android 14。签名 APK 来自本地工作区，并非从 GitHub 发布标签重建；页面自动生成的源码归档不等同于 APK 构建源码。语音设置与唤醒词专项通过，两项较广泛的界面测试未通过；双主题排版、唤醒及浮窗自动发送仍需真机验收。

## 你可以直接对 Eta 说

- **电源键看屏问答与当前页代办** — *长按电源键直接针对当前屏幕提问，或让 Eta 原地帮你填表单信息、写外卖好评并提交等。*
- **真机玩机与模块制作** — *“检查我这台手机当前的系统环境和配置，帮我写一个 Magisk 模块，打包好直接刷入。”*
- **手机疑难杂症与排错分析** — *遇到异常耗电、通知不响、权限冲突或 App 闪退等手机疑难杂症，直接让 Eta 查系统状态、抓最近的 logcat 日志或分析安装包，快速定位并处理。*
- **手机上自由 Vibe Coding** — *随时随地在完整 Linux 环境与 Android 自身 Root Shell 里写代码、建项目、拉仓库、跑测试，或在触控 PTY 终端里直接运行 Claude Code、Codex；开发 Android 应用或系统模块时，还能直接查看真机状态、系统底层并反编译系统组件，贴着真实环境开发调试。*
- **打通小布记忆与个人数据** — *“翻一下我小布记忆里一键闪记或收藏的小红书攻略、抖音视频摘要、账单和机票订单，整理成下周出行计划写进日历，再定好出发当天的闹钟。”*
- **后台静默跨应用办事** — *在新装或不常用的 App 里省去翻菜单的麻烦——例如“去机票软件里帮我找到换座位并选个靠窗位置，我在看视频别打扰我，到确认页再交给我”。*
- **定时值守与多路调研** — *“每天早上 8 点整理昨天的通知和今日日程，有重要变化再提醒我；或者同时开几个 Subagent 并行调研资料。”*
- **情感陪伴与角色互动** — *创建专属角色或导入酒馆（SillyTavern）角色卡，在世界书与独立剧情记忆中日常陪伴；结合手机里全方位的个人上下文，角色更懂你的日常，也能直接帮你查日程、定闹钟、操作手机。*

## 界面预览

以下是项目已有的能力截图，不是 rc.47 真机验收截图。

| 原生电源键全局唤醒 | 后台虚拟屏运行 | 虚拟屏实时预览与接管 |
| :---: | :---: | :---: |
| ![原生电源键全局唤醒](docs/Screenshots/assistant_wake.jpg) | ![后台虚拟屏运行](docs/Screenshots/virtual_display_capsule.jpg) | ![虚拟屏实时预览与接管](docs/Screenshots/virtual_display_preview.jpg) |

| 全方位个人上下文 | 手机端 Vibe Coding | 触控 PTY 终端 |
| :---: | :---: | :---: |
| ![全方位个人上下文](docs/Screenshots/personal_context.jpg) | ![手机端 Vibe Coding](docs/Screenshots/vibe_coding.jpg) | ![触控 PTY 终端](docs/Screenshots/terminal_tui.jpg) |

| 设置 | 接管小布（历史演示） | 角色与情感陪伴 |
| :---: | :---: | :---: |
| ![设置](docs/Screenshots/settings.jpg) | ![接管小布（历史演示）](docs/Screenshots/chat_breeno_analysis.jpg) | ![角色与情感陪伴](docs/Screenshots/characters.jpg) |

## 核心能力

### 系统级助手与个人生态

- **全方位个人上下文**：按需检索通知历史、日历、位置、短信验证码、通话与通讯录、相册（文字 OCR 与画面搜图）、录音、剪贴板、健康汇总与聊天图片；ColorOS 上更直接打通**小布记忆**与 **ColorOS 聚合搜索服务（DMP）**，将平时一键闪记或收藏的小红书 / 抖音 / B站图文与视频摘要、随口记灵感、记忆合集、账单、行程、外卖快递、便签、录音摘要及收藏地点，全部开放给你自选的大模型调用。
- **系统与一方原生操作**：直接调用 Android 与一方应用原生接口读写日历、管理闹钟与计时器、操作便签，并控制亮度、音量、勿扰、手电筒、Wi-Fi、蓝牙、热点、NFC、应用冻结等系统能力。
- **原生数字助理与系统入口**：设为系统默认数字助理即可长按电源键带屏直唤（早期曾通过 Xposed 接管小布与超级小爱，现已演进为原生方案）；支持 Android 16+ 实时活动（Live Updates / 流体云 / 超级岛）、聊天长按语音输入（千问 / 豆包 / MiMo / DeepSeek）与多引擎播报；适配 ROM 支持长按电源键路由（唤起 Eta、Gemini 或系统默认助手，并自动校正默认助理）与解锁 Google 一圈即搜（手势条长按 / 双指识屏）。
- **GUI 与后台虚拟屏**：结合无障碍与原图视觉跨应用操作；支持主屏原地接管，具备 Root 或 LSPosed 时跨应用任务默认在后台受信任虚拟屏静默运行，顶部胶囊内置实时微缩预览与随时接管，到达收银台或二维码页时一键移交主屏。

### 自主编排与移动工具箱

- **并发 Subagent**：在独立上下文中同时运行多个子任务（内置 `explore`、`coder`、`plan` 及自定义模板），可单独配置轻量副模型并在聊天中实时查看步骤。
- **定时任务**：支持单次、周期与 Cron 后台自动运行，支持仅在有变化时提醒或静默归档，对话中即可让 Eta 创建与管理。
- **移动端终端、Linux 与 Vibe Coding**：具备与桌面端 Coding Agent 同样完整的读写文件、代码编辑、搜索与命令执行能力，搭配 Alpine / Debian 完整 Linux 环境（免 Root PRoot / Root chroot），可在手机上自由写代码、做项目；同时提供为移动触控设备独立重新设计实现的 PTY 控制台，可直接运行 Claude Code、Codex 等 TUI，并支持后台常驻任务与文件管理。
- **网页浏览与 AI 生图**：提供网页搜索与可随时接管的内置浏览器；原生接入 Gemini、OpenAI、xAI、豆包、通义千问、硅基流动六大渠道文生图与图生图，聊天内直接出图并归档画廊。

### 模型、扩展与交互体验

- **模型生态**：支持 OpenAI（Chat Completions / Responses）、Anthropic、Gemini（含 Google Cloud Vertex AI）协议；内置 12 家主流服务商，支持自定义服务、`models.dev` 目录导入及 **Codex（ChatGPT）/ Grok 订阅登录**。
- **情感陪伴与酒馆生态**：支持创建角色并兼容酒馆（SillyTavern）生态，支持 PNG / JSON 角色卡导入导出、用户人设、内嵌世界书、独立剧情记忆与回复原位编辑重生成；角色会话同样可结合手机个人上下文并调用工具，兼顾情感陪伴与实际办事。
- **记忆与扩展**：支持 `MEMORY.md` 长期记忆、GitHub / ZIP 安装 Skills 与 Streamable HTTP MCP 远程工具。
- **日常体验**：支持运行中排队与实时插话（Steer）、对话分支、原生 LaTeX 数学公式渲染、基于 **Miuix** 的原生质感界面与简/繁/英三语界面。

## Eta 的定位

目前的手机端 AI 工具大致走向两个方向：

- **手机厂商预装的系统助手**拥有电源键入口、一方接口与私有数据生态，但模型和扩展能力相对封闭，通常绑定自家模型与预设场景。
- **常见第三方移动 Agent**在模型自由度、Linux 沙盒、Skills 与标准系统权限上已经很成熟，但大多停留在通用接口与独立 App 形态，较少深入 Android 系统底层、厂商 ROM 生态与系统级入口。

**Eta 试图把这两边打通**：一方面保留自由模型与完整 Agent 能力（并发 Subagent、定时任务、触控 PTY 终端与 Linux、AI 生图、Skills、MCP 与酒馆陪伴）；另一方面围绕 Android 系统服务、一方应用与厂商 ROM 做深度适配，将原生数字助理入口、后台受信任虚拟屏、全方位个人上下文与 Root 级真机控制真正接进同一个 Runtime。

> 想了解项目背后的思考、手机 AI 生态边界与长期愿景，欢迎阅读：[《为什么做 Eta》](docs/WHY_ETA.md)。

## 权限与设备支持

- **普通设备（免 Root）**：完整对话与模型、情感陪伴与酒馆角色卡、AI 生图、Subagent、定时任务、记忆 / Skills / MCP、网页与浏览器、普通终端与 PRoot Linux、日历 / 通知 / 位置 / 应用使用统计、主屏 GUI Agent、Eta 原生数字助理。
- **Root 设备**：后台虚拟屏、系统开关与一方应用原生操作（闹钟管理 / 便签等）、应用管理、深层个人上下文（短信 / 通话 / 相册搜图 / 健康 / 聊天图片等）、Root Shell & chroot。
- **LSPosed + 适配 ROM**：后台虚拟屏、ColorOS / HyperOS 电源键路由（唤起 Eta 或 Gemini）、小布记忆直连查询、解锁 Google 一圈即搜（手势条长按 / 双指识屏）。

完整权限与机型说明见 [设备支持与权限边界](docs/ROOTLESS_SUPPORT.md)。

## 快速开始

1. 从[定制版 Releases](https://github.com/Time-IU/Eta/releases) 下载安装 APK，在「模型提供商」配置 API Key（或登录 Codex / Grok 订阅）并添加模型。
2. 打开「权限健康」页面按需授予系统与工具权限，并在系统中为 Eta 开启自启动与后台锁定。
3. （可选）进入「Linux 工具环境」安装发行版与常用工具。
4. （可选，Root / LSPosed 设备）授予 Eta Root 权限，并在 LSPosed 管理器中激活 Eta 模块、勾选对应作用域后重启手机。

> **隐私提示**：任务所需的上下文、图片与工具结果会发送至你配置的模型服务；敏感工具与 MCP 的原始结果不会写入本地聊天记录，可导出对话；自动备份使用轻量 JSON，不提供全量 ZIP 还原。

## 更多文档

- [为什么做 Eta](docs/WHY_ETA.md)：项目初衷、手机 AI 生态观察与 Agentic OS 展望
- [设备支持与权限边界](docs/ROOTLESS_SUPPORT.md)：免 Root / Root / LSPosed 能力范围与后台说明
- [技术实现](docs/TECHNICAL.md)：设备工具、个人数据检索、浏览器、终端与系统集成
- [Agent Runtime](docs/AGENT_RUNTIME.md)：Agent Loop、Provider、Steer、文件工具与断线恢复
- [语音配置](docs/VOICE.md)：在线语音识别与语音播报配置
- [角色功能](docs/CHARACTERS.md)：酒馆角色卡兼容、世界书与独立记忆
- [HyperOS 系统入口](docs/HYPEROS_SYSTEM_ENTRY.md)：HyperOS 电源键与一圈即搜适配说明
- [终端原生组件](docs/TERMINAL_NATIVE.md)：PTY 与 PRoot 原生组件构建方式

## 关于 PR 与贡献

Eta Flow 特有的问题请到[本分支 Issues](https://github.com/Time-IU/Eta/issues)反馈，并附上版本、设备及复现步骤。确认是上游 Eta 的问题后，再到[上游 Issues](https://github.com/Mangi-11/Eta/issues)反馈。

## Star History

<p align="center">
  <a href="https://www.star-history.com/#Mangi-11/Eta&Date">
    <picture>
      <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=Mangi-11/Eta&type=Date&theme=dark">
      <img src="https://api.star-history.com/svg?repos=Mangi-11/Eta&type=Date" alt="Eta Star History" width="800">
    </picture>
  </a>
</p>

## 参考与致谢

- [Pi Coding Agent](https://github.com/earendil-works/pi)：Eta Agent Runtime 的核心参考，包括 Agent Loop、Tool Calling、steering 与 transcript 状态管理。
- [OmniBot](https://github.com/omnimind-ai/OmniBot)：Android AI Agent 方向的参考项目。
- [libxposed API](https://github.com/libxposed/api)：现代 Xposed API。
- [Miuix](https://github.com/compose-miuix-ui/miuix)：UI 组件库。

## 许可证

Copyright © 2026 [蛮吉 (Mangi-11)](https://github.com/Mangi-11)

本项目基于 GPL-3.0 开源，详情请参阅 [LICENSE](LICENSE)。

<sub>社区：<a href="https://linux.do">LINUX DO</a></sub>

## 定制基线：v3.4.4 Release 性能／精简测试版（历史记录）

以下数字与验证结果仅适用于此前的非官方 COUI 统一版预览，不适用于当前合并。该预览保留现有功能与外观，将APK从59.7MB缩至28.1MB（约52.9%），并减少流式Markdown的重复完整解析。这里的Release是构建类型，发布仍为测试版。

[重点更新／验证边界](docs/publication-perf-compact/release-notes.md) · [构建](BUILD.md) · [第三方来源](THIRD_PARTY.md)

- 保留COUI多级页面、弹层、液态玻璃输入栏、MIUIX与已有配置。
- 采用R8代码优化／资源裁剪，不删语音引擎或功能；同步IO锁验证修复只限制三个类的优化。
- JNI／命令入口及独立链接探针、签名、ART严格校验通过，不等同Hook激活或所有页面已实机验收。
- 没有未经实测的CPU／FPS改善保证；升级前备份，签名不同于官方，不自动安装。

基础能力来自Mangi-11/Eta，整合来源包括Oo0520/Eta-por；保留GPL、PolyForm与第三方适用材料，本次公开上传不等于混合来源许可审核完成或上游背书。原始完整构建输入归档、校验和和R8映射见Release附件。
