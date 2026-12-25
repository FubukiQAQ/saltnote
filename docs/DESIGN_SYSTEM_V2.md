# SaltNote Design Language 2.0 参考文档

> 本文面向 Android 与桌面端的设计及开发维护，记录第二次设计重构的主题、色彩、轮廓、动效与测试约定。主题与组件的实现以 [SaltNoteTheme.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/theme/SaltNoteTheme.kt) 和 [SaltEnergyPrimitives.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/SaltEnergyPrimitives.kt) 为准。

## 1. 研究转译

Google 在 AI 时代视觉识别中用可感知的色彩和动效表达系统正在协作，并为各工具分配单一主色，以便快速辨认。SaltNote 将这些原则用于内容优先的工作流。笔记、闪卡和资料维持安静的阅读层级，录音、AI 辅导、Inbox 富化与同步在执行时获得明确的能量反馈，操作结束后收束为静态状态。[Google in the AI Era](https://design.google/library/google-ai-era-visual-identity)

## 2. 表面层级

| 层级 | Salt Paper Studio · Light | Obsidian Mineral Stage · Dark | 用途 |
| :--- | :--- | :--- | :--- |
| Material `background` / `surface` | `#FAF9F6` 暖纸白 | `#111214` 黑曜石 | 工作区底面 |
| `surfaceSection` | `#FFFFFF` | `#17191D` | 内容区、主闪卡、Inbox 时间线 |
| `surfaceSubtle` | `#F3F2EE` | `#1B1E23` | 次级卡片、AI 反馈、设备与模型详情 |
| `floatingChromeBg` / `floatingChromeBorder` | `#FFFFFF` / `#E1DFDA` | `#1B1E23` / `#343A44` | 悬浮导航与工具栏 |

`hairlineDivider` 分隔同一表面内的内容，`cardBorderSubtle` 勾勒独立卡片。画布纸张使用 `paperSalt`、`paperIvory`、`paperKraft`。计数、百分比、时长与时间戳使用 `saltTabularNums()`（OpenType `tnum`）。

## 3. Energy Pair 与单一主色

每组 `SaltEnergyPair` 分别定义 Light 与 Dark 值。以 `core → intersection → luminous` 构建渐变，亮端转向相邻色相，交叠处以手选的第三色表达“1 + 1 = 3”。`soft`、`onSoft`、`border` 分别用于色调底面、前景与描边。正文级文字的 `soft` / `onSoft` 对比度在两套主题中均须达到 4.5∶1。[WCAG 2.2 · Contrast (Minimum)](https://www.w3.org/WAI/WCAG22/Understanding/contrast-minimum.html)

| Token | 亮端 / 交叠色 | Dominant Single-Hue Pillar 与用途 |
| :--- | :--- | :--- |
| `energyCobalt` | 亮青 / 蓝紫 | Home、Notes、拍照、AI Models、About、LAN 配对 |
| `energyAmber` | 暖桃 / 珊瑚桃 | Inbox、文字速记、Storage & Editor、备份、计量网络与待处理状态 |
| `energyEmerald` | 亮青 / 薄荷绿 | Review、Active Recall、语音采集、Intelligence、WebDAV 与在线状态 |
| `energyCoral` | 亮粉 / 玫粉 | 录音进行中、Again、Leech 与错误反馈 |
| `energyMineral` | 淡蓝紫 / 矿物蓝灰 | Sync 与 Settings 一级导航、General、Auto-Sync、离线设备与新建笔记入口 |

`energyForHaloPreset` 将 `builtin.amber_expand`、`builtin.glacier_card`、`builtin.mineral_ocr`、`builtin.emerald_tutor` 分别映射到 Amber、Cobalt、Mineral、Emerald。功能区优先沿用同一组 token，状态色用于提示具体变化。

**Foundational Spectrum** 由蓝、紫、粉、琥珀、薄荷绿五个渐变色标构成。完整光谱用于品牌强调线及跨功能入口。具体功能使用带 `energy` 的单组渐变。Android 4×1 Glance 小组件通过 `ColorProvider(day, night)` 对应拍照、语音和复习的主题色，待复习提示点保持静态。

## 4. SaltContours 与 SaltMotion

| `SaltContours` | 圆角 | 用途 |
| :--- | :--- | :--- |
| `Badge` | 8 dp | 标签、键帽、切面图标 |
| `Chip` | 12 dp | 筛选、输入框、内嵌信息 |
| `Card` | 16 dp | 内容卡片与结果面板 |
| `Section` | 22 dp | 分区和悬浮侧栏 |
| `Dialog` | 28 dp | 对话框和主闪卡 |
| `Pill` | 50% | 按钮、状态胶囊与评分 dock |

`SaltMotion` 提供统一节奏。`QuickToggleMs` 为 180 ms，`PanelDurationMs` 为 240 ms，`RecedeDurationMs` 为 420 ms。`EnergySweepMs` 为 2600 ms，`EnergyBreathMs` 为 1800 ms。面板进入使用 `EmphasizedDecelerate`，退出和高亮回落使用 `StandardEasing`。[SaltMotion.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/theme/SaltMotion.kt)

| Primitive | 约定 |
| :--- | :--- |
| `SaltCrystalLogo` | 静态 Salt Shaker 矢量标识，支持 `monochromeTint`。 |
| `SaltFacetIcon` | 以主色渐变与交叠切面标识功能，支持选中与未选中样式。 |
| `SaltEnergySurface` | 以细边框承载内容。`isHighlighted` 提供静态描边，`isEnergized` 驱动周边扫光，`showTopAura` 在顶部绘制径向渐变。 |
| `SaltEnergyProgressBar` | 仅在任务执行中挂载的不定进度条。已知进度使用确定性进度。 |
| `SaltSpectrumAccentBar` | 静态强调线，传入 `energy` 可使用功能主色。 |
| `SaltLuminousOrb` | 待复习、在线、已保存等状态默认使用静态点，执行中的状态可脉动。 |

## 5. 跨端渲染与测试约定

- **空闲态零无限动画。** 仅在实际加载、录音、流式生成、富化或同步时启用 `isEnergized` / `pulsing`，任务结束即移除 `rememberInfiniteTransition`。Compose UI 测试依赖这个约定完成空闲同步。
- **阴影使用不透明底面，光效使用渐变。** 对 Android Compose 和桌面 Skia 共用路径，使用 `drawWithCache` 缓存轮廓与画刷，通过扫光描边和径向渐变实现光晕。带 `shadowElevation` 的表面保持底色不透明。禁止使用高成本模糊或实时背景模糊。
- **语义跟随交互节点。** Settings 分类保留本地化标题；单选菜单统一使用 `SettingsSelectRow`（打开时焦点落于当前/首可用项，关闭后焦点返回触发行），开关行使用整行 `toggleable` (`Role.Switch`)，资料默认存储使用纵向 `selectable` (`Role.RadioButton`)，触控热区均不小于 48 dp。供应商连接卡片标题与展开图标位于同一可点击行中。速记对话框保留文本输入、隐私开关的 `Role.Switch` 和受非空输入控制的保存按钮。
- **两套主题都做 token 验证。** `SaltUiComponentsTest` 通过 `SaltNoteTheme` 读取真实主题值，校验 Halo 映射、五个不同的光谱色标和全部 Energy Pair 的正文对比度。

## 6. 2.1 视觉打磨

- **全局字体。** Android 与桌面随应用打包采用 SIL OFL 授权的 Plus Jakarta Sans 和 JetBrains Mono，通过 `SaltTheme.fonts` 提供界面字体与等宽字体。桌面侧栏和移动底栏的选中标签使用粗体，其余标签使用中等字重。
- **Salt Shaker 图标。** 应用标识统一为重绘的盐罐矢量图形，钴蓝到青色的圆角方形标识用于应用内导航和跨平台图标资源。
- **悬浮面板动效。** 桌面导航侧栏与画布两侧面板使用平移和淡入淡出，动画层内四周留出 12 dp 阴影空间。收起后的菜单按钮以延迟淡入和缩放呈现。
- **移动悬浮底栏。** 透明底栏区域让内容滚动经过导航胶囊下方。`LocalSaltCompactBottomBarInset` 为滚动末尾、固定控件和抽屉底部预留空间，包含系统导航栏的高度，默认值为 0 dp。
- **内嵌画布墨色。** 文档内嵌画布使用当前主题的 `onSurface` 重绘笔迹，荧光笔保留自身透明度。普通画布继续使用笔迹保存的颜色。

## 7. v4 纸感排版与语义系统演进（v1.0.1-RC）

完整的 v4 桌面端与移动端 UI/UX 重构方案见 [UI_REFACTOR_PLAN.md](UI_REFACTOR_PLAN.md)。在保留上述全部 `SaltEnergyPair`、V2 渲染与无障碍约定的基础上，v4 新增并统一了以下基础设施：

- **语义色板与对比度基线**：[SaltNoteTheme.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/theme/SaltNoteTheme.kt) 提供日间暖纸 `#FFFDF8` / 夜间炭灰 `#191C22`、钴蓝墨迹 `#1C55BD` / `#91B5FD` 以及全部 1–4 档复习评分色（红/琥珀/蓝/绿），所有文字对 ≥ 4.5∶1、关键控件/图形轮廓 ≥ 3.0∶1（见 `SaltUiComponentsTest`）。
- **字体角色与阅读样式**：`SaltFontFamilies` 扩展 `headingCjk` / `bodyCjk` / `displayLatin`，`SaltTextStyles` 暴露 `brand` / `todayTitle` / `noteTitle` / `taskTitle` / `chapter` / `question` / `reading` / `readingSerif` / `code` 等角色。
- **设备级外观持久化**：[AppearancePrefs.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/theme/AppearancePrefs.kt) 与双端 `AppearanceStore` 支持“跟随系统 / 浅色 / 深色”及“黑体 / 宋体”阅读字体，独立于笔记库本地存储并实时同步系统栏与 Glance 小组件。
- **窗口策略与共用组件**：[WindowPolicy.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/WindowPolicy.kt) 集中管理断点、652 dp 分栏保护、首页双列阈值与跨断点路由；[SaltPrimitives.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/SaltPrimitives.kt) 提供 `SaltAction` / `SaltIconAction` / `SaltSearchField` / `SaltSegment` / `SaltSection` / `SaltNoteRow` / `SaltLinearProgress` / `SaltSegmentedReviewProgress` / `SaltCallout` / `SaltFeedbackBanner`。

