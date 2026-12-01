# 旧版用量面板默认折叠测量与专用窗口

## 范围与结论

只处理 `UnifiedUsageSheet`（旧版用量面板与其说明弹窗）。`expanded` 仍默认 `false`；不要求用户点开的额外详情同时完整出现，不改新版用量面板、设置默认值、全局 COUI 依赖及其他 Dialog。

不能因为“632dp”看起来够高便认为已满足默认完整显示：

- 默认正文有 11 个指标行：上下文1、主要指标5、最近请求缓存1、时间4；有子智能体时另加1行。
- `CompactMetricRow` 保留32dp帮助触摸区，外层上下各2dp，正常字号每行至少36dp。文本单行，不随数字长度增加行高。
- 正文上下40dp、两标题各22dp、两个分隔线各12.5dp、段间12dp、“更多”上下24dp及约18sp文字、17个直接子项之间16个2dp间隔。
- 正常字号、不换行标题、无子智能体的**正文约591dp**；有子智能体约629dp。正文并非必定超过632dp。
- 还必须计入固定操作区：正常单行按钮44dp，加顶部4dp/底部16dp，共64dp。故自然卡片约**655dp／693dp**。
- 依赖 Bottom Dialog 的632dp包含32dp基础底部留白，实际卡片上限为600dp，正文只有约536dp。因此移除应用层65%限高后，**默认折叠态仍会被裁成滚动视口**。这里完全没有计入 `expanded=true` 的额外条目。
- 即使将“更多”文字自身的行高假设为0，默认卡片下界仍为637dp，超过632dp；结论不依赖 footnote 的精确字体指标。

这些是源码尺寸预算，不是设备像素实测。字体回退、字距、系统非线性大字体及标题换行会增加高度；小屏／大字号／横屏／展开详情本来就应自然滚动，不能保证所有情况下无滚动。

## 最小安全隔离策略

旧版用量使用 `usagehost/UsageCouiWindow.kt`；不改变依赖、其他调用者或全局配置。

- 依据当前窗口的 `systemBars.union(displayCutout)` 全部四边安全区（不含IME）显式 padding/消费，再扣独立视觉留白与净IME lift，普通 `heightIn` 约束在可用窗口内；不使用 `requiredHeight`、反射或隐藏API访问。
- 不先把整个正文定为窗口高度；`weight(fill=false)` 令短正文按内容高，长正文占剩余高度并滚动。按钮是同级非weight footer，先测量，不随正文滚出。
- 保留库的底部导航留白公式、窗口dim、安全策略、无障碍外部点击策略、进入动画与同步采样变换。
- 真材质：依旧使用现有 `rememberCouiDialogMaterial()` 的受配置控制材质、公开背景源、原COUI Fast Kawase radius200算法、`rememberCouiMaterialEffect` 混色和 `CouiContourStyle.Dialog`，文字和按钮不进入背景滤镜。不把普通半透明底色当成背景采样材质。
- 库原窗口的内部 `RetainWhileComposed` 不能从宿主访问。这里不绕过 Kotlin 可见性、不反射；用公开 `backdrop.draw` 在本窗口持有的离屏Kawase层采样源指令，不改宿主空闲时的合成策略。源指令和坐标由现有宿主持有；本地采样层生命周期由Compose管理。这一点需后续实机覆盖持续刷新、叠说明窗口及退出，不能宣称像素完全等价。
- 用户关闭模糊／无硬件加速等情况继续采用现有明确的无材质路径；不是新加的静默伪材质回退。
- MIUIX沿用上轮的仅用量 `preferContentHeight=true`，其他Composer面板默认不变。

## 来源与维护

适配源为当前实际依赖 COUI-Kit `0.0.1-alpha11` Maven sources，不更新依赖版本。保留项目现有第三方声明与许可边界；本次不授权发布或更改原许可。

- `com/itos/coui/dialog/CouiDialogWindow.kt` 原文 SHA256：`cc58c0c6100ce687290a504f0810245980f8b085fb33b72a96353d9b45ab9771`。
- `com/itos/coui/menu/CouiMenuBlur.kt` 原文 SHA256：`d2516401c63c01253db4fd36a13885dfba3fc02811ae02c16d5d33574512bd45`。
- `UsageKawaseBlur.kt` 两段原始 shader 字符串保持逐字节一致；仅本地命名空间和可见性适配，移除无关menu factory。
- `UsageCouiWindow.kt` 将不可访问的内部默认动画／导航资源值就地展开，使用公开颜色／材质／形状类型，改为用量专用可用窗口约束。不合并到全局 `CouiDialogWindow`。

## 可执行轻量检查

从仓库根执行（Python标准库，无Gradle、无APK）：

```sh
python3 scripts/custom/check_usage_dialog_layout.py /tmp/usage-dialog-layout.json
git diff --check
```

脚本检查默认折叠、真实默认行数、固定帮助触摸尺寸、单滚动所有权、固定footer、材质管线、安全窗口约束、MIUIX opt-in和不使用反射／越界约束；按明确的字号／标题换行假设计算dp预算，并覆盖充足窗口、子智能体、小窗、大字体和横屏。它是**源码契约＋尺寸预算检查**，不是Compose测量测试或实机验收，不能替代后续编译。

本轮执行结果保存在 `/workspace/eta-usage-panel-evidence/layout-checks.json`，21项契约通过，另有36个导航栏／IME几何样本通过。示例：safe viewport760dp再扣32dp底部留白，可用卡片728dp，默认655dp／有子智能体693dp均可完整显示；safe viewport540dp或大字体则自然滚动。这里760dp是策略输入，不是假称已读取当前设备窗口尺寸。

后续实际验收：正常字号从圆圈首次打开、无子智能体／有子智能体、短说明、展开更多、小窗／横屏／2倍字号、固定按钮可点；检查状态栏／导航栏／IME避让、模糊源连续更新及叠层关闭。当前按要求未构建、安装、提交，未称设备已修复。

## Reviewer Important 修正：全屏窗口底部安全区

上一实现 `ownsImePosition=true` 使 `decorFitsSystemWindows=false`，但视口仅消费 safeDrawing 顶部与左右，底部没有导航安全区。三键导航48dp时，原视觉留白 `60-48=12dp` 不能替代48dp系统安全区：再加footer自身16dp底部padding，按钮仍有约20dp进入导航区。先前“导航栏安全”的陈述不成立。

最小修正只在 `UsageCouiWindow` 的视口和IME净位移处：

```kotlin
val safeWindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
val consumedBottomInset = safeWindowInsets.getBottom(density).toFloat()
// animatedImeOffset 保持既有IME动画/退出冻结策略。
val imeOffset = (animatedImeOffset - consumedBottomInset).coerceAtLeast(0f)
val viewport = Modifier.fillMaxSize().windowInsetsPadding(safeWindowInsets)
```

四边systemBars与displayCutout使用union（逐边max，不相加），明确不包含IME。原导航样式的剩余视觉留白公式保留；footer没有添加“补偿padding”。`availableHeight`与`imeTranslation`继续使用同一净 `imeOffset`，避免导航安全区在键盘显示时重复扣除。center分支继续保留净位移的一半，与剩余可用高度的居中变化一致。

几何模型输入窗口高800dp、顶部安全区24dp：

| 模式 | 底部安全区 | 动画IME高度 | 净lift | 视觉留白 | 卡片底坐标 | 可用高度 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 三键，IME隐藏 | 48 | 0 | 0 | 12 | 740 | 716 |
| 三键，IME显示 | 48 | 300 | 252 | 12 | 488 | 464 |
| 手势，IME隐藏 | 24 | 0 | 0 | 8 | 768 | 744 |
| 手势，IME显示 | 24 | 300 | 276 | 8 | 492 | 468 |
| 无导航inset，IME隐藏 | 0 | 0 | 0 | 32 | 768 | 744 |
| 无导航inset，IME显示 | 0 | 300 | 300 | 32 | 468 | 444 |

脚本覆盖nav48/gesture24/nav0三组各11个IME显隐采样 `0→12→24→48→150→300→150→48→24→12→0`，另加bottom cutout40大于nav24的3个样本；验证卡片底部恰为 `窗口底-max(底部安全区,动画IME)-视觉留白`，可用高度与卡片平移后顶边限制一致。上面是模型dp，不是假称设备测量。

红绿验证：先更新契约而不改宿主，实际exit1，失败断言 `all-edge non-IME system bars and cutout consumed by viewport`；再修源码，21项契约和36个几何样本全通过，`git diff --check`通过。日志 `/workspace/eta-usage-panel-evidence/insets-before.stderr`、`insets-after.stdout`，最新完整结果 `layout-checks.json`。本次未构建、安装或提交；正在运行的旧版本构建产物不能证明包含本修正，主Agent需结束后重新构建。
