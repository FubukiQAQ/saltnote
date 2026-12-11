# Changelog

本文件基于 `master` 分支的全部提交记录（`2f3128f` ~ `1093caf`）与仓库版本文档整理还原，记录 SaltNote 的所有重要功能演进、缺陷修复与构建变更。

格式参考 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/) 约定；版本号沿用项目发布标签与 `app/androidApp/build.gradle.kts` 中的 `versionName` / `versionCode`。

## [Unreleased]

## [v0.7-beta] (0.7.0-beta) - 2026-12-11

> Android `versionCode = 7`、`versionName = "0.7.0-beta"`；围绕资料夹 PDF 完整实现本地按页提取、节点契约工作流、可恢复草稿审核、一次性原子入库与应用内原文定位预览。

### 新增
- **PDF 逐页文本提取、安全预算与本机缓存（`salt-workflow`）**：
  - 新增 `rust/crates/salt-workflow` 工作区成员，基于 `lopdf` 实现跨端统一的 PDF 逐页正文提取（0 基物理页索引 `page_index`，界面以第 1 页起算）与归一化段落切分（稳定 `paragraph_id`、`char_start` / `char_end`）。
  - 沿用 100 MiB 单文件大小上限，新增页数（默认 60 页）、解压字节（默认 24 MiB）与提取文本字节（默认 2 MiB）预算限制，超限时明确提示缩小页码范围。
  - 区分无文字层（`no_text_layer`）、部分页面不可提取（`partial_extraction` 并列出失败页码供用户确认可用页后继续）、加密（`encrypted`）、损坏（`corrupted`）、超预算（`budget_exceeded`）、当前设备缺文件（`file_missing`）与源文件版本变更（`source_version_changed`）。
  - 为本机链接与 Android `content://` 暂存文件生成只读运行快照（`.saltnote/local/workflow_snapshots/`）并计算 SHA-256，确保提取与预览读取同一版本；提取结果按 `(pdf_sha256, extractor_version, page_index)` 缓存在 `.saltnote/local/workflow.sqlite`，支持按资料清理与容量回收。
- **节点画布预留契约与可复用工作流模板（`salt-workflow`）**：
  - 定义可版本化的 `WorkflowDefinition`、`NodeDescriptor`（注册 `pdf.source@1`、`pdf.extract@1`、`study.draft@1` 及端口数据类型 `PdfSource` / `PageTextSet` / `StudyDraftBundle`）、`validate_workflow`（版本、节点、参数、必填端口、类型兼容性与无环 DAG 校验）及可选 `WorkflowEditorLayout` 布局字段。
  - 内置「PDF 学习笔记与闪卡」「仅学习笔记」「仅学习闪卡」三套模板，支持复制、保存、删除自定义模板与参数复用（页码范围、输出语言、题型 `qa` / `cloze` / `concept`、卡片数 1–30、已有 AI 模型选择）。
- **结构化学习草稿生成、严格出处校验与隐私守卫（`salt-router` / `salt-types`）**：
  - 新增 PDF 学习草稿生成路径，沿用 OpenAI 兼容 / Anthropic / Gemini / Ollama 协议适配与 `CancellationToken` 中断；请求前合并运行捕获的来源隐私与当前所属页隐私，先校验本机/RFC1918 端点再读取秘钥，并在界面明确展示模型名称与处理页码范围。
  - 严格校验 `StudyDraftBundle` 字段长度、空白内容、数量和引用集合，仅接受本次输入中的真实段落 ID；通过 `pulldown_cmark` 与 scheme 清洗把模型正文内自带的 `salt-material://` 链接降级为普通文本，所有真实出处链接由应用在入库时统一生成。
  - 生成超时、取消或结构校验失败时保留 PDF 提取缓存，支持更换模型或重试生成。
- **可恢复审核工作台与一次性原子入库（`salt-crdt` / `salt-intel` / `salt-ffi`）**：
  - `WorkflowRun` 维护稳定 `run_id`、模板快照、步骤状态与草稿修订号 `draft_revision`，支持编辑笔记标题、分节标题与正文、卡片正反面及逐项勾选；采用乐观修订号并发控制，旧视图提交返回冲突提示并支持重载草稿。
  - 启动恢复机制将退出前仍在提取/生成的运行标记为 `interrupted` 可重试；处于 `committing` 的运行优先按 `run_id` 查询 Vault 回执，存在则恢复为 `committed`，否则退回 `ready_for_review`。
  - 新增 `VaultStore::commit_material_workflow`，在同一页锁与单次 `commit_page_edit` WAL 事务中原子写入新子文档、选中闪卡、`material_source_refs`、`card_source_refs`（独立 Loro Map，兼容旧版闪卡编辑序列化）与幂等回执 `workflow_receipts`；验证私密草稿仅能写入私密页面；重复点击或恢复重放只产出一份结果，派生索引刷新失败时保留回执并提示「已入库，索引待刷新」。
  - `salt-ffi` 导出 19 个工作流 UniFFI 接口与轻量级 `WorkflowProgressListener` 回调；切换 Vault 或释放 `SaltEngine` 时自动取消旧运行并隔离迟到回调。
- **双端应用内 PDF 预览、共享原文定位入口与五语本地化（`:app:nativeBridge` / `:app:composeApp`）**：
  - 桌面端接入仅限 `desktopMain` 的 Apache PDFBox `3.0.8`，Android 端接入系统内置 `android.graphics.pdf.PdfRenderer`（零额外 Android 依赖），按需渲染当前页与相邻页并强制像素上限预算。
  - 新增独立的 `PdfWorkflowState`、`PdfSourcePreviewState`、`PdfWorkflowView` 与 `PdfSourcePreviewDialog`；在资料夹 PDF 条目及侧边栏全部资料视图提供「生成学习资料」与「继续草稿」入口；桌面端采用左审核右原文并排布局，紧凑屏支持在审核与原文间切换且保留编辑进度；在设置「存储与编辑器」中提供本机工作流缓存清理按钮。
  - 扩展 Markdown 链接解析支持 `salt-material://<material_id>?ref=<ref_id>`（保留原有 `salt-material://<material_id>` 外部打开逻辑），FSRS 微复习与全部卡片列表同步支持「查看原文」共用同一应用内 PDF 预览并高亮对应段落；源文件缺失、改版或附件待同步时仍可读已保存摘录并支持本机重绑。
  - 新增 `SaltV07BetaStrings`，完整覆盖简体中文、繁体中文、English、日本語、한국어 五语界面文案。

### 测试与验证
- Rust 工作区 `cargo test --workspace` 全部通过（**91 passed, 0 failed**），涵盖 PDF 多场景提取与预算限制、模板与 DAG 校验、四协议模拟模型校验与取消、隐私守卫、WAL 失败回滚、幂等双重提交与跨设备同步定位。
- 桌面端 `:app:nativeBridge:desktopTest`（**8 passed**）、`:app:composeApp:desktopTest`（**42 passed**）与缺陷回归套件 `-PsaltnoteReviewRegressions`（**4 passed**）全部通过，完整覆盖第 6 节端到端验收流程（第 2–4 页生成 1 份笔记 + 5 张卡、编辑并勾选 3 张卡、双击提交、重开 Vault 校验 FTS/FSRS 与原文定位、切库取消与隔离迟到回调）。
- Android ARM64 Debug / Release / SmokeAndroidTest 构建全部通过，Release 未签名 APK 体积 **20.84 MB**（20,840,531 字节），显著低于 35 MB 门禁上限。

## [v0.5-beta] (0.5.0-beta) - 2026-12-08 ~ 2026-12-10

> Android `versionCode = 6`、`versionName = "0.5.0-beta"`；包含 `v0.5-beta` 核心功能更新（`c2b3c3d`）、Design Language 2.0 界面与发布工作流合并（`531285a`、`d265f87`、`b1ba6ff`）、稳定性与渲染加固（`b80dcf0`）及 CI 与验证文档更新（`1093caf`）。

### 新增
- **双模式资料夹（Materials Folder）**（`c2b3c3d`）：
  - 支持在页面中关联本机 PPT/PPTX、DOC/DOCX、XLS/XLSX、PDF 文件，或将文件导入 Vault 作为跨设备同步的不可变资产（按 SHA-256 存储于 `assets/`）。
  - 支持按页与全库浏览资料、编辑标题与备注、将本机链接转换为 Vault 资产、跨端重绑本机副本，以及在 Markdown 正文中插入并直接打开 `salt-material://` 链接；Android 端通过 `FileProvider` 以临时读权限打开 Vault 资产。
  - Loro 页面容器新增 `materials` 映射以同步元数据与删除墓碑；本机文件路径与 Android `content://` URI 隔离存储于 `.saltnote/local/material_links.json`；资料元数据纳入页面级 FTS5 检索（不污染分块语义索引）。
- **文档编辑增强与严格选区 Salt Halo**（`c2b3c3d`）：
  - 文档 Salt Halo 优先仅发送非空选区文本；光标未选中文本时自动回退至光标邻近上下文。
  - 新增 `DocumentEditingUtils`，支持 Markdown、数学公式与中英文标点自动配对（光标停留在分隔符中间、支持包裹选区并尊重 IME 组合输入）。
- **分组式设置中心与本地偏好持久化**（`c2b3c3d`）：
  - 将设置重构为常规、AI 服务、智能学习、存储与编辑器、关于五类，自适应宽屏侧栏与紧凑标签页；跨分组切换时保留未保存的 AI 路由与供应商草稿，支持统一保存或放弃。
  - 新增 Vault 路径一键复制与 Markdown 备份导出入口，以及默认资料存储模式、标点自动配对、仅手写笔模式、默认文档布局等本地偏好（持久化至 `.saltnote/local/ui_prefs.json`）。
- **Design Language 2.0 设计系统与视觉刷新**（`531285a`、`b1ba6ff`）：
  - 引入 `SaltEnergyPrimitives`（`SaltCrystalLogo`、`SaltFacetIcon`、`SaltEnergySurface`、`SaltEnergyProgressBar`、`SaltSpectrumAccentBar`、`SaltLuminousOrb`）与 `SaltMotion` 统一动效规范，并新增 `docs/DESIGN_SYSTEM_V2.md`。
  - 随 Android 与桌面端打包 SIL OFL 授权的 Plus Jakarta Sans 与 JetBrains Mono 字体；统一全新的 Salt Shaker 矢量品牌图标（Android 自适应图标与桌面端 `.ico` / `.png` / `.svg` 资源）。
  - 刷新桌面侧栏、画布悬浮面板与移动悬浮底栏动效及底部安全区留白；更新 Android 4×1 Glance 小组件日夜配色；文档内嵌画布按当前主题 `onSurface` 重绘笔迹颜色。

### 修复
- **CRDT 存储、WAL 恢复与导出安全**（`b80dcf0`）：
  - 在干净的完整落盘后安全压缩 `wal.bin`，修复中断写入截断记录后重启跳过后续编辑的问题；在并发编辑期间保留脏标记。
  - 防止同名页面导出 Markdown 备份时发生文件名覆盖冲突，并阻止递归导出到当前活跃 Vault 目录；校验增量包与画布图片资产相对路径以防目录穿越。
- **FSRS 排程与检索细节**（`b80dcf0`）：
  - 修复跨端 15 分钟防抖去重误吞同设备连续复习（如 `Again` 后再 `Good`）的问题。
  - 修复 Unicode 文本大小写折叠切片导致的检索片段越界与截断异常。
- **同步并发与生命周期加固**（`b80dcf0`）：
  - 显式上报 WebDAV 清单列表（如 HTTP 403）与资产存储错误而不再静默吞错；离线目录创建失败时尽早中止。
  - 串行化并发 WebDAV 与局域网 P2P 同步；LAN IP 漫游时刷新 mDNS 广播并在入站同步时更新对端 `last_host`；在 `Drop` 时正确释放 `LanP2pNode` 与 `SaltEngine` 资源。
- **草稿刷盘、异步竞态与画布渲染优化**（`b80dcf0`）：
  - 在界面销毁与 Android `onPause` 前自动刷盘未保存的正文与标题草稿；防止搜索与切换 Vault 时的过期异步响应覆盖新状态；Android `onDestroy` 时清理 Activity 平台桥接；修复双指切单指平移手势跳变。
  - 将 Vault 图片解码移出 Compose UI 线程并加入响应 `LocalSyncVersion` 的同步 LRU 缓存；强化 `DryStrokePathCache` 几何签名，接通文档大纲跳转，并加固选区与 HSV 色盘边界检查。

### 构建、CI 与文档
- **基于版本变更的自动发布工作流**（`d265f87`、`b1ba6ff`）：重构 `.github/workflows/release.yml`，推送至默认分支时自动检测 `app/androidApp/build.gradle.kts` 的 `versionName` 变更，自动构建 Linux / Windows / macOS 桌面包与 Android ARM64 APK（含 35MB 体积门禁与 `SHA256SUMS.txt`）并创建或更新 GitHub Release。
- **CI 稳定性与验证文档同步**（`1093caf`）：将 CI 桌面端 macOS 矩阵切换为 `macos-15-intel` 以规避 macOS arm64 Runner 资源池取消问题；在 CI 中新增桌面端缺陷回归测试（`-PsaltnoteReviewRegressions`）；更新 `README.md`、`docs/ARCHITECTURE.md` 与 `docs/saltnote_v0.5-beta.md` 以反映最新修复与测试基线（Rust `review_regression_*` 已纳入默认 `cargo test --workspace`）。

## [v0.5-alpha] (0.5.0-alpha) - 2026-12-05

> Android `versionCode = 5`、`versionName = "0.5.0-alpha"`（`e222cc6`）。

### 新增
- **翡翠绿苏格拉底辅导笔（Emerald Socratic Tutor）**：
  - 新增第 4 支内置语义盐晕笔 `builtin.emerald_tutor`，支持从画布套索、文档 Halo 菜单、Salt Inbox 与命令面板触发。
  - 支持盐晶气泡内多轮追问、`thread` 持久化、快捷追问（继续提示 / 完整解答）、Markdown + LaTeX 渲染、Vault 校验引用 `[[page_id|Title]]` 点击直达源页、一键误区制卡与 `[!salt-emerald]` Callout 正文融合。
- **FSRS 主动回忆与 Leech 难点拆解**：
  - 在复习流程中新增渐进提示、费曼文本自解释 AI 评分与建议评级采纳、迁移应用测验（Transfer Quiz）。
  - 自动识别 Leech 难点卡（`lapses >= 2 || (reps >= 3 && difficulty >= 7.8)`），支持 AI 诊断并生成可编辑的 1–3 张原子卡拆分方案（确认替换后原卡连同复习历史归档）。
- **Zero-Bloat Vault Grounding 与盐池智能归档**：
  - 由 `.loro` CRDT 在本地 SQLite 派生 `page_chunks`、`chunks_fts`（FTS5 `unicode61`）与可选 `chunk_embeddings`（支持 OpenAI 兼容与 Ollama 向量端点及 Cosine + RRF 混合检索）。
  - 提供纯离线可用的 Related Sparks 关联推荐与 Salt Inbox 目标页归档建议。
- **Mastery Radar 与 Weakness Briefing**：
  - 新增本地离线掌握度雷达（估算保留率、7 日复习统计、优先抢救卡与 Leech 统计）及按页面或标签启动的定向微复习。
  - 支持按页面、标签或全库流式生成 Weakness Briefing，并可一键存为子文档；全套 AI Native Learning 界面完整支持五语本地化。

### 安全与文档
- 强化跨页 `source_is_private` 溯源隐私守卫：在查询系统安全区秘钥前即拦截所有涉及私密页面、私密 Inbox 或私密关联 Halo 的公网请求；云端检索与向量同步自动过滤私密分块。
- 新增完整系统架构参考文档 `docs/ARCHITECTURE.md` 与发布说明 `docs/saltnote_v0.5-alpha.md`，并更新 `README.md`。

## [v0.3-alpha] (0.3.0-alpha) - 2026-11-27 ~ 2026-12-04

> Android `versionCode = 4`、`versionName = "0.3.0-alpha"`；包含 `v0.3-alpha` 核心功能（`7317bd9`）、`.gitignore` 更新（`fbf3acb`）、第一次 UI/UX 全面重构（`a531dc7`）与端到端/回归测试套件建设（`bc190ea`）。

### 新增
- **欢迎首页工作台（Welcome Home Screen）**（`7317bd9`）：新增 `WelcomeHomeScreen`，集成快速采集入口、近期访问笔记、近期复习闪卡与最新盐池动态，并通过 `LocalUiPrefsDto` 持久化页面与卡片访问历史。
- **单页多画布与多子文档**（`7317bd9`）：单页扩展支持创建、重命名与删除多个独立画布和子文档，并支持在指定子文档内触发和融合 Salt Halo。
- **自定义画笔色盘**（`7317bd9`）：新增 `CustomPenColorDialog`，支持 HSV 取色、HEX 色值输入、自定义色板管理与最近使用颜色持久化。
- **Markdown 图片与盐池照片渲染**（`7317bd9`）：`MarkdownRenderer` 支持 Vault 相对路径图片异步加载、弱网缩略图降级提示、图片缓存与全屏 Lightbox 缩放预览。
- **UI/UX 全面重构（UI/UX Remastered）**（`a531dc7`）：
  - 引入 `SaltTheme` 扩展色彩系统（Salt Paper 亮色纸张主题与 Mineral Slate 暗色主题）、悬浮侧栏与移动端悬浮导航胶囊。
  - 新增全局命令面板（`SaltCommandPalette`）与键盘快捷键速查表；支持桌面端画布快捷键（`P`/`H`/`E`/`V` 切工具、`1`–`5` 切色槽、`Ctrl/Cmd+0` 复位视图）。
  - 画布新增纸张底纹（点阵 / 方格 / 横线 / 空白）与纸张色调（自动 / 盐白 / 暖象牙 / 牛皮纸）、可切换停靠边缘的工具栏及书写时自动淡出边缘控件的聚焦模式。
  - 文档编辑器新增标题大纲列表（H1–H3）、可拖拽分栏比例条与 Markdown 快捷格式栏；盐池中枢新增按采集类型筛选与移动端快速采集 Bottom Sheet。

### 测试与工程
- **真实工作流与缺陷回归测试体系**（`bc190ea`）：
  - 新增桌面端业务流测试 `SaltAppWorkflowTest`、Compose UI 交互测试 `SaltNoteAppInteractionTest`，以及 Android 独立 `smoke` 构建变体（`com.saltnote.alpha.smoke`）与系统分享集成测试 `AndroidShareWorkflowTest`。
  - 建立审查缺陷回归测试基线（Gradle `-PsaltnoteReviewRegressions` / `review-regression` 标签，以及 Rust 侧 `review_regression_*` 用例，覆盖 WAL 截断恢复、FSRS 同设备去重与 WebDAV 403 清单报错），并更新 `README.md` 验证文档。
- 更新 `.gitignore` 忽略 `.workbuddy/` 目录（`fbf3acb`）。

## [v0.2-beta] - 2026-11-26

> 提交 `7cd6109`（Android `versionName` 维持 `0.2.0-alpha`、`versionCode = 3`）。

### 新增
- **局域网 mTLS 1.3 / SLTV2 P2P 同步与安全配对**：
  - 将局域网 P2P 与 `SaltRelay` 升级为双向 TLS 1.3（Ed25519 证书 + 本地持久化信任库），新增二维码令牌与限速 6 位 PIN 配对机制。
  - 实现 SLTV2 协议 64 KiB 分块资产流式传输、资产路径穿越校验、`SaltRelay` 开关热更新、mDNS `ServiceRemoved` 节点下线感知与 Wi-Fi 漫游刷新。
- **盐池字段级 CRDT 合并（`inbox_v2`）**：新增 `inbox_v2` 字段级 Loro Map 收敛结构，并支持从旧版盐池结构自动迁移。
- **自动同步协调器（AutoSyncCoordinator）**：
  - 新增事件合并自动同步策略（盐池采集 400ms 防抖 / 编辑 4s 防抖），按“局域网优先 + 计费网络守卫的 WebDAV 回退”自动调度同步。
  - 集成 Android 网络变化、应用生命周期与系统冷分享后台自动同步；完善 `SyncScreen` 配对与策略设置界面及五语本地化文案。

## [v0.2-alpha] (0.2.0-alpha) - 2026-11-23

> Android `versionCode = 3`、`versionName = "0.2.0-alpha"`（`1f66b34`）。

### 新增
- **移动端盐池零摩擦采集（Salt Inbox）**：
  - 新增 `InboxService`、手机端碎片中枢页 `FragmentHubScreen` 与平板/桌面端侧边盐池抽屉 `SaltTrayDrawer`。
  - 支持文本速记、CameraX 拍照压缩（WebP 主图与缩略图）及语音速记（Android Ogg/Opus、桌面端 16 kHz WAV 及语音回放），支持一键消费归档至笔记页面或在盐池直接触发 Salt Halo 析出。
  - 支持通过 Gemini 原生音频、OpenAI 兼容 Whisper 接口或局域网 `SaltRelay` 异步转写与摘要，并对 `#private` 采集项实施公网路由拦截。
- **Android 快捷采集入口**：新增 4×1 Jetpack Glance 桌面小组件（`SaltInboxWidget`）、系统下拉快捷设置磁贴（`SaltQuickTiles`：快速语音 / 快速拍照）与静默系统分享接收 Activity（`ShareIngestActivity`：`ACTION_SEND` 文本与图片）。
- **通勤 5 分钟碎片化 FSRS 微复习**：新增 `build_micro_review_session`，结合单卡平均耗时、时间预算（3/5/10 分钟）与精力档位动态生成抗挫败微会话，支持临界遗忘抢救排序、单手刷卡交互与原位 WebP 切片回溯。
- **计费网络流量保护（Metered-Network Guard）**：通过 Android `ConnectivityManager` 检测蜂窝/计费网络状态，在计费网络下优先同步 `.delta` 增量、缩略图与语音，自动推迟大附件至非计费网络补齐。
- **自适应多端导航与设计文档**：依据屏幕宽度分级在紧凑屏底部导航与平板/桌面侧栏之间无缝切换；新增 `docs/saltnote_v0.2-alpha.md`。

## [v0.1-beta] (0.1.0-beta) - 2026-11-22

> Android `versionCode = 2`、`versionName = "0.1.0-beta"`（`3d72d21`）。

### 新增
- **原生 LaTeX / KaTeX 数学公式渲染**：新增 `MathRenderer`（集成 `latex-renderer` 与 `latex-fonts-katex`），支持在 Markdown 预览与 Salt Halo 浮层中渲染行内与块级公式。
- **五语界面本地化与 AI 输出语言控制**：新增 `SaltStrings` i18n 模块，支持跟随系统、简体中文、繁体中文、English、日本語、한국어 界面切换，以及可独立配置的 AI 输出语言提示。
- **局域网二维码配对与差异同步**：新增 `QrPairingComponents`（ZXing 生成与解析 `saltnote://pair` URI）与 Android CameraX 实时二维码扫描；升级局域网 P2P 为基于页面版本向量的分帧 JSON 增量同步与按需资产传输。
- **页面、画布元素与闪卡编辑管理**：新增页面墓碑删除（同步移除 FTS5 索引与 FSRS 状态）、画布图片拖拽缩放与删除、Salt Halo 图钉拖拽移动与删除、闪卡编辑与删除，以及语义化 Callout 融合（自动清洗冰川蓝闪卡原始 JSON）。
- **Android SAF 目录与导出支持**：支持通过存储访问框架（SAF）选择 Vault 目录并导出 Markdown 备份。

### 变更与优化
- **统一湿墨/干墨几何渲染**：新增 `StrokeGeometry` 统一 Android 湿墨、桌面端湿墨与 Compose 干墨的压感平滑、笔宽与荧光笔透明度公式，移除 `androidx.ink` / `androidx.graphics` 依赖并改用 VSync 湿墨清空调度以消除落笔到干墨的粗细跳变。
- **测试与 CI**：新增 `SaltUiComponentsTest` 并将 `:app:composeApp:desktopTest` 纳入 CI 验证。

## [v0.1-alpha] (0.1.0-alpha) - 2026-11-21 ~ 2026-11-22

> Android `versionCode = 1`、`versionName = "0.1.0-alpha"`；对应 Git 标签 `v0.1-alpha`（`2f3128f`..`890bd1a`）。

### 新增
- **SaltNote Alpha v0.1 MVP 首发**（`2f3128f`）：
  - **共享 Rust 核心工作区**：实现 `salt-types`、`salt-crdt`（Loro 多容器 CRDT 文档、本地 WAL 崩溃恢复、`.md` 投影与 SHA-256 资产分桶存储）、`salt-canvas`（One-Euro 滤波、16 字节二进制笔迹压缩、`rstar` R-Tree 空间索引与套索局部 WebP 切片）、`salt-router`（OpenAI / Anthropic / Gemini / Ollama 多模态 SSE 流式 BYOK 路由、取消止损与 `#private` 隐私墙）、`salt-sync`（OpenDAL WebDAV 原子单写者增量同步与 429 指数退避 + mDNS/QUIC 局域网 P2P 原型）、`salt-intel`（SQLite FTS5 全文检索 + `fsrs` 闪卡事件溯源调度）与 `salt-ffi`（UniFFI 0.28+ 全局 Tokio 门面）。
  - **UniFFI 桥接与 Compose Multiplatform UI**：实现 `:app:nativeBridge`（UniFFI Kotlin 绑定、Android Keystore / Windows DPAPI / macOS Keychain / Linux SecretService 系统凭据隔离）及 Android ARM64 / 桌面端 Material Design 3 界面，包含低延迟运动预测手写画布、防误触、内联画布与橡皮擦、三色 Salt Halo（琥珀黄扩充、冰川蓝制卡、矿石灰 OCR）盐晶气泡与正文融合、FSRS 复习页、同步页与设置页。
  - **工程与文档**：添加 Apache-2.0 协议、`README.md`、MVP 开发规范 `docs/saltnote-alpha-v0.1-mvp.md` 与 GitHub Actions CI 工作流。
- **跨平台自动发布工作流**（`890bd1a`）：新增 `.github/workflows/release.yml`，支持推送 `v*` 标签后自动构建 Windows / Linux / macOS 桌面包与 Android ARM64 APK 并发布 GitHub Release。

### 修复与构建
- 修复 `gradlew` 可执行权限并添加 `.gitattributes` 统一换行规范；升级 CI 至 `setup-android@v4`，修正 Release APK 体积门禁（≤ 35MB）与本地 Android NDK 路径发现逻辑（`8d43a3c`）。
- 调整 Rust Release 符号裁剪配置：宿主动态库保留 ELF `.symtab` 供 `uniffi-bindgen` 生成 Kotlin 绑定，Android ARM64 交叉编译通过 `CARGO_PROFILE_RELEASE_STRIP=symbols` 剥离符号以控制 APK 体积（`325a5af`）。
