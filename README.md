＃Releases更新
＃Eta 4.1.0 — Time-IU 定制版
这是 Time-IU/Eta 的独立正式版，不是 Mangi-11/Eta 官方发布。定制版按自身功能和兼容性变化编号，不跟随上游版本号或发版日期。

上游基线与提交号
上游仓库：Mangi-11/Eta
上游版本基线：v4.0.0，标签提交 26e98351cefaf1151b7cca649b2b04f0c860ec27
实际整合的上游快照：33be0314b1cbbfdc93504b26425d48f937b9db80（在 v4.0.0 标签之后）
延续的定制版基线：v3.4.4-por-conversation-cleanup，提交 15ced0cb32d39a199727b9b54bddf0834d5fffbf

# Eta · Time-IU 定制版（3.4.4+local.horizontal-regions）

基于上游 [Mangi-11/Eta](https://github.com/Mangi-11/Eta) 官方 **v3.4.4**（提交 [`83a25e71`](https://github.com/Mangi-11/Eta/commit/83a25e71eed1e5d8dadbd330362e3999b46595d9)）的非官方个人定制分支。本仓库保留上游历史、署名与基础能力（手机 GUI Agent、终端与 Linux 环境、长期记忆、Skills 与 MCP 等），重点围绕**双主题统一、消息与手势交互、省 Token 与上下文按需管理、本机多引擎离线语音、后台画布与执行可靠性**进行扩展与修复。

> 非官方预发布分支：由 Time-IU 在 AI 辅助下维护与整合，仅用于个人学习、技术交流与非商业用途，**不代表上游作者认可或背书**。

[下载最新版（v3.4.4-por-horizontal-regions）](https://github.com/Time-IU/Eta/releases/tag/v3.4.4-por-horizontal-regions) · [构建说明](BUILD.md) · [第三方组件与模型许可](THIRD_PARTY.md) · [问题反馈](https://github.com/Time-IU/Eta/issues) · [English](README_EN.md)

---

## 实机截图（3.4.4+local.horizontal-regions）

以下截图均截取自实际运行的 **`3.4.4+local.horizontal-regions`** 安装包，已裁去系统状态栏并核查确认不含个人对话记录、API 凭据、账号或其他敏感信息。

| 聊天主界面与省 Token 工具档弹层 | COUI 外观手势调节与统一后台画布 |
| :---: | :---: |
| ![实机截图：无圆圈顶栏、纯聊天/工具档切换、双侧状态栏分组及工具档选择弹层](docs/custom/images/real-chat-and-profiles.png) | ![实机截图：COUI外观与手势精细调节（灵敏度/3-20%切换距离）及统一后台画布设置](docs/custom/images/real-appearance-and-canvas.png) |

| 本机离线语音（8 模型入口与安全管理） | 工具双标签管理与 23 类触发器自动任务 |
| :---: | :---: |
| ![实机截图：本机离线识别、SenseVoice Q8_0 推荐、下载/导入/安全删除权重及停顿自动发送](docs/custom/images/real-local-speech.png) | ![实机截图：工具可用状态与模型可用范围双标签管理，以及23项可用触发器自动任务页](docs/custom/images/real-tools-automation.png) |

<details>
<summary>设置页面长截图（点击展开）</summary>

<a href="docs/custom/images/real-settings-long.png"><img src="docs/custom/images/real-settings-long.png" alt="Eta 设置页面实机长截图：模型提供商、提示词与扩展、工具、系统助手接管、通用、权限、后台画布、统计与存储及通知与显示等分组" width="420"></a>

点击图片可查看原始分辨率。

</details>

---

## 与上游原版 Eta v3.4.4 的对比整理

比较基准：上游 [Mangi-11/Eta Releases](https://github.com/Mangi-11/Eta/releases) 中的 **`v3.4.4`**（[`83a25e71`](https://github.com/Mangi-11/Eta/commit/83a25e71eed1e5d8dadbd330362e3999b46595d9)）→ 本仓库当前版本 **`3.4.4+local.horizontal-regions`**（[`1612bc17`](https://github.com/Time-IU/Eta/commit/1612bc1718579bf07cd5a2f84bedf344d8f2931a)）。下列条目同时涵盖本分支原创修改、集成自 [Oo0520/Eta-por](https://github.com/Oo0520/Eta-por) 的能力以及合并自上游后期演进的部分特性与修复。

### 一、界面设计与交互体系

- **COUI 全层级统一与双主题无损切换**：补齐多级设置页、编辑页与 23 处弹层宿主的 COUI 原生骨架与材质/圆角一致性，同步保留 Miuix 模式；将 Root 与系统增强归入「工具」分组，精简设置层级，Miuix 设置页前置图标恢复默认单色样式。
- **液态玻璃与输入栏重塑**：新增「液态玻璃（试用）」选项控制输入栏与弹层玻璃效果；统一输入栏上方面板与用量卡片背景板；去除顶栏菜单按钮多余圆圈轮廓与右上角独立 AI 工作区图标（工作区功能与文件入口保留在「更多选项」菜单中），并移除无效小白条快捷方式与教学。
- **输入栏状态栏分组**：重构输入栏上方状态行——左侧为不可点击的实时数值展示（`上下文用量` 直接数值 + `缓存命中`），右侧为完整显示且可点击的 `MCP` 与 `技能` 快捷入口。
- **消息统一长按菜单与原位选字**：用户消息与助手回复共用同一紧凑长按菜单（复制、选取文字、朗读、分享、删除、引用追问、保存记忆、保存技能、在新对话中继续、编辑／重新生成）；双击消息正文按所在句子原位进入选字，选字条精简为「复制 / 朗读 / 追问 / 完成」。
- **简洁引用、审核式保存与草稿持久保留**：引用追问采用简洁 Markdown `>` 格式并保留已有输入草稿、不自动发送；手动保存记忆／技能弹出可编辑预览并读回校验，防重复覆写；输入框草稿与编辑态在打开抽屉、进入设置或切换会话后保留，仅在发送或主动清空后删除。
- **长模型名防裁切面板**：当模型名称过长或全局字体缩放较大导致原生菜单发生行高裁切时，自动转入带搜索功能的可换行底部选择面板，支持按服务商筛选。
- **长会话查找、导航与分类管理**：合并「会话查找」与对话导航入口，支持按需分页加载当前完整会话历史、实时计数、上下文高亮预览与跳回原消息；侧边栏新增会话分类（新建／分类内新建／多选归类）与长按置顶管理；支持 RaTeX 原生 LaTeX 公式渲染。

### 二、手势防误触与操作精细调节

- **全聊天横滑区域隔离（`ChatHorizontalScrollRegion`）**：将横滑指针锁定统一应用至 Markdown 表格、不折行代码块、宽公式与公式回退文本、工具命令卡片、横滑图片与操作行、附件条、状态文本、引用搜索单行输入框以及 HTML/WebView 与 COUI 标签视口。从这些区域内起滑即整次手势锁定给内容浏览，滑到左右边界、反向或拖出视口均不误触会话抽屉；普通正文与空白区域的抽屉手势保持不变。
- **外置手势灵敏度与提交距离**：外观与主题设置新增「会话列表横滑区域」宽度、「滑动灵敏度」及「滑动切换距离（3%–20%）」调节；拖动越过阈值时触发震动提示、松手切换，未达阈值则回弹。同时取消左滑打开 AI 工作区的易误触快捷手势。

### 三、省 Token 策略、模型扩展与运行时能力

- **按任务选择的省 Token 工具档**：顶栏新增「纯聊天」与「工具档（全部工具 / 代码排障 / 手机操作）」切换，按「服务商 + 模型」记忆选择，只收窄下一轮可用的本地工具而不改变已有授权或服务商配置。
- **长结果预览分页与旧上下文按需回查**：在「代码排障」「手机操作」任务档下，较长的终端、日志或搜索输出优先发送有界预览给模型，模型可通过当前运行内引用的分页接口读取其余片段，无需重复执行命令；非纯聊天档默认只带入最近 16 条历史消息，更早记录不删除，需要时按关键词或分页按需回查。
- **Google Cloud Vertex AI 与 Gemini 扩展**：原生支持 Google Cloud Vertex AI 接入及流式工具调用路由修复；支持 Gemini `xhigh` 思考档位、新增 Neon 与 Hydrogen 模型预设，新增全局「默认思考深度」设置。
- **工作流与工具控制增强**：支持主聊天运行期间「Steer」插话注入以保留工具批次与前缀缓存；「工具管理」重构为「可用状态 / 模型可用范围」双标签与分类筛选统计（如屏幕与控件、文本与剪贴板等），当「当前设备 / 全部能力」一致时自动隐藏冗余切换；放宽 MCP 工具发现上限并显式提示分页截断。
- **自动任务与监控**：新增「自动任务」页面与 23 类触发器（时间计划、设备状态、通知、应用前台、网络、蓝牙、长期记忆更新、任务完成与失败等）；新增「统一用量」诊断面板，以及扩展配置选择性备份、纯 JVM 抽离的 `skill-policy` 校验层。

### 四、本机离线语音与朗读增强

- **单一「本机离线」入口集成 8 款模型**：支持 Qwen3-ASR-0.6B（Q4_K_M / Q5_K_M GGUF）、SenseVoiceSmall（F16 / Q8_0 / Q4_K_M GGUF 及 INT8 ONNX）以及新增的 Vosk 中文小模型（`vosk-model-small-cn-0.22`）与大模型（`vosk-model-cn-0.22`，Vosk Android `0.3.75` + JNA `5.18.1`）。
- **唯一推荐与安全权重管理**：`SenseVoice Q8_0` 作为当前唯一推荐与无有效选择时的缺省配置（不强制迁移已有合法选择）；不随 APK 内置权重，全部按需联网下载或从本地 GGUF / 官方原 ZIP 导入，并执行逐文件 SHA-256 校验；新增确认后安全删除已安装权重（使用 `SecureDirectoryStream` + `NOFOLLOW_LINKS` 及文件锁，拒绝任务运行中删除，保留引擎与原文件）；空闲约 120 秒自动释放缓存，离线失败绝不静默回退云端。
- **长按说话与统一停顿检测**：支持输入栏长按说话、松手自动发送；采集侧共用自适应能量 VAD 停顿检测，统一本地、流式与文件识别的停顿发送边界（按住说话、手动结束与关闭自动发送语义完整保留）。
- **系统 TTS 与离线朗读播放器**：针对 Oplus 等 ROM 返回的异常语言标签（如 `zho-CHN` / `eng-USA`）做窄范围归一化并严格过滤离线音色，居中优化 TTS 设置按钮；消息定制离线朗读支持暂停后从断点续读、分句进度定位与仅朗读选中文字。

### 五、后台画布、厂商入口与稳定性加固

- **统一「后台画布」**：将灵屏与虚拟屏整合为共用引擎的单一「后台画布」，保留原有全部设置项（自动后台执行、允许熄屏执行、请求回退主屏、自动停止冲突应用），调整 Hook 同步状态居中显示并消除开关切换时的界面闪烁。
- **厂商助手入口保留与鉴权加固**：保留并适配小布／超级小爱原界面对话接管与设置开关；独立厂商桥接逐请求校验真实调用 UID、Android 用户、预装包名与可信证书谱系，补齐原子门取消保护，同时维持 `AgentRuntimeService` 非导出同 UID 安全边界。
- **系统集成与电源键优化**：补齐标准 `RoleManager` 默认数字助理请求入口与状态展示，修复 HyperOS 长按电源键重复唤起光效及开机默认助理被覆写问题；新增「运行期间保持屏幕常亮」开关。
- **执行通知隔离与任务保活**：普通通知切换为独立工作线程有界合并队列（任务进度约 200ms 合并节拍，统一取消顺序）；活跃 Agent 任务、准备阶段 Root 路径与明确后台任务接入周期续期的 CPU 部分唤醒锁（120 秒获取 / 约 60 秒续期 / 结束即释放）。

### 六、构建优化与主要缺陷修复

- **Release 优化与流式渲染节拍**：启用 R8 代码优化与资源裁剪，在完整保留全部原生库（`arm64-v8a`）与功能的前提下，将签名 APK 从调试版约 59.7 MB 缩减至 **28.1 MB**；专项保护 `TarUtils` 与 Commons IO 类规避 ART 软验证失败；流式 Markdown 解析按正文长度采用 48 / 80 / 120 ms 节拍合并以降低重排卡顿。
- **重要修复**：
  - 修复会话查找在异步结果分页与原文定位更新时，因 `LazyColumn` 重复 key 引发的崩溃。
  - 修复编辑、重生成与创建分支对话时丢失未失效上下文压缩摘要的问题（并在手动压缩中保留 `conversation_history` 以维持前缀缓存）。
  - 修复多轮思考耗时被后续轮次覆写及回放归零、UTF-8 分块读取游标未按实际输出字节推进、折叠项展开方向与跟底冲突、关闭默认思考后无法开启思考、`waitForText`/虚拟滚屏回退 `uiautomator dump`、无障碍百分比格式化模板（`%1$d%%。`）及全局浮窗拖动高度状态机与圆角投影外溢问题。
- **范围同步精简**：同步上游移除 Kimi Code / Kimi Web 集成与旧 Gemini 系统化模块（**普通 Kimi API 与普通 Gemini / Vertex AI 路由完整保留**）。

---

## 安装与验证边界

### 获取安装包

- **唯一推荐版本**：[`v3.4.4-por-horizontal-regions`](https://github.com/Time-IU/Eta/releases/tag/v3.4.4-por-horizontal-regions)（附件 `Eta-v3.4.4-horizontal-regions.apk`）
- **对应完整源码**：[同名版本标签](https://github.com/Time-IU/Eta/tree/v3.4.4-por-horizontal-regions)或该 Release 的源码归档；本页说明对应此版本，不代表全部应用代码已合并至 `main`。
- **应用版本 / 包名**：`3.4.4+local.horizontal-regions` / `io.github.mangi.eta`（Android 13+，ARM64）
- **文件大小 / SHA-256**：`28,152,665` 字节 / `cc14aded170ee6fa047ad47c3e6a72602baad6389ee79ba735feecc2f2b625df`
- **定制签名证书指纹（SHA-256）**：`a40da80a59d170caa950cf15c18c454d47a39b26989d8b640ecd745ba71bf5dc`

> **安装提醒**：本版沿用历史定制测试证书签名，**与上游官方原版签名不同**。升级前请先在应用内导出备份；切勿为绕过签名冲突直接卸载日用版本造成数据丢失。

### 验证与已知边界

- `3.4.4+local.horizontal-regions` 已通过本机离线单 worker Release 完整构建、V3 独立验签、429 项非签名载荷逐项核对、ZIP 完整性检查、设备端 ART 严格校验（`exit 0`）、6 项锁生命周期纯 JVM 单测、6 项 Gradle 定向单测及 8 项横滑／执行安全源码接线检查（扩展运行的两套旧导航检查 18 项中存在 6 失败 2 错误，已在基准提交 `0d734ad6` 复核为原有基线问题）。
- **边界说明**：源码接线检查、单测与 ART 校验不能替代全机型、双主题、大字体短屏、WebView 触摸边界、多指手势与真实麦克风/Hook 环境下的完整实机回归；尚未对节省 Token 比例或帧率提升幅度做量化基准承诺。

---

## 开源许可、来源归属与社区声明

1. **主项目许可（GPL-3.0）**：本分支保留上游 [Mangi-11/Eta](https://github.com/Mangi-11/Eta) 的提交历史、版权声明与根目录 [GNU General Public License v3.0](LICENSE)。
2. **衍生整合与混合来源说明**：本分支整合了 [Oo0520/Eta-por](https://github.com/Oo0520/Eta-por) 的部分源码，其原仓库采用 `PolyForm Noncommercial License 1.0.0` 并附 `Required Notice: Copyright © 2026 蛮吉 (Mangi-11).`，对应原文与材料已随本仓库保留于 [`docs/custom/source-licenses/Eta-por-LICENSE.txt`](docs/custom/source-licenses/Eta-por-LICENSE.txt)。根目录 GPL-3.0 文本不覆盖或抹除独立第三方组件、模型或非商业条款文件的原有声明；**公开源代码与测试预发布不构成已完成混合来源合规审查或法律认证**，请勿用于任何商业分发。
3. **第三方运行库与离线模型许可**：`transcribe.cpp / ggml`（MIT）、`sherpa-onnx`（Apache-2.0）、`ONNX Runtime`（MIT）、`vosk-android`（Apache-2.0）、`JNA`（Apache-2.0 OR LGPL-2.1-or-later）、`COUI`、`AndroidLiquidGlass`、`RaTeX`（MIT）、`Qwen3-ASR`（Apache-2.0）及 `SenseVoiceSmall`（FunASR Model Open Source License v1.1）等组件与可选模型各遵循其自身许可证与 NOTICE，详见 [`THIRD_PARTY.md`](THIRD_PARTY.md) 与 [`docs/THIRD_PARTY_NOTICES.md`](docs/THIRD_PARTY_NOTICES.md)。
4. **隐私与发布范围**：上述版本的源码归档按源码清单打包；签名私钥、API 与 OAuth 凭据、个人聊天记录、录音和离线模型权重均不属于应发布内容。本说明不构成对全部 Git 历史或旧发布归档的完整敏感信息审计结论。
5. **问题反馈**：定制版本的使用与兼容性问题请优先提交至 [Time-IU/Eta Issues](https://github.com/Time-IU/Eta/issues) 并附机型、ROM 与复现步骤，勿向原上游仓库反馈定制分支特有问题。
