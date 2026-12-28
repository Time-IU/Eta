# Eta Flow 功能演示 / Feature Demos

[简体中文 README](../README.md) · [English README](../README_EN.md)

以下以 Eta v4.0.0 为对照，演示 Eta Flow 截至 rc.47 的代表性新增与优化。流程和示例数据用于说明交互，不是测试结果；历史截图另有标注。  
These examples illustrate selected changes through rc.47 relative to Eta v4.0.0. Workflows and sample data are illustrative; older screenshots are labeled separately.

<a name="rich-replies"></a>
## 富回复 / Rich replies

GitHub 把 `eta-chart`、`svg` 和 `eta-choice` 当作代码展示；在 Eta Flow 中，把完整围栏放在一条已完成的助手回复里，才会显示原生预览或控件。全局浮窗也可内联预览已完成回复中的 SVG 与 Mermaid。  
GitHub displays Eta-specific fences as code. In Eta Flow, include the complete fence in a finished assistant reply to see the native preview or control. Completed overlay replies also support inline SVG and Mermaid previews.

**原生图表 / Native chart**

```eta-chart
{"version":1,"type":"line","title":"示例数据 / Sample data","unit":"ms","labels":["A","B","C"],"values":[120,145,132]}
```

**Mermaid 流程 / Mermaid flow**

```mermaid
flowchart LR
    A[提出问题 / Ask] --> B[生成回复 / Reply]
    B --> C[展开预览 / Preview]
```

**SVG 矢量图 / SVG preview**

```svg
<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 160 72">
  <rect x="8" y="8" width="144" height="56" rx="16" fill="#EAF2FF"/>
  <path d="M29 46 C48 46 52 26 72 26 S98 46 130 30" fill="none" stroke="#2563EB" stroke-width="6" stroke-linecap="round"/>
</svg>
```

**选择卡 / Choice card**

```eta-choice
{"version":1,"title":"如何继续？ / What next?","options":["先看摘要 / Show a summary","展开步骤 / Show the steps"]}
```

点选只填入输入框草稿，不会发送消息或执行操作。表单同样需要用户自行发送；计划卡不代表任务已执行。  
Selecting an option only fills the draft. Forms also require an explicit send, and a plan card is not an execution receipt.

<a name="voice"></a>
## 本机语音 / Local speech

| 场景 / Scenario | 可体验的交互 / What to try |
| --- | --- |
| 自定义唤醒词 / Wake phrase | 默认「你好，埃塔」。在设置中试填「你好，Eta」：`Eta` 按「埃塔」处理。自定义词仍须通过发音校验。 / The default is 你好，埃塔. Try 你好，Eta; the English spelling is read as 埃塔. Custom phrases still undergo pronunciation validation. |
| 声纹和测试识别 / Speaker matching and recognition test | 录入多份模板，可调整严格度并查看诊断。设置中的「测试识别」说完后手动停止；它与浮窗录音是两条流程。 / Enroll multiple templates, adjust matching strictness, and inspect diagnostics. Stop the settings recognition test manually; overlay recording is a separate flow. |
| 全局浮窗与播报 / Overlay and playback | 浮窗尝试在说完后自动停录、识别并发送，仍保留手动入口；播报设置跟随 COUI 或 MIUIX。两种主题的真机排版和浮窗自动发送仍待验收。 / The overlay attempts to stop, recognize, and send after a pause, with manual fallback. TTS settings follow COUI or MIUIX. Layout and overlay auto-send still need device verification. |

<a name="appearance"></a>
## 外观与会话 / Appearance and chat

| 试试看 / Try this | 预期变化 / Expected behavior |
| --- | --- |
| 在「设置 → 外观 → 桌面图标」选择 Orbit 或 Spark。 / Select Orbit or Spark under Settings → Appearance → Home screen icon. | 仍是同一个应用；桌面入口和应用自己的通知图形跟随所选方案。 / Same app, with a matching launcher icon and app notification glyph. |
| 只开启「首页顶栏标题玻璃」，不启用「主页液态玻璃」。 / Enable title-bar glass without enabling home-page liquid glass. | COUI 与 MIUIX 的首页顶栏均可单独使用一体式玻璃效果。 / Both themes can show a unified glass title bar independently. |
| 将会话 A 的工具档切为「聊天」，再打开会话 B。 / Switch chat A to Chat mode and open chat B. | B 保持自己的工具档，不跟随 A 变化。 / Chat B keeps its own tool profile. |

<a name="collaboration"></a>
## 协作与上下文 / Collaboration and context

上游已有并行 Subagent；这里展示的是**按会话启用的协作模式**。默认开发小组由架构师、开发、测试和代码审查组成，主助手不计入这四名成员。主助手保留自身授权，按需委派，统一汇总；成员失败并不阻止主助手继续。  
Upstream already supports parallel Subagents. This example shows **per-chat collaboration**. The default development team consists of Architecture, Development, Testing, and Code Review. The main assistant retains its own permissions, delegates as needed, and consolidates results even if a member fails.

```mermaid
flowchart LR
    A[用户请求 / Request] --> B[主助手 / Main assistant]
    B --> C[按需委派 / Optional delegation]
    C --> D[返回角色结果 / Member results]
    D --> E[主助手汇总 / Consolidated reply]
    B -->|无需委派 / No delegation| E
```

较长会话会在模型预算内优先保留较新的完整轮次，不拆开工具调用和结果；模型窗口大，不代表每次都发送全部历史。参见[协作模式说明](CONVERSATION_COLLABORATION.md)。  
For long chats, recent complete turns are prioritized within the model budget. Tool calls stay with their results; a larger window does not mean all history is sent on every turn.

<a name="background"></a>
## 后台操作 / Background operation

后台虚拟屏和接管能力已经存在于 v4.0.0。Eta Flow 的变化重点是小窗收起、接管及结果确认，而不是新增后台屏本身。  
The virtual display and takeover already existed in v4.0.0. Eta Flow refines preview visibility, takeover, and outcome reporting rather than introducing the background display itself.

1. 在后台屏打开目标应用，用操作小窗查看进度。 / Run the app on the background display and inspect progress in the viewer.
2. 到达需要本人确认的页面，例如付款确认页，把画面交回主屏。 / Hand the screen back when user confirmation is needed, such as at checkout.
3. 小窗默认可在操作结束后自动收起，不等于销毁后台会话；结果未确认时不要把请求已发出当作完成。 / The viewer can hide after the operation without ending the background session. A dispatched action is not a confirmed result.

![后台屏预览与接管（历史截图） / Background preview and takeover (historical screenshot)](Screenshots/virtual_display_preview.jpg)

*项目已有截图，用来识别后台屏界面，不是 rc.47 新界面或验收截图。 / Existing project screenshot for orientation, not rc.47 validation.*

<a name="maintenance"></a>
## 诊断与备份 / Diagnostics and backups

| 场景 / Scenario | Eta Flow 的处理 / Eta Flow behavior |
| --- | --- |
| 查看崩溃记录 / Inspect crash history | 默认最多保留 3 份，可选 1、3、5 或 10；仍有 7 天时限。手动调低上限需要确认，再清理最旧记录。 / Defaults to 3 records, with 1, 3, 5, or 10 available and a seven-day limit. Lowering the cap asks for confirmation before pruning the oldest records. |
| 自动备份 / Automatic backup | 仅生成轻量 JSON，不再生成全量 ZIP，也不提供旧 ZIP 导入或全量还原入口；已有 ZIP 不会因此被删除。 / Automatic backups use lightweight JSON. Full ZIP backup and legacy ZIP import or restore are not offered; existing ZIP files are not deleted. |
