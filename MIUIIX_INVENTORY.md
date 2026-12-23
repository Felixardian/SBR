# Miuix 0.9.4 盘点（对照 SBR 现状）

> 研究对象：`compose-miuix-ui/miuix` 仓库 tag **v0.9.4**（2026-09-20，commit `39c40f99`），即 SBR 当前锁定版。
> 方法：克隆该 tag 源码逐模块核对公开 API + 仓库内中文文档（`docs/zh_CN/`）+ example 应用；SBR 侧 grep 全部 `top.yukonga` 引用。
> 结论先行：**SBR 只用了 Miuix 的一小部分**——`miuix-ui` 的 11 个组件（经 `Stash.kt` 封装层）+ 主题配色；已引入的 `miuix-preference` **一个组件都没用**；`miuix-blur / miuix-nav / miuix-icons` 三个模块**还没引入**。用户截图里那种丰富的主题设置，Miuix 库本身提供约一半能力（Monet、模糊、导航手势、触觉原语），另一半（界面风格切换、壁纸与卡片、纯黑开关、顶/底栏样式选项、设置持久化）是 app 自己做的——Miuix 官方 example 就是这么做的，可照抄其接法。

---

## 1. 模块总览（0.9.4 共 8 个模块）

| 模块 | Android 依赖坐标 | 内容 | SBR 现状 |
|---|---|---|---|
| `miuix-core` | （被 ui/icons 传递包含） | `MiuixIcons` 图标基类、平台工具 | 传递引入，未直接用 |
| `miuix-ui` | `miuix-ui-android:0.9.4` | 核心组件：basic / overlay / window / theme / utils / anim / color | ✅ 已引入，用了 11 个组件 |
| `miuix-preference` | `miuix-preference-android:0.9.4` | 设置项组件 + 下拉菜单（依赖 miuix-ui） | ⚠️ 已引入，**零使用** |
| `miuix-icons` | `miuix-icons-android:0.9.4` | 156 个扩展图标 × 5 种粗细 | ❌ 未引入（现在用 emoji/字符当图标） |
| `miuix-blur` | `miuix-blur-android:0.9.4` | 背景模糊/混合/高光（液态玻璃的底层） | ❌ 未引入 |
| `miuix-squircle` | （被 miuix-ui 传递包含） | 平滑圆角（squircle）形状 | 传递引入，未直接用（Card 内部已用） |
| `miuix-shader` | （被 blur/squircle 传递包含） | RuntimeShader/RenderEffect 抽象 | 传递引入 |
| `miuix-nav` | `miuix-nav-android:0.9.4` | 自研导航运行时：连续栈深度、跟手手势返回、预测性返回 | ❌ 未引入（现在手写 Dest 栈 + BackHandler） |

注意：库处于实验阶段，官方文档明说 API 可能变更不另行通知——锁版本是对的，升级要逐版核对。

SBR 环境：minSdk 24、compileSdk/targetSdk 37。影响：`miuix-blur` 在 Android 上硬要求 **API 33+**（RuntimeShader），minSdk 24 引入时必须用 `isRuntimeShaderSupported()` 做运行时门控，低版本回退不透明底栏（官方文档给了这个做法，单 APK 可行）。

---

## 2. SBR 现用清单（grep 实测）

全部引用集中在 `compose/Stash.kt` 封装层 + `MainActivity.kt` 主题/底栏 + `Pages.kt` 一处 TabRow：

| 组件 | 用在哪 | 备注 |
|---|---|---|
| `MiuixTheme` + `lightColorScheme/darkColorScheme` | MainActivity 根 | 只传了 `primary = accent`，其余颜色走 Miuix 默认；页面实际颜色多由自绘 `StashColors` 硬编码（浅灰 #F2F2F7 / 深黑 + #1C1C1E 卡），与 Miuix 配色是两套 |
| `Card` | `StashCard`、`SwitchTile` | 20dp 圆角、自定义颜色 |
| `BasicComponent` | `FormRow`、`IconRow` | 标签左、值右 |
| `Switch` | `IosSwitch` | 改成 iOS 绿 |
| `Button` / `TextButton` | `PrimaryButton` / `Capsule` | |
| `TextField` | `StashTextField` | |
| `HorizontalDivider` | `Hairline` | |
| `SmallTopAppBar` | Forms 表单页顶栏 | |
| `FloatingNavigationBar` | 底部三 tab | |
| `TabRowWithContour` | Pages 一处分段 | |

仍在用 Material3 / 系统件的地方（可替换）：表单里 10+ 处 Material3 `DropdownMenu`（协议/类型/动作选择）、`material3.Text`、多处 `Toast`、手写导航栈、emoji/字符图标、主题页手写 Row 打勾。

---

## 3. basic 组件全表（miuix-ui，34 个文件）

「现用」= SBR 已用；「建议」= 建议用在哪页（SBR 页面名）。

| 组件 | 用途 | 现用 | 建议 |
|---|---|---|---|
| `Scaffold` | 页面骨架（topBar/bottomBar/FAB/toolbar/snackbar 槽位）；**所有 Overlay 弹窗的宿主**（提供 MiuixPopupHost，没它 Overlay 组件不渲染） | ❌ | 全局根布局换它，是用 Overlay* 的前提 |
| `Surface` | 基础容器 | ❌ | 一般不用，Card/BasicComponent 已覆盖 |
| `TopAppBar` | 大标题顶栏（可折叠，配 `MiuixScrollBehavior`） | ❌ | 代理/工具大标题页 |
| `SmallTopAppBar` | 小标题顶栏 | ✅ | 保持；全屏子页统一 |
| `NavigationBar` + `NavigationBarItem` | 贴边底栏（`NavigationBarDisplayMode` 显示模式、badge） | ❌ | 底栏样式选项「贴边」时用 |
| `FloatingNavigationBar` + Item | 浮动胶囊底栏 | ✅ | 保持；配 blur 做玻璃底栏 |
| `NavigationRail` | 侧边导航（大屏/横屏） | ❌ | 平板/折叠屏再考虑，暂不用 |
| `TabRow` / `TabRowWithContour` | 标签页切换（后者带轮廓底） | ✅（后者） | 代理/提供商、流量统计时段、规则/规则集页签 |
| `BreadcrumbBar` | 面包屑路径 | ❌ | 终端/文件路径场景，暂不用 |
| `Card` | 分组卡容器（可点击，有按压反馈 Sink/Tilt） | ✅ | 保持 |
| `BasicComponent` | 通用行骨架（start/title/summary/end/bottom 槽位） | ✅ | 保持；或被 Preference 组件替代 |
| `Button` / `TextButton` | 填充/文字按钮 | ✅ | 保持 |
| `IconButton` | 图标按钮 | ❌ | 顶栏返回/＋/⋯、卡片右上操作，替字符按钮 |
| `Text` | Miuix 文本样式文本 | ❌（用 material3.Text） | 全局替换，字号走 TextStyles |
| `SmallTitle` | 分组小灰标题 | ❌（自绘 GroupTitle） | 替 GroupTitle |
| `TextField` | 输入框 | ✅ | 保持 |
| `Switch` | 开关（自带触觉） | ✅ | 保持 |
| `Checkbox` | 复选框 | ❌ | 策略组成员勾选、订阅加入组勾选 |
| `RadioButton` | 单选 | ❌ | 主题模式/单选列表 |
| `Slider` / `VerticalSlider` / `RangeSlider` | 滑块 | ❌ | 测速间隔、超时、日志/流量参数类数值设置 |
| `NumberPicker` | 滚轮数字选择 | ❌ | 端口、间隔时长选择（可选） |
| `LinearProgressIndicator` / `CircularProgressIndicator` / `InfiniteProgressIndicator` | 进度条/转圈 | ❌ | 订阅更新、测速中、导入中、流量占比 |
| `SnackbarHost` / `Snackbar` | 底部消息条 | ❌（用 Toast） | 替 Toast：保存成功、导入失败、更新完成 |
| `TooltipBox` / `PlainTooltip` / `RichTooltip` | 长按提示 | ❌ | 图标按钮说明，低优先 |
| `BadgedBox` / `Badge` | 角标 | ❌ | 底栏角标、提供商更新提示、节点数 |
| `Icon` | 图标展示 | ❌ | 配 miuix-icons 全局替 emoji |
| `FloatingActionButton` | 悬浮按钮 | ❌ | 列表页＋添加（或保持顶栏＋） |
| `FloatingToolbar` | 悬浮工具栏 | ❌ | 规则列表批量操作/排序时可选 |
| `HorizontalDivider` / `VerticalDivider` | 分隔线 | ✅（横） | 保持 |
| `PullToRefresh` | 下拉刷新 | ❌ | 提供商列表下拉更新订阅、代理页刷新延迟、日志 |
| `SearchBar` / `InputField` | 搜索框 | ❌ | 规则搜索、节点搜索、连接搜索（替自绘搜索框） |
| `ColorPalette` | 网格调色盘（含透明度） | ❌ | 主题色选择页 |
| `ColorPicker`（HSV/OkHSV/OkLab/OkLch 全套滑杆） | 自定义取色 | ❌ | 主题种子色自定义 |
| `ScrollBar`（Vertical/Horizontal，实验 API） | 滚动条 | ❌ | 日志/JSON 长页可选 |
| `Dropdown*` 内部件（DropdownEntry/Item 等） | 下拉数据模型 | ❌ | 用 Preference 下拉时自动用 |
| `ListPopup*` 内部件 | 列表弹窗骨架 | ❌ | 同上 |

## 4. preference / menu / popup 组件（miuix-preference）——已引入未用，性价比最高

整行设置项，自带标题/摘要/右值/箭头/打勾菜单，正是主题页、设置页、表单选择行需要的：

| 组件 | 用途 | 建议 |
|---|---|---|
| `ArrowPreference` | 带箭头导航行 | 工具页、设置页、可视化编辑器入口行（替 IconRow） |
| `SwitchPreference` | 整行开关 | 主题页全部开关项、通用页开关 |
| `CheckboxPreference` | 整行复选 | 成员/加入组勾选 |
| `RadioButtonPreference` | 整行单选 | 主题模式、界面风格单选 |
| `SliderPreference` / `RangeSliderPreference` | 整行滑块 | 数值设置 |
| `OverlayDropdownPreference` | 整行 + 浮动打勾下拉（右蓝字 ⇅ 效果） | **替掉全部 Material3 DropdownMenu**：协议、规则类型、动作、主题选项 |
| `OverlaySpinnerPreference` | 同上但选项可带图标/摘要，更丰富 | 带图标的选项（如出站模式、主题色） |
| `OverlayDropdownMenu` | 动作菜单（多选场景） | 卡片 ⋯ 菜单：更新/编辑/复制/删除 |
| `OverlayIconDropdownMenu` / `OverlayIconCascadingDropdownMenu` | 图标按钮菜单 / 二级级联菜单 | 顶栏 ⋯、规则条件二级选择 |
| `Window*` 同名版（Dropdown/Spinner/Menu/IconMenu） | 窗口级实现，不依赖 Scaffold 宿主 | Overlay 版够用时不用；跨窗口场景才用 |

前提：Overlay* 必须在 Miuix `Scaffold` 内（MiuixPopupHost），否则弹窗不渲染——这是引入 Scaffold 的硬理由。

## 5. overlay / window 浮层（miuix-ui）

| 组件 | 用途 | 建议 |
|---|---|---|
| `OverlayDialog` / `WindowDialog` | 对话框 | 删除确认、导入确认（替系统弹窗） |
| `OverlayBottomSheet` / `WindowBottomSheet` | 底部抽屉 | 注意用户已定「全部全屏不要半屏」——**不用**，仅记录 |
| `OverlayListPopup` / `WindowListPopup` | 列表弹窗 | 选项选择（Preference 下拉内部已含） |
| `OverlayCascadingListPopup` / `WindowCascadingListPopup` | 二级级联列表 | 规则类型分组选择 |

Overlay = 页内浮层（需 Scaffold），Window = 独立窗口。选 Overlay 即可。

## 6. theme 主题能力（miuix-ui/theme）

Miuix 提供的是**配色引擎**，不是现成设置页：

- `ThemeController` + `ColorSchemeMode` 六档：`System / Light / Dark / MonetSystem / MonetLight / MonetDark`——跟随系统、强制浅/深、Monet 动态取色三档全含。
- Monet：`keyColor` 种子色（null = 读系统壁纸色，Android 12+ 系统调色板，13+ 读系统主题定制信息，含风格与 Spec2025 判断）；`paletteStyle` 9 种（TonalSpot/Neutral/Vibrant/Expressive/Rainbow/FruitSalad/Monochrome/Fidelity/Content）；`colorSpec` Spec2021/Spec2025。
- `lightColorScheme()/darkColorScheme()` 可逐色覆盖（约 50 个颜色角色）；`Colors` 全量可自定义传入。
- `TextStyles` + `defaultTextStyles()` 全套字阶可覆盖。
- `MiuixTheme.colorScheme / textStyles / colorSchemeMode / isDynamicColor` 运行时读取。

SBR 现状差距：只用了 `MiuixTheme(colors = light/darkColorScheme(primary = accent))` 直传模式，没用 ThemeController，所以 Monet、调色板风格、系统壁纸取色全没接；页面颜色又被 `StashColors` 硬编码绕过，换 accent 只影响少数蓝字/按钮。**要做真主题，必须先把 StashColors 改为读 MiuixTheme.colorScheme**（或把 Stash 配色作为 lightColors/darkColors 喂给 ThemeController），否则 Monet 开了页面也不变色。

## 7. blur / glass（miuix-blur + example 液态玻璃）

- 库里**没有**名为 Glass 的组件。玻璃效果 = `miuix-blur` 提供的底层能力自己拼：`rememberLayerBackdrop + Modifier.layerBackdrop()` 捕获背景，`Modifier.textureBlur()` 给顶/底栏做背景模糊，`BlurColors` 混合色/亮度/对比/饱和，`Highlight` 边缘高光（玻璃描边，含传感器倾斜光 `rememberTiltLight`），渐进模糊、噪点抖动。
- 官方 example 有现成接法：顶栏/底栏 `textureBlur(blurRadius = 25f, blendColors = surface.copy(0.8f))`；浮动底栏加 `Highlight.GlassStrokeMiddleLight/Dark`。
- **液态玻璃底栏**（`IosLiquidGlassNavigationBar`）不在库里，是 example 里从 Kyant0/AndroidLiquidGlass 改编的示例代码（Apache 2.0），要用得把那套代码搬进 SBR 自己维护。
- 约束：Android API 33+ 才有模糊；SBR minSdk 24 必须门控回退（`isRuntimeShaderSupported()`），低版本保持不透明栏。
- SBR 未引入 miuix-blur，当前顶/底栏全不透明。

## 8. nav 导航（miuix-nav）——未引入

自研导航运行时，零依赖 navigation3，核心是连续栈深度（单个 Animatable 驱动整栈）：

- `NavDisplay` + `rememberNavBackStack` / `NavController`（push/pop/replace/popUntil），路由 `@Serializable`，配置变更/进程死亡可恢复。
- 转场预设 `NavTransitions.MiuixDefault`（全宽滑动+视差+衰减）/ `Modal`（上滑）/ `None`；可按路由覆盖；圆角裁剪+scrim 正交效果层。
- **横滑返回**：`entry(swipeDismiss = NavSwipeDirection.LeftToRight)` 按路由开启，1:1 跟手，默认关。
- **预测性返回**：系统预测返回手势直接驱动同一转场（`PredictiveBackHandler`、动画方向跟随滑动边缘的上下文都内置），无需单独动画。
- 条目生命周期/ViewModel、嵌套 NavDisplay、向上回传结果、多窗格模式。

SBR 现状是手写 `Dest` 栈 + `BackHandler` 一次弹一层（compose.4 已修逐级返回），没有跟手动画和预测返回。换 miuix-nav 是结构性改动（路由要改 @Serializable 密封层级），收益是手势/动画质感，风险是全导航重构——建议单独立项，不和主题设置混在一版。

## 9. icons / squircle / utils / anim

- `miuix-icons`：156 个扩展图标（Add/Delete/Edit/Download/Refresh/Settings/Theme/Scan/Lock/Home/Back/ChevronForward 等 SBR 全用得上）× 5 粗细（Light/Normal/Regular/Medium/Demibold）；basic 7 个（ArrowRight/ArrowUpDown/Check/Close/Search/SearchCleanup/Sidebar）在 miuix-ui 内。SBR 未引入，现在图标是 emoji/字符——换上立刻提升一致性。
- `miuix-squircle`：平滑圆角 Modifier（background/clip/surface/border、每角独立、全局开关 `LocalSquircleEnabled`）。已被 miuix-ui 传递包含，Card 等内部在用；自绘卡片/胶囊可直接用。
- utils：`Modifier.overScrollVertical/Horizontal` 越界回弹、`scrollEndHaptic` 滚动到界触觉、`pressable` 按压下沉/倾斜、`pagerGestureOverride + springAnimateToPage` Pager 手势冲突与弹簧切页、`MiuixIndication` 按压水波、`folmeSpring` 弹簧动画、Miuix 缓动曲线。
- color：OkLab/OkLch/HSV 色彩空间转换（ColorPicker 底层）。

---

## 10. 主题设置全项对照（用户截图那套）

| 设置项 | Miuix 提供？ | 说明 / SBR 要自己做的部分 |
|---|---|---|
| 界面风格（Miuix / 其他） | ❌ app 自己 | 库里没有风格切换；截图那家是自家双 UI 体系切换。SBR 只有 Miuix 一套，此项可不做，或做成「Stash 排版 / HyperOS 排版」密度切换（纯 app 逻辑） |
| 主题模式（跟随系统/浅/深） | ✅ 库提供 | `ColorSchemeMode.System/Light/Dark`；SBR 已有三档但走自绘逻辑，换 ThemeController 后白送 |
| 壁纸与卡片 | ❌ app 自己 | 库无壁纸功能；要做得自己选图、存文件、作背景层（配 blur 才有玻璃感）。低优先 |
| 深色使用纯黑背景 | ⚠️ 半提供 | 库无此开关；做法是 app 把 darkColors 的 background/surface 覆盖为纯黑喂给 ThemeController。SBR 现在深色背景已是纯黑、卡 #1C1C1E，等于默认开 |
| 使用 Monet 取色 | ✅ 库提供 | `ColorSchemeMode.Monet*` + keyColor/paletteStyle/colorSpec 全套；前提是页面颜色改读 colorScheme（见第 6 节） |
| 模糊效果 | ⚠️ 库提供底层 | `miuix-blur` 给模糊能力，开关与接线（backdrop 捕获、顶/底栏 textureBlur、API<33 回退）app 自己做，example 有现成接法可抄 |
| 顶栏样式（玻璃/不透明等） | ⚠️ 组件+app 选项 | `TopAppBar/SmallTopAppBar` 本身不带玻璃；玻璃靠 blur 接线，样式选项与持久化 app 做 |
| 底栏样式（液态玻璃/浮动/贴边） | ⚠️ 组件+app 选项 | 贴边=`NavigationBar`，浮动=`FloatingNavigationBar`（现用），玻璃=浮动+blur+Highlight，液态玻璃=搬 example 代码；选项切换 app 做 |
| 横滑返回 | ✅ 库提供（miuix-nav） | 按路由 `swipeDismiss` 开启；前提是导航换 miuix-nav。现手写栈做不到跟手 |
| 预测性返回动画 | ✅ 库提供（miuix-nav） | 系统手势驱动转场内置；同上依赖换导航。退而求其次：现栈可接 AndroidX PredictiveBackHandler 做简单缩放，但质感不如 nav |
| 动画方向跟随滑动边缘 | ✅ 库提供（miuix-nav） | 手势上下文（边缘/进度）内置于转场 |
| 触觉反馈（强度档位） | ⚠️ 原语提供 | Switch/Slider 等组件自带触觉，`scrollEndHaptic` 给滚动到界；全局强度档位/开关要 app 自己管（且组件内触觉不可逐个关，只能靠系统设置或 fork 行为——做开关前先验证） |

补充截图外、example 设置页还有的同类项：种子色选择、调色板风格、颜色规范、Squircle 开关（`LocalSquircleEnabled` 库提供）、滚动到界触觉开关、顶栏模糊样式、底栏模式/位置、转场样式、圆角裁剪/调暗开关——全部是「库给能力 + example 自己拼设置页」的模式，SBR 照这个模式做即可。

---

## 11. 建议落地顺序（供 compose.5+ 排期参考）

1. **低成本高收益**：引入 `miuix-icons` 替 emoji 图标；`SmallTitle` 替 GroupTitle；`Snackbar` 替 Toast；`SearchBar`、`PullToRefresh`、`Checkbox`、`ProgressIndicator` 按页替换。
2. **主题真接通**：根布局换 Miuix `Scaffold`；`StashColors` 改读 `MiuixTheme.colorScheme`（Stash 配色作为 light/darkColors 喂入）；主题页用 Preference 组件重做（模式/Monet/种子色 ColorPalette/调色板风格/纯黑），下拉全换 `OverlayDropdownPreference` 顺带清掉 Material3 DropdownMenu。
3. **玻璃顶/底栏**：引入 `miuix-blur`，API 33+ 门控，顶/底栏 textureBlur + Highlight，设置里加模糊开关与底栏样式（贴边/浮动/玻璃）；液态玻璃最后考虑（要搬 example 代码自维护）。
4. **导航换 miuix-nav**：单独一版，横滑返回+预测返回+转场一起到位；路由改 @Serializable。
5. 不做/缓做：壁纸与卡片、界面风格双体系、NavigationRail、BreadcrumbBar、BottomSheet（用户已定全屏）。

## 12. 风险与注意

- 实验库：0.9.5 已在 RC（2026-12 已出 rc06），升级前逐项核 API 变更；继续锁 0.9.4 无问题。
- Overlay 组件强依赖 Miuix Scaffold 宿主，引入顺序不能反。
- blur 的 API 33 硬下限与 minSdk 24 并存靠运行时门控，低版本设备无玻璃效果属预期。
- Monet 在 Android 12 以下无系统调色板，库会回退种子色生成；种子色模式全版本可用。
- miuix-nav 路由序列化要求传超类型参数（`rememberNavBackStack<Route>(...)`），写错会在保存/恢复时崩，example 与文档有警告。

---

## 13. example 应用全盘点（2026-12-15 补，v0.9.4 tag）

> 范围：`example/shared/src/commonMain/kotlin` 全部 13k 行。页面：Main（5 页 Pager：Home/Color/Icon/TextStyle/Settings）+ 子页 About/License/PullToRefresh/Navigation/MultiScaffold/NestedNav/OverscrollLoadMore。Home 内 21 个 Section。SBR 现状已更新：compose.5/.6 已引入 icons+blur，用了 Scaffold/SearchBar/Snackbar/OverlayDropdown/SwitchPreference/ThemeController/玻璃顶底栏；**仍未引入 miuix-nav**，液态玻璃未搬。
> 重要澄清：用户截图里的**壁纸与卡片、界面缩放、长按磁贴、面板入口、OS4 玻璃**在 Miuix example 里**都没有**，是那家 app 自拼；下表末尾单列自研做法。

### 13.1 还没用到但能用的（按性价比）

| 效果 | 在 example 哪 | 搬运成本 | 建议排期 |
|---|---|---|---|
| **液态玻璃底栏** IosLiquidGlassNavigationBar：选中胶囊拖动跟手、透镜折射 Lens、内阴影、鲜艳度、重力感应高光、按压高光 | `component/liquid/` 5 文件 + `component/animation/` 2 文件，共约 1370 行；AppContent.kt:589 切换（FloatingNavigationBarStyle=iOS-like） | 中：整目录搬（Apache 2.0，源自 Kyant0/AndroidLiquidGlass），依赖已引入的 blur；需适配 3 tab、底栏尺寸、API<33 回退现玻璃栏 | **compose.7**（用户已点名） |
| **Pager 横滑切主 tab** + 弹簧切页 + 手势冲突模式（Default/Cross-Axis/iOS-like） | AppContent.kt AppPager/MainPagerState，库 utils PagerGestureNestedScrollConnection/PagerNavigationSpringSpec | 中：首页/代理/工具改 HorizontalPager，底栏点击 animateToPage；注意与横滑返回手势冲突 | compose.8（与 nav 同版评估） |
| **miuix-nav 全套**：横滑返回（按路由 swipeDismiss）、预测返回、转场圆角裁剪+调暗、转场中阻断输入 | AppContent.kt AppNavHost/NavDisplayEffects；SettingsPage Navigation 分组 5 项开关 | 高：结构性，路由改 @Serializable 密封层级 | 单独一版（原计划 compose.8） |
| **CrossActivity 转场**（AOSP 跨应用卡片式预测返回，example 自研非库预设） | `navigation/CrossActivityTransition.kt` 427 行，Settings Transition Style=Miuix/AOSP | 中：依赖先换 miuix-nav，整文件搬 | nav 版之后可选 |
| **顶栏折叠** MiuixScrollBehavior + AdaptiveTopAppBar（大标题滚动收缩、副标题） | utils/PageUtils.kt，各页 topBar | 低：库组件，代理/工具/设置页套 | compose.7 顺手 |
| **渐进模糊顶栏** ProgressiveBlur（Gaussian/Progressive 两档） | Settings TopAppBar Blur Style；BlurSection 演示 | 低：blur 已引入，顶栏换 progressiveTextureBlur | compose.7 顺手 |
| **下拉刷新** PullToRefresh | PullToRefreshPage 全页演示（状态/参数可调） | 低：库组件 | compose.7：提供商下拉更新、代理页刷延迟 |
| **越界回弹+触底加载** overScrollVertical + scrollEndHaptic | OverscrollLoadMorePage；utils/PageUtils pageScrollModifiers | 低：库 Modifier | compose.7：日志/连接长列表 |
| **SuperSearchBar**：假搜索胶囊→展开全屏搜索页动画（SearchPager） | `component/SuperSearchBar.kt` 340 行，IconPage 在用 | 中：整文件搬+SearchStatus；规则/节点搜索体验升级 | compose.8 可选 |
| **Card 按压反馈** Sink 下沉/Tilt 倾斜 + 长按 | CardSection；库 PressFeedbackType | 极低：Card 参数 | compose.7：开关卡/代理卡 Tilt |
| **滚动条** VerticalScrollBar（实验 API） | 各页 LazyColumn 右侧 | 低 | 日志/JSON 页可选，低优先 |
| **种子色/调色板风格/颜色规范** Key Color + Palette Style 9 种 + Spec2021/2025 | SettingsPage（Monet 时展开）；ui/Theme.kt KeyColors | 低：ThemeController 已接，加三个下拉 | compose.7 主题页补全 |
| **Squircle 开关、滚动到界触觉开关、底栏角标、底栏显示模式**（图标+文字/仅图标/选中显字）、浮动栏位置 | SettingsPage 各 Switch/Dropdown | 低 | compose.7 主题/设置页补全 |
| **ColorPicker/ColorPalette** HSV/OkHSV/OkLab/OkLch + 调色盘 | ColorPickerSection | 低：库组件 | 主题种子色自定义，compose.8 |
| **NumberPicker 滚轮、Slider 关键点、RangeSlider** | NumberPickerSection/SliderSection | 低 | 端口/间隔/超时表单，顺手 |
| **Checkbox/RadioButtonPreference、ArrowPreference、SliderPreference、SpinnerPreference（带图标摘要）、级联菜单** | 各 Section；SBR 只用了 Switch/OverlayDropdown | 低 | 表单勾选/工具页/出站模式逐步替 |
| **OverlayDialog** 删除/导入确认 | DialogSection | 低 | 替系统弹窗，顺手（BottomSheet 不用，用户定全屏） |
| **Badge 角标** | BadgeSection；底栏 badge | 低 | 提供商更新/节点数角标 |
| **Tooltip 长按提示** | TooltipSection | 低 | 图标按钮说明，低优先 |
| **BgEffect 动态背景** OS2/OS3 shader 流光背景（About 页） | `component/effect/` 7 文件约 780 行 | 中：整目录搬，API33+ | 关于页/首页背景可选，低优先 |
| **FPS 监控悬浮窗** | utils/FPSMonitor.kt 218 行 | 低 | 开发调试用，不进正式版或藏设置 |
| **宽屏 NavigationRail + 分栏** | AppContent PersistentNavigationRail；utils/AdaptiveUtils | 中 | 平板/折叠屏，暂缓 |
| **FloatingToolbar/FAB** 位置方向可调 | AppContent；Settings 开关 | 低 | 规则批量操作可选，暂缓 |

### 13.2 截图有、example 没有的（那家自拼，我们自研）

| 效果 | 自研做法 | 成本 | 建议 |
|---|---|---|---|
| 壁纸与卡片 | 选图存文件作背景层 + 卡片半透明/blur；或 BgEffect 流光替代 | 中 | compose.8 可选，先液态玻璃 |
| 界面缩放 100% 滑杆 | 根部 CompositionLocalProvider(LocalDensity provides Density(density*scale, fontScale)) + 持久化 | 低 | compose.7 主题页顺手 |
| 长按磁贴（快捷设置磁贴长按去向） | SBR 已有 TileService；长按默认开 app 信息，Android 14+ 可设 intent 指向面板/首页 | 低 | compose.7 顺手核 |
| 面板入口（底栏面板 tab/默认面板页/启动打开面板） | 内核 external-ui 面板 WebView 页 + 底栏可选第 4 tab + 设置项 | 中 | compose.8 候选（与桌面小组件分开） |
| OS4 玻璃 | 无公开实现；近似=液态玻璃调参或 blur+Highlight 强描边 | — | 不单做，液态玻璃覆盖 |
| 触觉强度档位 | app 管全局开关/强度，组件内触觉不可逐个关需验证 | 低 | 已有三档，真机验双震 |

### 13.3 建议排期汇总

- **compose.7**：液态玻璃底栏（主项）+ 顶栏折叠/渐进模糊、种子色三下拉、Squircle/角标/底栏模式、界面缩放、Card Tilt、下拉刷新、越界回弹。外加已定：保存误报/导入改名/刷新更新/DNS 规则编辑/配置删除/多条规则导入/桌面小组件——量大，建议液态玻璃与功能修复分两版或砍顺手项。
- **compose.8**：miuix-nav（横滑/预测返回）+ Pager 切 tab 评估 + 面板入口候选。
- 缓做：壁纸、BgEffect、ColorPicker、NavigationRail、FloatingToolbar。
