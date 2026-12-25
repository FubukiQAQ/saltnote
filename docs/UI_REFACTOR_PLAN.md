# SaltNote 桌面端与移动端 UI 重构方案

> **状态**　已于 **v1.0.1-RC**（Android `versionCode = 11`、`versionName = "1.0.1-RC"`，Desktop `packageVersion = "1.0.1"`，合并提交 `d259baa`）完成 A–G 全批次实现与双端构建/回归验证：Rust 工作区 `178 passed, 0 failed`、桌面端 `18` Bridge + `111` Compose（含 5 套新增回归测试）+ `4` `review-regression` 全部通过；Android ARM64 Release 未签名 APK 实测 **26,919,083 字节（25.67 MiB）**（低于 35 MiB 门禁），Debug APK `apksigner verify` v2 校验通过。真机 `connectedSmokeAndroidTest` 与真机深浅色人工截图待连接 ARM64 设备后补跑。
>
> **设计基线**　已选第三套字体方案，宋体标题、黑体正文、蓝色墨迹、纸色日间与炭灰夜间。起始代码基线为 `1e4f842`，Android 与 Desktop 共用 Compose Multiplatform。以下保留原设计提案与技术规范供后续迭代查验，配合 [Design Language 2.0 / v4 演进](DESIGN_SYSTEM_V2.md) 与 [v1.0.1-RC 发布说明](RELEASE_NOTES_v1.0.1-RC.md) 查阅。

## 01　改造决策与工程边界

**让用户打开就知道下一步做什么，写作时保住正文空间，复习时只做一次明确判断。** 桌面以常驻导航和按需打开的辅助面板支持多任务。手机以单列内容、固定主操作与临时底部面板支持单手操作。深浅模式只影响显示，保持同一份文档、同一个选区和同一张待评卡。

| 用户看到的变化 | 现有实现与差异 | 工程决策 |
|---|---|---|
| 今日、笔记、盐池、复习顺序一致 | 宽屏已有四项。窄屏仅今日、复习、笔记，`Hub` 被重定向到 `Home` | 接受定稿的四入口，移除窄屏强制跳转，保留旧快捷键绑定与同步、设置入口 |
| 首页先出现任务，再出现计划与最近笔记 | `TodayStudyPlanCard` 同时负责目标、预算、执行和周计划 | 抽出只读摘要与任务动作，保留原表单、冲突处理和排程调用 |
| 文档像教材，正文可直接输入 | `BasicTextField` 编辑 Markdown 源码，另有独立预览及双栏模式 | 一期统一排版、修复新建与布局。原型中光标与完整渲染混排的效果单独立项，避免引入第二份文档状态 |
| 复习只保留题目、进度和当前动作 | 工具区混合会话、测验、建卡和管理。现有“良好”为绿，“简单”为蓝 | 会话与管理分开。新稿按红、琥珀、蓝、绿映射 1–4，FSRS 数值、方向和提交语义不变 |
| 显示偏好跨启动保留 | `SaltAppState.darkTheme` 初始为 `false`，设置、宽屏按钮和命令面板直接赋值 | 新增设备级外观设置与统一解析入口，支持跟随系统、浅色、深色 |
| 辅助区域安静、内容层次清晰 | 大量胶囊、渐变图标、浮层和独立卡片 | 保留 Material 3 的输入、弹窗、焦点与语义能力。普通区域用间距和细线分组，渐变仅留在既有品牌资产或明确进行中的局部反馈 |

### 迁移量与风险

在 `commonMain` 的 `ui/components`、`ui/screens` 和 `SaltNoteApp.kt` 共 40 个 Kotlin 文件里，按源码文本匹配得到 `MaterialTheme.typography.` 534 处、`SaltContours.Pill` 249 处、`SaltFloatingPill(` 26 处、`LocalSaltCompactBottomBarInset.current` 10 处。统计含定义和重复引用，用来判断影响面。先给共享组件增加可选样式，再按页面迁移，避免一次改动让设置、画布、测验等页面同时变形。

- **复用**　`SaltNoteTheme`、`SaltTheme.colors/fonts`、`SaltAppState`、`StudyPlanState`、`MaterialStudyState`、现有渲染器与 Native Bridge。业务行为由原状态层处理。
- **新增**　只读页面展示模型、布局计算、语义色与排版角色。原型中的置顶、装饰插图、关联区和云状态均须核实数据能力，缺数据就省略对应内容。保留现有启动图标及品牌资源，原型的几何盐晶仅作为应用内标识候选。
- **边界**　首批不改 FSRS、同步协议、笔迹数据、Markdown 存储、导出与 PDF 原件。新建目标与私密显示需补数据契约，见第 07 节。浅色和深色同步交付，所有状态都有两套样式。

## 02　窗口、导航与空间分配

沿用 `resolveWindowTier` 的 600 / 960 dp 分界。设备类型只决定输入方式、返回键、系统栏等平台行为。宽度策略由窗口与**实际剩余空间**决定。下表是默认值，字体缩放或长文案装不下时优先收起辅助区。

| 窗口宽度 | 导航 | 今日 | 笔记与复习 |
|---|---|---|---|
| <600 dp · Compact | 四项底栏，内容高 64–68 + 系统安全区。图标 22，文字常显 | 单列，左右 16–22，计划摘要点开底部面板 | 进入文档详情或作答后用专用工具栏替换底栏。目录、关联、盐池用抽屉或底部面板 |
| 600–959 dp · Medium | 72 宽图标栏，保留工具提示、选中语义和侧栏展开按钮 | 单列为主，内容居中，计划按需展开 | 文档单栏优先，目录或盐池一次只开一个覆盖层。触摸设备沿用 48 热区 |
| 960–1199 dp · Expanded | 72 窄栏起步，手动展开 208–224，必要时覆盖内容 | 够宽时显示右栏，否则计划收成摘要 | 优先保留正文或请求的分栏，右侧辅助区按需覆盖。复习卡居中 |
| ≥1200 dp · Expanded | 224 常驻侧栏，可折至 72。全屏专注时收起 | 主区与 296–336 计划栏并排，列间距 32–48 | 右栏 268，正文首选 680–780、上限 780。复习工作区上限 872，题干上限 650 |

### 标准画面与断点算法

- **1440 × 920**　左 224 + 工作区 948 + 右 268。单栏正文 764 左右，两侧各约 92。全局栏 60，编辑工具栏 52，状态栏 36。左栏上方为品牌、搜索、四入口，下方为同步、回收站、设置、主题。文档树在“笔记”中替换左栏下半部的标签与最近项，避免再叠一列。
- **1280 × 820**　这是 `desktop/Main.kt` 的默认窗口。展开两侧后工作区 788，扣左右各 32 后还剩 724。首页计算 `主列 = 内宽 − 计划栏 − 间距`，当主列 <560 或计划栏 <280 时改为摘要。纵向不够时列表独立滚动，工具栏不滚走。
- **960 × 720**　当前展开导航预留 106，笔记栏约 308，盐池约 324，再扣 28 内边距和 12 分隔条，每栏仅约 91。新布局优先计算内容，默认左 72，右侧暂收，左右各 24 后可用 840，两栏各 414。打开右侧令可用宽度不足时采用覆盖层。
- **390 × 844 和 360 × 800**　标题栏 52–56，页面左右分别约 20 和 18。首页第一屏完整显示下一步与进度。编辑和作答固定底部动作，长内容在中间滚动。320 宽或横屏优先收起插图与低频按钮。

在 `DocumentContentBody` 实际分栏容器内读取 `BoxWithConstraints`。传入的 `W` 已扣掉常驻栏与外层边距。下式按每个窗格外宽至少 320、分隔条 12 计算，内部 16–24 留白包含在窗格内。先按模式尝试折叠次要面板，再执行分栏判断。

```text
available = W - 12
if requested == Split and W >= 652 and tier != Compact:
    lower = max(0.28, 320 / available)
    upper = min(0.72, 1 - 320 / available)
    effectiveRatio = clamp(savedRatio, lower, upper)
    effectiveMode = Split
else if requested == Split:
    effectiveMode = EditOnly if newDocument or editing else PreviewOnly
else:
    effectiveMode = requested
```

宽度不足时只改变 `effectiveMode`。拖拽才更新偏好。652 时固定 0.5，宽度恢复后重新应用原比例。左右栏显隐也分“用户想打开”和“当前可常驻”两种状态。正在输入时避免因窗口变化切换到只读预览。设置页继续使用自身可用宽度 720 dp 的分栏判断。

### 导航、键盘与返回

1. 新增 `SaltNavigationShell`，保留六个 `NavTab`。`Home / Notes / Hub / Review` 为两端可见顺序，手机 `Hub` 复用 `FragmentHubScreen(isWideScreen = false)`。首页移除重复的完整盐池时间线，仅留摘要和待处理数。同步仍是窄屏弹层，设置保留原分类与返回逻辑。
2. 将侧栏、底栏、命令面板与快捷键接入同一导航动作。窗口缩窄时 `Hub` 保持筛选、滚动和选中项。`Sync` 改为 `showCompactSyncModal`，记录底页与逻辑目的地，放宽后恢复。用户主动关闭后不再自动弹出。首次启动、`pendingLaunchRoute`、相机、语音和微复习仍按现有优先级消费一次。
3. 桌面保留 `Ctrl/⌘ + 1/2/3/4` 对应今日、笔记、复习、盐池，数字 3 和 4 沿用已有含义。`K` 搜索、`B` 收放全局栏、反斜杠切换笔记树、`Shift+I` 盐池抽屉、`E` 画布与文档切换均带平台主修饰键。快捷键提示从同一映射产生，Windows 显示 Ctrl，macOS 显示 ⌘。闭卷测验的既有拦截优先。
4. 返回顺序为输入法或弹窗 → 临时面板 → 专注模式 → 上一工作区 → 原列表锚点。`MaterialStudyHost` 保留阅读页码、缩放、回忆草稿与测验上下文。切主题、切窗口不触发导航。手机从今日进入卡片详情时保留“返回今日”路径。

## 03　字体与内容排版

标题使用 **Noto Serif SC**，正文与中文界面使用 **Noto Sans SC**。保留现有 Plus Jakarta Sans 处理拉丁界面与数字，JetBrains Mono 用于代码和显式源码模式。用 STIX Two Text 表现品牌字标和章节序号。原型已选的第三套排版是默认方案，阅读设置可选宋体正文。

### 字级清单

此表按默认缩放列出字号 / 行高，单位 sp。字重为设计目标。中文不继承现有大标题的负字距。标题约 +0.02 em，正文 0 至 +0.01 em，字标可收紧至 −0.035 em。切换深浅色沿用相同度量。

| 新增角色 | 字体与字重 | 桌面 | 手机 | 使用规则 |
|---|---|---|---|---|
| brand | STIX Two Text 690 | 28 / 34 | 26 / 32 | 仅 SaltNote 字标，配图标 28 / 24 |
| todayTitle | Noto Serif SC 700 | 39 / 52 | 34 / 46 | “今日”下划线为独立装饰，不参与朗读 |
| noteTitle | Noto Serif SC 655 | 36 / 50 | 27.5 / 39 | 笔记主标题，自然换行，编辑时不截断 |
| taskTitle | Noto Serif SC 655 | 30 / 42 | 24 / 34 | 首页下一步，长标题先让插图退场 |
| chapter | Noto Serif SC 650 | 23 / 33 | 20.5 / 30 | 二级章标题，序号用 STIX 斜体，蓝色 |
| question | Noto Serif SC 625 | 28–32 / 46–52 | 18–22 / 31–37 | 两三行居中。长题左对齐并允许滚动 |
| reading | Noto Sans SC 425 | 17 / 32 | 16.5 / 30 | 笔记、答案、长说明，窄屏可到 16 / 29 |
| readingSerif | Noto Serif SC 490 | 17.5 / 33 | 16.5 / 30 | 可选，只改变阅读内容，保留标题、控件和公式字体 |
| uiTitle | Noto Sans SC 600 | 16 / 23 | 15.5 / 23 | 列表标题、输入区标签、按钮 |
| uiBody | Noto Sans SC 450 | 14 / 22 | 14 / 22 | 菜单、普通操作和弹窗正文 |
| meta | 中文黑体 + Plus Jakarta Sans 500 | 12.5–13 / 19 | 12–13 / 18 | 时间、进度、标签，计数使用 `saltTabularNums()` |
| code | JetBrains Mono 400 | 14 / 23 | 14 / 22 | 代码块与源码选项，中文回退黑体 |
| mathDisplay | 公式渲染器 | 约 30 / 45 | 约 27 / 39 | 以上为视觉目标，按渲染后的基线与边界校准 |

### 字体接入与体积约束

1. 扩展 `SaltFontFamilies(ui, mono)`，新增 `headingCjk / bodyCjk / displayLatin`，另以 `SaltTextStyles` 暴露上表角色。`MaterialTheme.typography` 默认仍为控件体，长文和章节显式取角色。先改 `MarkdownRenderer`、文档、复习、首页，避免所有对话框标题都变宋体。
2. **桌面**　在 `desktopMain/resources/fonts` 管理经确认的字体及许可证，扩展 `cachedDesktopFontFamilies`。验证安装包内资源可加载，保留 `runCatching` 和系统后备。中英混排优先让中文与全角标点用同一套字形，英文数字单独用拉丁字族。不要按字符拆分输入框。
3. **Android**　在 `androidMain/res/font` 保留现有 UI / Mono，按 `R.font` 载入。先测现有 Release 包，再试正文用系统中文无衬线、随包给标题提供经过字形覆盖测试的宋体，或在大小允许时使用两套完整资源。缺字交给系统字体，简繁、日、韩依据界面与内容语言选择当地字形。若系统回退使字形不一致，列为需签样的差异，完整字库作为可选本地资源方案评估。
4. [CI](../.github/workflows/ci.yml) 与 [发布流程](../.github/workflows/release.yml) 都限制 Release APK ≤ **36,700,160 字节**。原型制作机上的两份 Noto SC 可变字库原文件分别为 17,773,244 与 25,129,160 字节，合计约 40.9 MiB。实际 APK 增量要比较同环境、同构建参数的产物。本次未重打 APK，剩余空间未知。网页示例字库只覆盖示例文本，不能充当用户笔记的完整字库。
5. 先在两端验证 425 / 490 / 655 是否真正加载。静态字体降级时分别对照 400 / 500 / 600 或 700 留样，检查实际字形、基线、段尾、字体体积和启动态，禁用重复造粗。对缺失字体、离线、罕见中文、emoji、长英文和繁中 / 日 / 韩混排做样本验证。
6. **数学排版单独验收**。原型的简式公式使用 STIX Two Text。产品 `SaltBlockMath` 与 `SaltRichInlineText` 已走 `latex-renderer` 和 KaTeX 资源。保留现有解析、基线、分数根号和失败回退，按 `formula` 调文字色，优先透明底，块级公式居中，编号靠末端，超宽可横向滚动。只有完整验证了数学符号覆盖和布局后才考虑更换公式字体。

## 04　深浅色语义表

界面代码以用途取色。以下是不透明 sRGB 目标值，源自两套定稿。少数相近的次级文字色已合并，补充了可辨识的控件描边。内容区域不用纯黑，细线不单独承担选中、焦点、失败等信息。

| 角色 | 浅色 | 深色 | 使用位置 |
|---|---|---|---|
| `paper` | `#FFFDF8` | `#191C22` | 工作区、编辑纸面 |
| `nav` | `#F5F4EE` | `#14171C` | 桌面侧栏 |
| `panel` | `#FCFBF6` | `#171A20` | 目录与关联区 |
| `dock` | `#F9F8F2` | `#1D2027` | 手机底栏、格式栏 |
| `subtle` | `#F3F2EB` | `#23272F` | 今日计划摘要、次级区域 |
| `reviewBase` | `#F8F7F1` | `#15181E` | 专注复习底色 |
| `card` | `#FFFDF8` | `#20242C` | 闪卡、关联卡 |
| `overlay` | `#FFFDF8` | `#222730` | 弹窗、底部面板 |
| `divider` | `#E5E3DA` | `#32363E` | 装饰分隔线 |
| `border` | `#D8D8D1` | `#393E48` | 内容边界、辅助卡片 |
| `controlLine` | `#80858D` | `#78869A` | 必须可辨的输入框与未选控件边界 |
| `title` | `#182637` | `#F1EFE8` | 宋体标题、重点 |
| `body` | `#273747` | `#D7DBE1` | 正文与答题解析 |
| `secondary` | `#566373` | `#AAB3C1` | 标签、信息说明 |
| `tertiary` | `#636E79` | `#96A0B1` | 次要时间、状态 |
| `primary` | `#1C55BD` | `#91B5FD` | 主按钮底色 |
| `onPrimary` | `#FFFFFF` | `#101F38` | 主按钮前景 |
| `link` | `#1C55BD` | `#92B6FF` | 蓝色墨迹、焦点、文字操作 |
| `selected` | `#E2EAF8` | `#25344F` | 导航选中背景 |
| `onSelected` | `#184EA9` | `#92B6FF` | 导航选中文字 |
| `success` | `#176357` | `#83CDB6` | 已完成、答案结论 |
| `error` | `#AA4340` | `#F5A7A0` | 错误提示与危险操作文字 |
| `note` | `#FBF3DC` | `#342D23` | 符号约定、提醒 |
| `onNote` | `#78531D` | `#F0C985` | 提醒标题与图标 |
| `formula` | `#162B44` | `#E3EAFA` | 数学正文 |
| `axis` | `#2C425E` | `#B0C2DB` | 示意图轴线 |
| `curve` | `#2056B8` | `#86B0FF` | 主曲线、方向箭头 |
| `caution` | `#946019` | `#EFC57E` | 待处理、需关注 |
| `progressDone` | `#2E766C` | `#67BAA9` | 已复习段 |
| `track` | `#E1E3DE` | `#393F49` | 未完成轨道 |

### 评分与反馈

每格依次为文字、底色、边框。所有语言都保留文字标签。键盘数字与 `submitMicroCardRating` 的参数严格对应。滑动只在已揭示答案且开启原有手势选项时生效。

| 值与标签 | 浅色 | 深色 | 手势 |
|---|---|---|---|
| 1 · 重来 | `#AA4340` / `#FCEDEA` / `#EFCFCA` | `#F5A7A0` / `#392729` / `#673D3D` | 左滑 |
| 2 · 困难 | `#946019` / `#FCF2DC` / `#ECDCBA` | `#EFC57E` / `#372F22` / `#655030` | 仅按钮或键盘 |
| 3 · 良好 | `#1F58A9` / `#E9F0FB` / `#CDDDF5` | `#A2C5FF` / `#223351` / `#395680` | 右滑 |
| 4 · 简单 | `#1A6D57` / `#E5F3EC` / `#C2DFD0` | `#89D5BB` / `#1C352F` / `#305F50` | 上滑 |

- **品牌与状态分离**。所有主操作使用 `primary`，正确和完成使用 `success`。`energyEmerald` 继续表达完成或执行状态，评分组件统一读取 `ratingGood* / ratingEasy*`。连同滑动边框、悬浮预判、键帽和建议评分一起迁移，避免同一动作出现两种暗示。
- **高亮与选区**。知识点仅标记字身下半部，浅色叠 `#FAE6A5` 64%，深色叠 `#A57A30` 57%。文本选择使用蓝色整行高亮和系统手柄。重叠时优先保证选区可见。Compose 写颜色常量时注意 ARGB 顺序。
- **图解**。默认纸面透明，轴线 1–1.5 dp、主线 2–2.5、辅助虚线 1。网格用 `axis` 的 12–18% 透明度，区域用斜线和蓝色低透明填充。曲线加端点、方向箭头与字母标记。缩略图保留主形状，取消过密文字。用户图片、PDF 和手写原色不套全局反色滤镜。
- **材料映射**。`ColorScheme.background / surface → paper`，`onSurface → title`，正文显式取 `body`，`onSurfaceVariant → secondary`，`primary / onPrimary` 对应同名角色，`primaryContainer / onPrimaryContainer → selected / onSelected`，`outline / outlineVariant → controlLine / divider`。`SaltExtendedColors` 继承卡片、笔迹、图表、评分、提示等额外语义。给 `error / onError` 成对指定值并测对比度，危险实心按钮浅色用白字，深色用 `#191C22`。

### 文字与图形的可读性

下表以不透明前景和背景的相对亮度计算对比值，目标沿用项目文字 4.5∶1，并将关键图形和控件轮廓的项目验收线设为 3∶1。比值显示两位小数，判断用原值。透明叠层、焦点、图片上的标签与实际抗锯齿需另验。

| 前景 / 背景 | 浅色 | 深色 | 最低目标 |
|---|---:|---:|---:|
| `title` / `paper` | 15.06 | 14.83 | 4.5 |
| `body` / `paper` | 11.98 | 12.28 | 4.5 |
| `body` / `card` | 11.98 | 11.19 | 4.5 |
| `secondary` / `paper` | 6.03 | 8.07 | 4.5 |
| `tertiary` / `nav` | 4.72 | 6.81 | 4.5 |
| `secondary` / `overlay` | 6.03 | 7.09 | 4.5 |
| `onPrimary` / `primary` | 6.81 | 8.02 | 4.5 |
| `link` / `paper` | 6.70 | 8.42 | 4.5 |
| `onSelected` / `selected` | 6.43 | 6.15 | 4.5 |
| `onNote` / `note` | 6.21 | 8.67 | 4.5 |
| `formula` / `paper` | 14.12 | 14.15 | 4.5 |
| `success` / `card` | 6.98 | 8.42 | 4.5 |
| `error` / `paper` | 5.76 | 8.87 | 4.5 |
| `againFg` / `againBg` | 5.14 | 7.30 | 4.5 |
| `hardFg` / `hardBg` | 4.78 | 8.14 | 4.5 |
| `goodFg` / `goodBg` | 6.05 | 7.21 | 4.5 |
| `easyFg` / `easyBg` | 5.45 | 7.69 | 4.5 |
| `controlLine` / `paper` | 3.65 | 4.61 | 3.0 |
| `curve` / `paper` | 6.70 | 7.86 | 3.0 |
| `progressDone` / `track` | 4.14 | 4.63 | 3.0 |
| `link` / `track` | 5.27 | 5.23 | 3.0 |

## 05　主题状态与系统适配

现有 `SaltNoteTheme(darkTheme = state.darkTheme)` 已提供合适的单一入口。保留它，由一个设备级外观状态生成最终布尔值。以下命名为提议，代码用于说明状态关系。

```kotlin
enum class AppearanceMode { System, Light, Dark }
enum class ReadingFace { Sans, Serif }

data class AppearancePrefs(
    val mode: AppearanceMode = AppearanceMode.System,
    val reading: ReadingFace = ReadingFace.Sans,
)

fun AppearanceMode.resolve(systemDark: Boolean): Boolean = when (this) {
    AppearanceMode.System -> systemDark
    AppearanceMode.Light -> false
    AppearanceMode.Dark -> true
}
```

| 触发 | 新行为 | 验收 |
|---|---|---|
| 首次启动 | 默认跟随系统、黑体正文。现有模型没有保存深色偏好，无值时按首次策略处理 | 启动背景、系统栏、首个可交互帧一致，深色冷启动无整页白闪 |
| 设置 → 外观 | 将 `SettingsSections` 的二值开关替换为“跟随系统 / 浅色 / 深色”单选组，正文样式另设一组 | 显示选中项，跟随时显示当前有效模式，重启后保留 |
| 桌面太阳 / 月亮、命令面板 | 共用 `toggleAppearance()`，从跟随态快速切换会显式选择相反模式 | 图标提示写明将切换到哪种模式，可一键回到跟随 |
| 手机 | 今日顶部通过品牌或更多菜单进入外观，笔记与复习的更多菜单可快速切换，设置页也能恢复跟随 | 切换不销毁输入、媒体、阅读或评分状态，屏幕阅读器可发现入口 |
| 系统主题变化 | 跟随态更新，手动态保持。Android 同步状态栏与导航栏明暗图标。桌面验证运行时系统监听 | 读取系统信号不可用时沿用上次有效值，首次无值用浅色，保留手动选择 |
| 本地保存失败 | 当前会话保留选择，提示“外观仅在本次使用中生效”，可重试 | 不触发同步、库切换或文档保存错误，不覆盖其他设置 |

**持久化建议。** 新增 `AppearanceStore`，在 `PlatformHooks` 对接设备本地存储。Android 用应用级偏好，桌面用应用配置目录或用户偏好。应用初始化读取并缓存，两端使用相同键名 `appearance.mode`、`appearance.reading`，损坏值回退默认，连续操作按最后一次写入。`LocalUiPrefsDto` 和 Rust `LocalUiPrefs` 当前都没有主题字段，且由当前库的 client 管理。外观独立存放可以避免切库时改色，也避免纯视觉改造牵动桥接协议。

**实现约束。** 用 `MaterialTheme` 与现有 `CompositionLocal` 分发语义色、字体与形状。保留 `SaltAppState` 实例，禁止用主题值作为整个 App 的 `key`。只让读色的画刷、公式主题、带底色的缩略图和系统栏失效。转场可用短淡入，首次实现可直接切换，不能用截图覆盖输入层。Android 核对 `MainActivity.enableEdgeToEdge()`、IME、横屏和手势导航。组件在弹窗、剪贴板预览、全屏 PDF 与设置内均须使用相同有效主题。

## 06　组件规范与交互规则

### 间距、形状与层级

以 4 dp 为基础步长。图标与文字间 6–8，同行控件间 8–12，内容块内 12–16，区块间 24–32，大区间 40–48。常驻区域无投影。浮层使用边框和不透明底，必要时加轻微阴影。定稿中的模糊遮罩在 Compose 改用单色遮罩，沿用 [V2 的渲染约束](DESIGN_SYSTEM_V2.md)。

| 形状角色 | 圆角 dp | 使用位置 |
|---|---:|---|
| micro | 4 | 键帽、数字徽标、标签色点以外的小矩形 |
| control | 6–8 | 行选中态、主次按钮、输入、工具按钮 |
| block | 8–10 | 计划摘要、符号约定、缩略图、关联条目 |
| study | 12–14 | 一张主闪卡、重要独立内容 |
| overlay | 桌面 14–16，手机上角 20 | 弹窗、底部面板、浮动目录 |
| pill | 高度的一半 | 状态短签、开关、头像、特定手势提示。普通动作使用 control |

保留 `SaltContours` 旧值到旧页面迁移完毕。新增形状角色逐个替换旧 `Pill` 用途，避免影响画笔选色、手写和高密度工具。可点击范围与视觉高度分开。桌面精确指针可见动作最小 32，触摸设备独立热区至少 48 × 48，热区之间不重叠。图形一般 18–20 / 20–24，图标加文本时只有一个语义节点。

### 共用组件清单

表中 D / M 表示桌面 / 手机。组件名是目标 API，右栏列出改造入口。页面传递状态和回调，组件内部不访问数据库、不发起网络任务。

| 组件与用途 | 尺寸和外观 | 状态与交互 | 改造入口 |
|---|---|---|---|
| `SaltAction` 主、次、文字、危险 | 主按钮 D 40–44 / M 48–52，水平内边距 16–20，角 8 | 单区一个主动作。加载保留宽度并禁重入。危险动作显示具体宾语 | `SaltControls.kt`，收敛散落的 Button |
| `SaltIconAction` 图标操作 | D 32–36 / M 48，图标 18–22 | 悬停提示、键盘焦点、按下、选中、不可用均有样式与名称 | `SaltCompactSurface` 与 IconButton |
| `SaltNavItem` 导航 | D 40 高，间隙 4，M 四等分，高 64–68 | 选中底色或指示线 + 字重 + selected。角标读成“盐池，3 项待处理” | `FloatingRailNavItem`、`FloatingCompactNavPillItem` |
| `SaltSearchField` 搜索 | D 36 / M 48，内边距 12，角 8 | 空、输入、清除、加载、无结果和失败。Esc 先关弹层并还焦点 | `SaltCommandPalette`、`updateSearchQuery` |
| `SaltSegment` 模式切换 | D 32–36 / M 48，手机下划线 2 | 单选语义，方向键移动，选中状态可读。长文案进菜单 | 模式栏与 `DocumentLayoutModePill` |
| `SaltSection` 分区 | 普通列表无外框，区标题与右侧动作同基线 | 可折叠项朗读展开状态。整行触发与独立菜单分离 | `SaltTonalSection`、`SaltSectionHeader`、`SaltHairlineDivider` |
| `SaltNoteRow` 最近笔记 | D 84–92 / M 76–88，缩略图约 80 × 58 / 64 × 50 | 标题优先，次行类型与路径，时间可下移，私密内容统一遮蔽 | `RecentNoteFlatRow` 等共用视觉 |
| `SaltProgress` 确定 / 不确定 | 高 4–6，数字等宽。复习分段间隔 3–4 | 数值、已完成和当前段均有语义。仅未知时长的任务显示不定进度 | `SaltEnergyProgressBar` 及计划、复习进度 |
| `SaltToolStrip` 编辑工具 | D 48–52 / M 52–56。分隔线高 16 | 不够宽时低频动作进更多菜单，溢出前后选区和焦点不丢 | `MarkdownQuickFormatStrip`、`DocumentHiddenToolsMenuButton` |
| `SaltCallout` 正文批注 | 左线 3，内边距 12–16，图标与标题对齐 | 知识点、警告、错误有图标与名称，长公式允许独立滚动 | `CalloutBlockCard`、`SaltBlockMath` |
| `SaltReviewCard` 与 `RatingBar` | D 内容区上限 872 / M 左右各 14–18，评分高 52–56 | 揭示前后操作区位置稳定，数字、点击与手势走同一提交入口 | `MicroReviewWorkspace`、`ReviewRatingButton` |
| `SaltPane` 辅助面板 | D 常驻 268–312，M 底部面板或全屏，顶部拖柄 | 目录、关联、盐池三选一，Esc / 返回 / 遮罩关闭，焦点回到触发器 | `VaultSidebar`、`SaltTrayDrawer`、设置与资料弹层 |
| `SaltField` 表单 | 桌面最小 40，手机 48–56，帮助或错误文本另起行 | 持久标签，报错指向字段，保留草稿。单选与开关整行可点 | `SettingsControls.kt`、新建和目标对话框 |
| `SaltFeedback` 状态 | 行内提示优先。短通知位于底栏或键盘上方 | 加载、内容为空、失败、离线、冲突、只读、成功有独立文案和恢复路径 | `SaltEmptyState`、`AutoSyncStatusPill`、Snackbar |

### 状态、动效与可访问性

- 同一控件状态按 **不可用或忙碌 → 按下 → 悬停 → 默认** 解析，选中底层和键盘焦点独立叠加。桌面悬停用正文色 5–8% 覆层，按下 10–12%。主按钮浅色悬停 `#114299`，深色 `#ACC9FF`。焦点用 2 dp `link` 外环与 2 dp 隔离带。不可用时保留文字，说明不可用原因。
- 普通行用 `clickable`，导航与分段用 `selectableGroup / selectable`，开关行用 `toggleable`。图形装饰不重复朗读。关键状态同时有文字或形状。键盘按自然阅读顺序，关闭弹窗恢复焦点，触摸区域不依赖隐藏的 hover。
- 复用 `SaltMotion` 的 180 ms 状态变化、240 ms 面板进退。保留 420 ms 的任务收尾用于已有反馈。空闲时无循环动画，录音、同步和流式任务结束即停止。减少动效时取消扫光、缩放和翻转。`SaltEnergySurface` 默认关闭常驻光晕，`SaltFacetIcon` 可切换单色，`SaltLuminousOrb` 仅指示真实状态。
- 保留 `energyForHaloPreset` 和五组 Energy Pair 的既有语义与测试。`SaltSpectrumAccentBar` 收到品牌介绍或引导。普通导航、工具条和列表不铺多色渐变。

## 07　今日、学习计划与盐池

### 首屏按任务排序

| 位置 | 桌面 | 手机 | 数据与动作 |
|---|---|---|---|
| 顶部 | 搜索位于侧栏，工作区显示路径、同步状态、速记、新建 | 品牌、搜索、加号。加号打开既有采集面板并补“新建笔记” | `showCommandPalette`、`showMobileCaptureSheet`、`showGlobalNewPageDialog`，保留文字、拍照与语音隐私开关 |
| 第一优先 | 今日与日期、下一步、元信息、唯一主按钮，右侧可放轻量图解 | 日期靠右，按钮在标题下，插图不挤压文案 | `studyPlanState.dayPreview`、`unfinishedExamAttempts`、`dueCards`。优先调用 `executePlannedTask`，避免绕过任务证据 |
| 第二优先 | 右栏一周、进度、最多三条任务，“全部计划”打开详情 | 进度摘要一行加进度条，点击展开计划与预算 | `completedSeconds / totalBudgetSeconds`，分母为零显示“未安排”，进度条限制在 0–1，超额用文字保留 |
| 继续工作 | 左侧最近笔记 4–6 项，右侧盐池 2–3 项，最近卡片并入复习入口 | 默认三篇最近笔记，全部笔记与盐池单独进入 | `recentPagesForHome`、`recentCardsForHome`、`inboxItems` 过滤待处理。禁止跨库复用缩略图 |

**下一步决策。** 先判断闭卷和当前活动是否要求恢复，再按可继续测验 → 排程中的 InProgress 或 Pending 任务 → 有到期卡时开始微复习 → 继续最近笔记 → 新建笔记选择一项。排程任务沿用返回顺序，估时与数量从任务或真实会话取得，未知时省略。没有计划时提供一次“新建学习目标”，避免顶部、空卡和弹窗同时出现。首页插图可用静态本地学科矢量、已有可公开缩略图或无图布局，无需为渲染触发模型推理。

**状态拆分。** 新增 `HomeUiState`，从现有状态派生 `nextAction / planSummary / recentNotes / inboxPreview`。首次加载保留标题与操作骨架。刷新失败时保留上次安全摘要、显示重试与更新时间。无目标和全部完成分别给创建与回顾。`StudyPlanState.isLoading / errorMessage` 不能折叠成同一空态。中文任务由类型和数量本地化组合，保留用户自写标题。预算调整、周预览、延期、跳过、冲突处理、补记和目标管理进入计划详情。

### 目标数据的发布前置条件

以下两项来自已有 `1e4f842` 界面评审，当前源码仍有相应路径。本次核读了实现，未重新操作真实笔记库。

1. **筛选时保护私密名称**。`StudyPlanComponents.kt` 第 279–286 行遍历所有目标，却从当天 `goalBudgetShares` 推断私密性。未参与预算的目标可能显示原名。新增按目标 ID 提供的权威安全摘要，视图只消费安全标题。状态未确定、首次加载或失败时使用“已隐藏的学习目标”。若本地 DTO 缺标志，先补本地查询，再开放敏感摘要。测试全部 → 公开 → 全部、非活跃日、跨库与失败，语义树、搜索、提示和缩略图也不得暴露原名。
2. **保存不丢学习范围**。第 689–708 行从所选页面和资料 ID 重建范围。编辑时以原始 `StudyGoalScopeDto` 为基础做增删，保留 `Tag`、`Material.sourceHash` 和 `ranges`。当前表单不可编辑的范围仍展示摘要并完整保留。保存后重读，未改范围应逐项相等。只改预算或名称也适用。
3. **加入目标时确认去向**。`StudyPlanState.addScopeToActiveOrNewGoal` 现取首个活动目标。零个时显示预填表单，一个时显示安全目标名，多个时展示选择器并预选当前筛选项。列表支持搜索全部来源，已选项置顶，保留暂停、已完成和归档入口。

### 盐池与快速采集

`FragmentHubScreen` 作为独立页面复用，`InboxTimelineCard` 继续提供类型、归档、隐私、处理中、播放、转入和删除。桌面可从笔记打开 `SaltTrayDrawer`，手机以单一面板选择目标。采集后原页面与滚动位置不变。失败保留文本和隐私开关。同步、富化失败时明确重试对象。私密内容沿用既有网络限制。Android 分享、桌面小组件、相机和语音快捷入口均回归。

## 08　笔记编辑器、画布与资料夹

### 桌面

1. 左侧常驻一列。进入笔记后提供树、最近与标签，选中对象与 `activePage` 同步。子文档超过一个时出现 `DocumentTabStrip`。置顶若未接入真实存储则用最近访问替代。同步和设置始终有可达入口。
2. 顶部为面包屑、本地保存状态、文档 / 画布 / 资料夹、专注与更多。编辑工具独占第二行。保存中、仅本地已保存、同步中、离线、失败分开呈现。成功必须来自实际写入结果，失败保留草稿与重试。
3. 正文区以标题、日期标签、正文、公式、批注和内嵌画布组成。已有 Markdown 的首个一级标题与页面标题相同时只在阅读展示层去重，保留原字符串和原始偏移。不同标题照常显示。标题、图片和附件保留原有操作。
4. 右栏“目录 / 关联”使用 `parseDocumentOutlineHeadings`、已有资料关联、反向链接和卡片来源。点击标题定位，点击来源走现有资料工作区。切到盐池时替换右栏并保留上个页签，关闭后还原。空目录提示添加标题，空关联不显示虚假数量。

### 手机

| 场景 | 布局、优先级与返回 |
|---|---|
| 笔记列表 | 保留底栏，提供搜索、标签、创建与最近笔记。明确区分“进入列表”和“打开上次文档”，从首页点文章直达正文 |
| 文档阅读 | 单行返回 / 模式 / 更多，标题占独立行。底部提供目录、编辑、关联与盐晕。进入详情后隐藏全局栏 |
| 新建学习笔记 | `createNewPage` 已写入初始标题。新增一次性新建意图，页面加载完进入 EditOnly，光标放到标题后的正文，自动聚焦一次。已有笔记尊重布局偏好 |
| 正在编辑 | 底部保留目录、Aa、粗体、列表、公式、插图、盐晕。按实际热区计算容量，放不下先将插图、公式等移到更多。320 宽时主行最多六个 48 dp 目标，含更多入口 |
| 输入法展开 | 与 IME 同步移动工具栏，保证光标和当前行露出。字号放大或横屏先收低频工具。收键盘、打开目录、切换颜色不会重置输入法组合区和未保存选区 |
| 画布与手账 | 当前 Compact 使用 `CompactCanvasPreview`，保留缩放、平移、切换画布与打开盐晕。创建前说明窄屏为浏览模式，可选可编辑文档。移动手写引擎属于独立功能 |
| 资料夹 | 区分本笔记资料与全部资料。缺失链接引导重新绑定，返回阅读器恢复页码、缩放和选中引用 |

### 编辑链路与底部占位

- **一期**　保持 `TextFieldValue → onMarkdownChange → 现有草稿与保存流程`。`DocumentContentBody` 当前对编辑器强制 `fonts.mono`。增加“正文编辑 / 等宽源码”样式，前者使用 reading，后者保留 Mono。普通编辑仍可见 Markdown 标记，完整标题、公式和图解由 `DocumentPreviewPane` 展示。`Aa` 同时提供阅读字体和段落格式，这两组操作分别修改显示偏好与文档内容。
- **增强项**　若要让光标直接出现在排好版的段落内，先试验按块定位与活动段源码编辑。必须验证源文 UTF-16 偏移、组合输入、跨块选择、复制粘贴、撤销、材料链接、盐晕选区及画布嵌入。验证通过再开放，始终保留 EditOnly / PreviewOnly / Split。增强项不阻塞主题迁移。
- **单一占位来源**　`SaltNoteApp` 现按 84 dp 加导航栏高度传入 `LocalSaltCompactBottomBarInset`。改为按可见栏实测。全局底栏、编辑栏、作答栏互斥。若浮在内容上方，底部占位 = 可见动作栏净高 + max(IME，系统导航) + 内容末端空隙。若 Scaffold 已经扣除同一高度，子树只消费尚未扣除的部分。Snackbar、滚动末项、抽屉和选择手柄共用同一结果。
- **画布与图像**　文档内嵌笔迹保留现有主题适配与荧光透明度。独立画布分别验证 `Auto / SaltWhite / WarmIvory / KraftPaper` 及四种纹理，切主题只更新显示画刷，保存和导出的笔迹 ARGB 保持原值。PDF 正文与用户图片默认保真，夜间主题只覆盖阅读器外框、按钮、批注控件。

## 09　闪卡复习与学习工作区

### 两端的作答路径

桌面上方显示任务范围、`当前序号 / 总数`、约剩时间与分段进度。主卡下方固定揭示按钮或四档评分，卡内滚动。手机以返回、卡片列表和更多替换常规标题栏，底部按钮始终可见。将当前 `0.65 / 0.35` 固定权重改为先测底部动作，再把剩余高度给主卡，解决矮屏空白和长题裁切。

| 会话状态 | 画面与允许动作 | 状态来源及保护 |
|---|---|---|
| 准备 / 加载 | 显示范围与预算，保留取消或返回 | 沿用 `isBuildingReviewSession`。切换主题、折叠栏或重组不可再建会话 |
| 待回忆 | 题图、问题、查看提示、自我解释、显示答案 | `microSessionPlan.cards[microSessionIndex]` 安全取值。未揭示不向语义树放入答案，提示按需请求 |
| 自我解释 | 展开输入与反馈，可收起继续回忆 | `ActiveRecallTools` 复用 `feynmanInput` 和提示逻辑，输入时不拦截空格、回车和数字 |
| 已揭示 | 缩短题干区，答案结论用绿，解释用正文色。来源存在时可回看 | `currentCardRevealed`、`activeSlicePreviewCard`、真实笔记或 `openCardMaterialSource`。返回后恢复原卡与翻面状态 |
| 评分提交 | 锁住四个动作，指明所选档位。失败留在原卡并允许重试 | 共用 `submitMicroCardRating`、现有提交锁和计划任务操作标识。公开只读提交状态供按钮禁用。持久化成功才推进 |
| 已完成 / 无卡 | 显示本次完成量、返回今日和可选追加。无卡时去全部卡片 | 区分无到期卡、范围无结果、加载失败与 `isMicroSessionFinished`，保留难卡治理和继续计划 |

- 按现有 `microSessionIndex` 计算已完成数，当前序号为索引加一，结束后封顶。剩余分钟用 `estimatedSeconds` 与剩余比例粗估，标“约”。数据未知不显示。卡多时聚合为连续条并保留具体数字。无估计的新卡显示“新卡”。
- 桌面保留 Space / Enter 揭示和 1–4 评分。会话有焦点且无输入、弹窗、修饰键时接管，避免 Ctrl+数字同时评级。手机按钮与可选滑动并存。将目前像素阈值集中到同一个按密度换算的判定函数，预判与松手提交复用结果。大字放不下时改 2 × 2 排列，四种评分均可直接触达。
- “全部卡片”收纳新建、搜索和管理。会话设置收纳 3 / 5 / 10 分钟、精力与救援模式，实际选项复用当前值。测验和错题在两端均有固定“更多学习”入口。600 dp 中文和 720 dp 英文优先收起低频动作，禁止保留零宽可点节点。

## 10　其他页面与跨端一致性

| 模块 | 改造重点 | 不能丢的能力 |
|---|---|---|
| PDF 与资料 | 翻页组优先测量，前后各留 48，页码可点。窄屏把缩放、目录和关联移入二级面板 | 360 / 390 宽的多页跳转、缩放、手写批注、重绑、阅读位置恢复与资料范围 |
| 画布与盐晕 | 工具按选择、书写、颜色、历史、更多分组。侧栏收起时保留可达把手 | 手写与平移区别、图层、纸张、压感、撤销、盐晕预设和流式取消 |
| 学习地图与回忆 | 主图区保留画布，筛选和详情变辅助面板。空态解释可执行条件 | 资料页范围、掌握度、反向链接、回忆尝试和草稿 |
| 测验与错题 | 题干沿用 reading，导航与提交区固定。错题可按资料范围收窄 | 闭卷禁用的搜索、命令、侧栏和资料入口继续拦截，未完成测验可恢复 |
| 设置与同步 | 分类栏与表单复用 `SettingsSelectRow` 一类的交互模式。表单保留字段帮助和当前状态 | 改变窗口不丢未保存内容。区分本地已保存、同步待处理、冲突和失败。二维码与配对说明可读 |
| 历史、备份、回收站 | 时间与大小使用等宽数字，恢复和永久删除分区，确认弹窗明确对象与后果 | 恢复预检、错误定位、失败后回到原对象，敏感路径和标题沿用隐私策略 |
| 系统入口 | Android Glance 小组件以对应深浅色对齐，不依赖 Compose 局部主题。快捷设置磁贴遵循系统 | 分享、录音、拍照、微复习入口、通知与权限拒绝后的回退 |

**文案与国际化。** 使用 `SaltStrings` 与 `SaltV10RcStrings`，保留简体、繁体、英文、日文、韩文和系统选择。首页的“今日”与盐池标签分别取独立字符串，避免沿用合并后的“今日中枢”。中文操作用“开始复习”“显示答案”“打开原笔记”等短动词。图标按钮有本地化名称。剩余时间、数量、日期与快捷键按语言和平台生成。长标题在列表最多两行，可进入详情查阅全文。表单错误、范围和不可逆操作不截断。

## 11　实施顺序与验收

建议分批合并，每批都可单独验收。编号用于拆分开发任务，未给出团队人数、设备与发版日期，故不承诺工期。

| 批次 | 交付件与依赖 | 通过条件 |
|---|---|---|
| A · 基线与数据保护 | 固定同一临时库，录制现有两端路径。验证目标隐私与范围往返，先测发布包体积、字体和公式 | 安全标题与保存测试通过，得到两套基准截图和字体选择记录。数据修复可与 B 并行，必须先于新版目标入口发布 |
| B · 主题与样式 | 增加外观存储、字体角色、色板、组件样本页和形状。保留旧接口兼容 | 双主题冷启动和实时切换通过，颜色对比、字体后备、设置持久化、旧 V2 测试通过 |
| C · 导航与布局 | 在 B 上替换全局栏、四入口、同步弹层和底部占位。提取纯函数测试宽度与路由 | 599/600、959/960 来回缩放，盐池筛选、选区、返回目的地、任务不丢 |
| D · 今日与盐池 | 在 A、C 上拆出下一步、计划详情和统一采集 | 360 × 800 首屏主按钮完整，失败可重试，无重复引导，私密速记和真实任务继续有效 |
| E · 笔记工作区 | C 后改面板互斥、输入与预览、工具条和目录。与 F 可并行 | 新笔记直接输入，960 宽分栏不挤压，选区发送和保存重试正确，画布笔迹无损 |
| F · 复习与阅读 | C 后迁移会话、评分、卡片管理、PDF 工具栏 | 四档事件一致，弱网或写入失败不跳卡，所有宽度能打开设置、新建和翻页 |
| G · 覆盖与收尾 | 迁移其余学习工作区、设置、系统入口，回查硬编码色与胶囊用法，更新 V2 文档索引 | 包体、功能、无障碍和双主题截图签收后再清理临时兼容代码 |

**回退策略。** 开发期可加内部 `useNewShell` 和按页面的样式开关，和用户的外观偏好分开。一次只挂载一棵页面树，避免重复启动任务、写入或持有焦点。布局回退时复用同一个 `SaltAppState`，保留原数据、主题偏好与文本。隐私和保存修复独立保留。清理兼容层前检查 `SaltContours.Pill`、`SaltFloatingPill`、`Color.White / Black` 的剩余用途，用户画笔色与二维码等必要例外单列。

### 测试矩阵

| 范围 | 样本 | 预期与验证方式 |
|---|---|---|
| 桌面窗口 | 800 × 720、960 × 720、默认 1280 × 820、1440 × 920、1920 × 1080 | 验证窗口最大化、125% / 150% 缩放、多栏开合与键盘全程操作。截图记录实际内容宽度 |
| 窄屏与平板 | 320 × 640、360 × 800、390 × 844、412 × 915、600 和 720 宽、手机横屏 | 在 Compose 窄窗先测，Android 真机再验系统栏、返回、手势、IME、长按选择、触控笔和旋转 |
| 边界单测 | 窗口 599/600、959/960。内容区 651/652/653，偏好比例 0.28、0.5、0.72 | 651 单栏，652 两栏各 320，653 没有一栏小于 320，放大恢复原偏好 |
| 样式与字体 | 两主题、系统跟随、五种语言，字体比例 1.0 / 1.3 / 2.0，缺字体、长公式、无图 | 默认字号下比对原型，放大后允许换行、改列与滚动，动作和状态仍可读。色值通过第 04 节测试 |
| 真实流程 | 冷启 → 速记 → 转入笔记 → 编辑 → 资料 / 卡片 → 复习 → 返回 → 重启 | 切主题和跨断点后草稿、卡片、滚动与来源不丢。模拟保存失败、权限拒绝、空库、冲突与离线 |
| 隐私与辅助功能 | 私密目标、闭卷测验、TalkBack、Tab / Shift+Tab、仅键盘 | 安全标题、焦点返回、单次朗读、可见边界大于零，禁用动作不可通过快捷键绕开 |
| 性能与体积 | 同一设备和样本库，改造前后比较首帧、长文滚动、翻卡、打开 PDF 与主题切换 | 记录中位数与 P95，建议超过基线 10% 就排查。空闲无循环动画，Release APK 不超过字节上限 |

### 开发验收脚本

- **必须留样**　桌面与手机 × 浅深两态 × 今日、笔记、待回忆、答案共 16 张。补录空库、加载失败、键盘展开、目录、计划面板、同步冲突、私密筛选及 200% 字号。测试库使用可公开示例内容。
- **必须断言**　同一控件可见、宽高非零、关键部分在可用视口内、可点击且触发一次。截图不足以判定焦点、写入、隐私或 FSRS 事件是否正确。每个版本记录字体实际选用、主题和窗口尺寸。
- **复用测试**　`SaltUiComponentsTest` 保留 Energy 对比度、预设映射、字体与内嵌画布用例。`SaltNoteAppInteractionTest` 保留私密速记、设置草稿、选区盐晕用例。`SaltAppWorkflowTest` 复核提交失败和计划进度。`PdfReaderUiTest`、`SaltV10RcUiTest`、`SettingsV071RegressionTest` 追加尺寸与主题组。Android `AndroidShareWorkflowTest` 覆盖分享入口。
- **新增测试建议**　`AppearanceResolverTest`、`WindowPolicyTest`、`HomePrivacyAndScopeTest`、`ReviewActionsBoundsTest`、`ThemeSwitchPreservesDraftTest`。沿用 [CI 工作流](../.github/workflows/ci.yml) 的构建与测试任务，额外的 review-regression 组必须单跑。以下是开发阶段命令，本次文档交付未运行客户端构建。

```powershell
.\gradlew.bat :app:nativeBridge:buildRustDesktop :app:nativeBridge:generateUniFFIBindings :app:nativeBridge:desktopTest :app:composeApp:desktopTest :app:composeApp:desktopMainClasses --console=plain
.\gradlew.bat :app:composeApp:desktopTest -PsaltnoteReviewRegressions --console=plain
.\gradlew.bat :app:nativeBridge:buildRustAndroidArm64 :app:androidApp:assembleDebug :app:androidApp:assembleRelease :app:androidApp:assembleSmokeAndroidTest --console=plain
```

安装并运行 Android 测试仍需对应 SDK、NDK 和设备。生成测试 APK 只证明打包成功。回归通过时再在发布构建环境记录最终 APK 字节数。

## 12　代码索引与完成标准

下表链接指向现有工程，供拆分变更与评审时查找。相对路径从 `docs` 目录起算。架构与模块关系见 [ARCHITECTURE.md](ARCHITECTURE.md)。

| 范围 | 当前文件 | 重点 |
|---|---|---|
| 全局外观 | [SaltNoteTheme](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/theme/SaltNoteTheme.kt) · [SaltMotion](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/theme/SaltMotion.kt) · [SaltAppState](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/SaltAppState.kt) | 新增 AppearancePrefs、SaltTextStyles、色板、表面与外观动作，保留现有 Theme 签名 |
| 双端入口 | [PlatformHooks](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/platform/PlatformHooks.kt) · [AndroidPlatformHooks](../app/composeApp/src/androidMain/kotlin/com/saltnote/ui/platform/AndroidPlatformHooks.kt) · [DesktopPlatformHooks](../app/composeApp/src/desktopMain/kotlin/com/saltnote/ui/platform/DesktopPlatformHooks.kt) · [MainActivity](../app/androidApp/src/main/kotlin/com/saltnote/android/MainActivity.kt) · [Main](../app/composeApp/src/desktopMain/kotlin/com/saltnote/desktop/Main.kt) | 加载字体、外观偏好与系统信号，核对窗口初始尺寸和状态栏 |
| 导航 | [SaltNoteApp](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/SaltNoteApp.kt) · [SaltCommandPalette](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/SaltCommandPalette.kt) · [SettingsSections](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsSections.kt) | 移除 Compact 下 Hub 重定向，统一导航动作、主题开关与命令 |
| 基础组件 | [SaltControls](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/SaltControls.kt) · [SaltEnergyPrimitives](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/SaltEnergyPrimitives.kt) · [SettingsControls](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsControls.kt) | 增加动作、单色图标、分区和表单样式。保留选中语义与能量反馈 |
| 首页与计划 | [WelcomeHomeScreen](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/WelcomeHomeScreen.kt) · [StudyPlanComponents](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/StudyPlanComponents.kt) · [StudyPlanState](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/StudyPlanState.kt) · [PlanModels](../app/nativeBridge/src/commonMain/kotlin/com/saltnote/bridge/PlanModels.kt) | 首页摘要、任务执行、范围往返、私密名称与预算 |
| 笔记与盐池 | [NotesWorkspaceScreen](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/NotesWorkspaceScreen.kt) · [DocumentEditorView](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/DocumentEditorView.kt) · [SaltTrayDrawer](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/SaltTrayDrawer.kt) · [FragmentHubScreen](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/FragmentHubScreen.kt) | 面板与宽度、底部占位、新建输入和完整盐池入口 |
| 文档与图解 | [MarkdownRenderer](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/MarkdownRenderer.kt) · [MathRenderer](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/MathRenderer.kt) · [DualCanvasView](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/DualCanvasView.kt) · [StrokeRenderer](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/StrokeRenderer.kt) | 预览、数学、画布纸张、内嵌笔迹与原色分界 |
| 复习与阅读 | [FsrsReviewScreen](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/FsrsReviewScreen.kt) · [PdfReaderScreen](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/PdfReaderScreen.kt) · [MaterialStudyState](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/MaterialStudyState.kt) · [PageMaterialsView](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/PageMaterialsView.kt) | 作答布局、来源、翻页、工作区恢复和状态保护 |
| 其余流程 | [SettingsScreen](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsScreen.kt) · [SyncScreen](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SyncScreen.kt) · [ExamWorkspace](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/ExamWorkspace.kt) · [MistakesScreen](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/MistakesScreen.kt) · [RecoveryAndTrashScreens](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/RecoveryAndTrashScreens.kt) | 统一表单、手势、异常状态、权限与不可逆操作 |
| 语言与验收 | [SaltStrings](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/i18n/SaltStrings.kt) · [SaltV10RcStrings](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/i18n/SaltV10RcStrings.kt) · [SaltUiComponentsTest](../app/composeApp/src/desktopTest/kotlin/com/saltnote/ui/SaltUiComponentsTest.kt) · [SaltNoteAppInteractionTest](../app/composeApp/src/desktopTest/kotlin/com/saltnote/ui/SaltNoteAppInteractionTest.kt) | 五语文案，语义、键盘、颜色和现有业务测试 |

### 怎样判断重构完成

首次使用者能在手机第一屏开始任务。新建学习笔记后无需寻找编辑按钮。用户缩放桌面窗口或切换夜间模式时，仍能继续同一段输入和同一张卡片。学习目标的私密性与范围经往返测试，其他工作区没有丢失入口。颜色、字号与形状从共享角色获取，所有例外有明确用途。

文档与配套图册描述目标。定稿来自本地深浅色交互原型，示例内容用于设计评审。图册中的旧版窄屏截图来自同版本 Compose 桌面窄窗，不能代替 Android 真机结果。建议在每批实现后将同场景的新截图与验收记录一起提交。
