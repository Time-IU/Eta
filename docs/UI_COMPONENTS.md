# Eta 设置与管理组件

> **未发布的集成工作区，尚未验收。** 上游 Miuix／HyperOS 4 约定和定制 COUI／Miuix 参考分列如下，不代表两套界面已在本次合并中验证。保留既有功能、语言、非官方归属及构建和许可说明；整合不构成许可兼容或再分发结论，详见[定制整合说明](custom/eta-por-integration.md)。

## 上游 Miuix／HyperOS 4 组件约定

Eta 的应用界面统一基于 **Miuix** 与 HyperOS 4（OS4）玻璃架构构建，所有页面共享同一套状态、Store、Repository、路由栈与页面骨架。

## 根主题与缩放不变式

- `AgentAppTheme` 通过 `MiuixTheme` 解析跟随系统、浅色和深色模式，支持 Monet 取色（含 `CMF`）、强调色与纯黑背景，并通过 `LocalAppearanceSettings` 向下暴露外观配置。
- `MainActivity` 与 `AgentBrowserActivity` 通过 `AgentAppTheme(provideGlassHost = true)` 在根部挂载 `Scaffold`、`LocalGlassSceneBackdrop` 与全窗口 `TopLayerHost`（非 Activity 系统浮窗不挂载该宿主），供 `GlassDialog`、`GlassBottomSheet`、`GlassPopup` 与 `GlassTransformPopup` 采样场景而不产生自采样；二级页通过 `ScaffoldPage` / `PageScaffold` 提供 `LocalGlassPageBackdrop` 与 `GlassTopAppBar`。
- 所有页面和弹层使用 Android 提供的显示密度和字体缩放。
- 聊天和会话侧栏的自定义顶栏只按前景内容占位，背景可延伸到下方形成渐进模糊或渐隐过渡，由 `TopBarBackdrop` 统一承载。

## 组件选择与页面组织

| 场景 | 统一组件（`ui/components/` 及 `top.yukonga.miuix.kmp.*`） |
| --- | --- |
| 二级列表页（LazyColumn + 回弹滚动） | `ScaffoldPage`（内置 `AdaptiveTopAppBar` / `GlassTopAppBar`） |
| 自定义容器二级页（分页、整页编辑器） | `PageScaffold`（内置 `AdaptiveTopAppBar` / `GlassTopAppBar`） |
| 顶栏返回与操作按钮 | `TopBarBackButton`、`TopBarActionButton`、`TextButton`（`GlassIconButton` + `MiuixIcons.Glass.*`） |
| 分组卡片、标题与页脚提示 | `SmallTitle` + `Card` + `FooterHint` |
| 懒加载连续分组条目 | `PreferenceGroupItem` |
| 跳转行 / 信息行 | `ArrowPreference` / `BasicComponent` |
| 开关行 | `SwitchPreference` |
| 下拉 / 弹窗选择行 | `GlassDropdownPreference` / `GlassSpinnerPreference`（基于 `GlassDropdownPopup` + `TopLayer`） |
| 复选 / 单选行 | `CheckboxPreference` / `Checkbox` |
| 搜索栏 | `SearchBar` + `InputField` |
| 分页 / 筛选标签 | `GlassSegmentedTabRow` / `ChoiceChip` |
| 行内与密码输入框 | `TextField`、`SettingsTextField`、`SecureTextField` |
| 页面胶囊按钮 / 悬浮工具栏 | `TextButton`、`GlassFloatingToolbar` |
| 确认 / 提示 / 底部弹框 | 持续组合的 `GlassDialog`（配 `DialogActions` / `GlassDialogButton`）与 `GlassBottomSheet` |
| 单行输入弹窗 | `GlassDialog` + `GlassTextField` / `TextField` |
| 上下文 / 溢出菜单 | `TopLayer` + `GlassPopup` / `GlassTransformPopup` + `GlassPopupItem` |

## 分组、滚动与面板边界

- 长列表使用稳定 key 的独立 Lazy 条目与 `PreferenceGroupItem`，仅在分组首尾绘制连续圆角，每条动态数据独立参与懒加载。
- 开关、复选、单选、输入框草稿与弹窗状态均由页面或 Store 持有，不把业务状态与持久化逻辑塞进底层通用组件。
- 模型选择、远程模型导入和子代理详情统一使用 `GlassBottomSheet`。可滚动内容在面板内持有状态，退出可通过下拉、点击遮罩或系统返回完成；远程模型导入的提交按钮固定在列表下方。

## 定制 COUI／Miuix 分组、分割线与状态边界

- COUI 的 `Group` 内相邻条目之间显式插入 `Divider()` 或 `CouiIconDivider()`；条件行与其前置分割线放在同一可见分支中，避免首尾出现多余分割线。
- 长列表使用稳定 key 的独立 Lazy 条目与 `EtaPreferenceGroupItem`（COUI 自动切换为 `CouiGroupItem`），不将大量动态模型或文件塞进单个 `Group` 或 `Card`。
- 开关、复选、单选、输入框草稿与弹窗开关均由页面或 Store 在 `when (LocalUiStyle.current)` 之上持有，保证运行期切换 `COUI` 与 `Miuix` 时状态与草稿完整保留。

## 定制基线保留的 Eta-por 参考（58a1faec，未验收）

以下按完整 Markdown 段落、表格及代码块补入尚未出现在本地正文中的远端描述。它们是待核对的设计与集成目标，不是当前集成已工作的证明；与上方本地约定冲突时不得据此删减本地功能，也不自动采用远端默认值或界面重设计。相关代码、设备权限及双界面行为需后续验证。

### Eta 设置与管理组件

Eta 在现有 Miuix 上提供面向设置、管理列表和功能入口的统一组件。视觉采用 ColorOS 17 风格的分组、图标配色、间距与控件比例；主题、连续圆角、控件动画、系统触感和弹层生命周期继续由 Miuix 提供。组件不依赖特定 ROM，依赖版本以项目构建配置为准。

### 组件选择

| 场景 | 组件 |
| --- | --- |
| 标准列表页 | `MiuixScaffoldPage`，已接入 `EtaPreferenceTheme` |
| 自定义分页或页面 | `MiuixScaffold`，已接入相同主题与宽屏骨架 |
| 卡片容器 | `EtaCard` |
| 设置项分组、分组标题 | `EtaPreferenceGroup`、`EtaPreferenceGroupTitle` |
| 独立懒加载条目组成的卡片 | `EtaPreferenceGroupItem`，传入实际首尾位置 |
| 信息、状态或自定义正文行 | `EtaPreference` |
| 跳转行、开关行 | `EtaArrowPreference`、`EtaSwitchPreference` |
| 自定义行内开关 | `EtaSwitch`，复用同一控件尺寸与 Miuix 行为 |
| 单选、复选行 | `EtaRadioButtonPreference`、`EtaCheckboxPreference` |
| Scaffold 内选择菜单 | `EtaOverlayDropdownPreference` |
| 窗口层选择菜单 | `EtaWindowSpinnerPreference` |
| 需要完整 DropdownItem 的选择菜单 | `EtaDropdownPreference` |
| 图标、正文对齐分割线 | `EtaPreferenceIcon`、`EtaPreferenceDivider` |
| 图标、标题、摘要型功能入口 | `EtaFeatureCard` |
| 按钮、确认按钮行 | `EtaTextButton`、现有 `MiuixDialogActions` |
| 窗口层或 Scaffold 内对话框 | `EtaWindowDialog`、`EtaOverlayDialog` |

`EtaPreferenceDefaults`、`EtaCardDefaults` 和 `EtaControlDefaults` 是尺寸的事实源；`EtaPreferenceColors` 管理分类图标颜色。分类色由调用方按功能选择，品牌图标保留原色，错误及其他运行状态继续使用现有状态语义。

### 分组与边距

`EtaPreferenceGroup` 默认自带页面横向边距和底部组间距。显式传入 `modifier` 时，由调用方管理外部布局；不要再重复叠加一套默认边距。卡片内部设置行自行消费行内边距，表单块按自己的内容需求消费内边距。

```kotlin
EtaPreferenceGroupTitle("连接")
EtaPreferenceGroup {
    EtaArrowPreference(
        title = "服务提供商",
        startAction = {
            EtaPreferenceIcon(icon = providerIcon, tint = EtaPreferenceColors.Blue)
        },
        onClick = onOpenProvider,
    )
    EtaPreferenceDivider()
    EtaSwitchPreference(
        title = "启用连接",
        checked = enabled,
        onCheckedChange = onEnabledChange,
        startAction = {
            EtaPreferenceIcon(icon = connectionIcon, tint = EtaPreferenceColors.Blue)
        },
    )
}
```

无图标行不要提供空的图标插槽；对应分割线使用 `hasLeading = false`。条件行与其前置分割线置于同一可见分支，只在已有前一项时绘制。长列表用稳定 key 的独立 Lazy 条目和 `EtaPreferenceGroupItem`，不要为了卡片外观将模型或文件全集放进一个 Lazy 条目。

### 内容插槽与交互

`EtaPreference` 的尾随 lambda 是自定义正文；无需自定义正文时使用 `title` 和 `summary`。内部 `EtaPreferenceRow` 将自定义正文明确命名为 `titleContent`，尾随 lambda 保留给右侧 `endActions`，防止控件误占正文。

设置行默认不固定文本高度：摘要、长标题和大字体自然撑高。需要把摘要折叠成固定行数时，显式传 `summaryMaxLines`（`EtaPreference`、`EtaPreferenceRow`、`EtaSwitchPreference` 均支持，默认 `Int.MAX_VALUE` 表示不限），组件会自动配 `TextOverflow.Ellipsis`；不要在页面里为了限行另写一份 `Text`。列表入口类页面（如自动任务，摘要 1 行）应直接用该参数，正文放到二级页面。左右内容在一次测量中分配空间，右侧内容有宽度上限，正文保留可换行区域。这个上限是**行宽的 45%**（`EtaPreferenceRow` 内 `actionWidth` 计算），且动作区的 `Row` 不裁剪子项：一行最多放两个紧凑控件，第三个动作要么用图标按钮、要么移到 `bottomAction`，否则会溢出卡片右缘（Linux 工具环境页 Kimi 行实测踩过）。只表达「移除 / 卸载」这类附属动作时用图标按钮：`IconButton`（`minWidth` / `minHeight` 32dp + 18dp 图标，中性 `onSurfaceVariantActions` 着色），不要用开关代替，也不要用主色。底部滑块或附加操作使用 `bottomAction`；无点击回调的展示行不创建虚假的整行点击动作。

开关、复选、单选的状态和持久化由页面或 Store 持有。组件只绘制状态并转发事件；图标禁用态、行语义和子控件语义共同维护，避免读屏重复播报。不要在组件中拼 Entity、写偏好设置或启动业务任务。

### 按钮与弹层

`EtaTextButton` 复用 Miuix 按钮的点击反馈和状态颜色；主要、普通与破坏性操作通过现有 `ButtonDefaults` 配色区分。`MiuixDialogActions` 保留取消在左、确认在右及独立可用状态。

窗口层对话框与 Scaffold 内弹层分别保留各自的宿主机制。不要把 `EtaOverlayDialog` 放在缺少 Scaffold 的上下文中，也不要为了样式把窗口弹层替换成 Overlay。共享弹窗使用主题的卡片表面色，与页面背景及次要按钮底色区分，避免取消按钮融入弹窗。共享封装统一外观参数；确认逻辑、取消回调和长内容滚动仍由调用方负责。

默认浅色设置页使用中性背景、白色卡片和蓝色强调色；Monet 和深色配置沿用 App 的主题。设置页主题不替换聊天正文、终端内容和浏览器画布的专用样式。

### 验证

`EtaPreferenceRenderingTest` 在真实 Compose 布局树中检查开关、单选与选择菜单的标题仍存在，以及有无图标时右侧插槽的位置。控件跨页复用时应继续验证禁用态、条件项、长摘要、大字体、窄屏、输入法及弹层关闭行为。
