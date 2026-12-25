# Changelog

本文件基于 `master` 分支的提交记录与仓库版本文档整理维护，记录 SaltNote 的所有重要功能演进、缺陷修复与构建变更。

格式参考 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/) 约定；版本号沿用项目发布标签与 `app/androidApp/build.gradle.kts` 中的 `versionName` / `versionCode`。

## [Unreleased]

## [v1.0.1-RC] (1.0.1-RC) - 2026-12-25

> Android `versionCode = 11`、`versionName = "1.0.1-RC"`（保持 `applicationId = "com.saltnote.alpha"` 延续性），桌面安装包数字版本 `packageVersion = "1.0.1"`；以 `v1.0.0-rc.1` 为基线完成全端 UI/UX 重构（A–G 批次）、数据隐私与范围往返保护、纸感浅深主题与五语字阶体系，并修复 Windows 下加密备份/检查点回滚文件句柄兼容性问题。

### 新增与改进
- **学习目标隐私保护与范围往返无损（`StudyPlanState` / `StudyPlanComponents` / `SaltV10RcStrings`）**：
  - 引入权威状态 `GoalPrivacyStatus`（`Public` / `Private` / `Unknown`）与 `resolveGoalSafeSummaries`，元数据缺失或刷新失败时默认 fail-closed 为 `Unknown`，避免私密目标标题泄漏。
  - 新增 `mergeStudyGoalScopes` 在编辑学习目标时无损保留 `Tag`、`Material.sourceHash` 与 `Material.ranges`，升级 `StudyGoalEditorDialog` 全量检索与置顶已选项，新增 `AddScopeToGoalDialog` 并补全五语安全文案。
- **纸感浅色 / 炭灰深色语义主题、五语字阶与设备外观持久化（`AppearancePrefs` / `SaltNoteTheme` / `SaltPrimitives` / `SaltV4Strings` / `PlatformHooks`）**：
  - 落地温润纸感浅色（`#FFFDF8`）与炭灰深色（`#191C22`）语义色板、钴蓝主色（`#1C55BD` / `#91B5FD`）、1–4 评分语义色及描边、13 档字阶角色 `SaltTextStyles` 与 `SaltContours`（`Micro` / `Control` / `Block` / `Study` / `OverlayDesktop` / `OverlaySheet`），完整兼容 V2 Energy Pairs。
  - 新增 `AppearanceMode`（跟随系统 / 浅色 / 深色）、`ReadingFace`（无衬线 / 衬线）与本机持久化存储（桌面 `appearance.properties` / Android `SharedPreferences`），保留按平台生成快捷键（`⌘` / `Ctrl+`）及命令面板重置入口；Android 端不捆绑大体积 CJK 字体包以维持 ≤ 35 MiB APK 门禁。
- **统一四入口导航壳层、窗口断点策略与单一实测底栏占位（`WindowPolicy` / `SaltNoteApp` / `Main`）**：
  - 抽离纯函数窗口断点与分栏策略 `WindowPolicy`（精确落实 599/600、959/960 与 652dp / 320dp / 12dp 编辑器分栏公式且不覆写已存比例）。
  - 桌面与移动端统一四入口（今日 / 笔记 / 盐池 / 复习），移除 Compact 下 `Hub -> Home` 重定向，通过 `onSizeChanged` 实测底栏净高作为 `LocalSaltCompactBottomBarInset` 单一来源。
- **今日任务首屏、笔记工作区、闪卡复习与 PDF 窄屏体验重构（`HomeUiState` / `WelcomeHomeScreen` / `FragmentHubScreen` / `NotesWorkspaceScreen` / `DocumentEditorView` / `MarkdownRenderer` / `MathRenderer` / `FsrsReviewScreen` / `PdfReaderScreen`）**：
  - `HomeUiState` 明确主任务优先级（测验 > 计划任务 > 到期卡片 > 最近笔记 > 新建笔记）与加载/错误/空目标/零预算/超额状态分离，360×800 手机首屏完整呈现主按钮与计划摘要抽屉；盐池筛选状态提升至 `SaltAppState` 跨缩放保留。
  - 新建学习笔记一次性自动聚焦并进入编辑态；编辑器新增正文编辑 / 等宽源码切换、`Aa` 文本样式菜单与上限 6×48dp 紧凑底栏；右侧 `NotesRightInspectorPane`（大纲 / 关联）与盐晕抽屉互斥且保留页签；显示层 H1 去重不改动源 Markdown，块级公式居中透明排版。
  - 闪卡复习改为底部操作区按需测量 + 主卡 `weight(1f)`，未揭示答案不写入语义树，统一滑动判定函数 `resolveSwipeRating`，四档评分锁定提交态并在 `<360dp` 或大字号自动回退 2×2 网格，窄顶栏自动折叠「更多学习」无零宽节点。
  - PDF 阅读器在 `<600dp` 窄屏优先保障 48dp 翻页组与页码指示器，将缩放/批注/关联/书签/地图/回忆收纳至二级工具菜单。
- **其余工作区、Android 系统栏与 Glance 小组件对齐（`Settings` / `Sync` / `Exam` / `Mistakes` / `RecoveryAndTrash` / `MainActivity` / `SaltInboxWidget`）**：
  - 统一平铺容器、圆角与等宽数字样式；`MainActivity` 在冷启动与深浅色切换时通过 `DisposableEffect` 同步 edge-to-edge `SystemBarStyle` 与窗口底色；`SaltInboxWidget` 对齐新版浅深色板。

### 修复
- **修复 Windows 下加密备份、升级检查点与 WAL 取证 `os error 5` 拒绝访问（`salt-backup` / `salt-crdt` / `salt-ffi`）**：
  - 修复 `BackupTempDir::new`、`BackupTempDir::activate` 与 `rollback_upgrade_checkpoint` 在 Windows 上持有目录内锁句柄调用 `fs::rename` 失败的问题（仅在 `#[cfg(windows)]` 调整句柄关闭时机，保持 Unix 行为与备份格式完全不变）。
  - 修复 `checkpoint_files` 在替换 `MAIN_SEPARATOR` 前校验 `\` 导致 Windows 路径误判非法的问题，以及对只读文件/只读句柄调用 `sync_all()` 与 `write_json` 未先关闭句柄即 `rename` 的 Windows 文件权限问题。
- **修复 `PdfAnnotationUiTest` 后台协程竞态**：在验证切库/翻页挂起弹窗前等待 `edits.navigationBlocked`，消除高负载下的偶发时序竞争。
- **更新 `release.yml` RC 大小写识别**：支持 `*-RC` / `*-RC.*` 标签自动归类为 Release Candidate 预发布。

### 测试与构建验证
- **Rust 工作区** `cargo test --workspace --locked`：**178 passed, 0 failed, 2 ignored**（Windows 本机全通）。
- **桌面端测试**：`:app:nativeBridge:desktopTest`（**18 passed**）、`:app:composeApp:desktopTest`（**111 passed**，含新增 5 套回归测试 `HomePrivacyAndScopeTest`、`AppearanceResolverTest`、`WindowPolicyTest`、`ThemeSwitchPreservesDraftTest`、`ReviewActionsBoundsTest`）与 `-PsaltnoteReviewRegressions`（**4 passed**）全部通过。
- **Android ARM64 构建**：`buildRustAndroidArm64`、`assembleDebug`、`assembleRelease`、`assembleSmokeAndroidTest` 与 `lintVitalRelease` 全部通过；Release 未签名 APK 体积 **26,919,083 字节（25.67 MiB）**，低于 35 MiB（36,700,160 字节）门禁上限；Debug APK 通过 `apksigner verify`（v2 签名校验通过）。

## [v1.0.0-rc.1] (1.0.0-rc.1) - 2026-12-18

> Android `versionCode = 10`、`versionName = "1.0.0-rc.1"`（保持 `applicationId = "com.saltnote.alpha"` 延续性）；以 v0.8-beta 为基线交付 v0.9 完整学习闭环（学习目标与今日动态计划、Salt Exam 闭卷模拟考与错题重做）以及 v1.0-RC 数据保护与发布基础设施（纯 Rust 加密完整备份 `.saltbackup`、独立冷重启恢复向导、回收站与版本历史、刷盘删页与安全切库防护、示例体验库、完整五语本地化与 RC CI/Release 流水线）。

### 新增
- **数据保护底座、`salt-backup` 加密备份、只读体检与独立恢复服务（`salt-backup` / `salt-types` / `salt-crdt` / `salt-workflow` / `salt-ffi` / `:app:nativeBridge`）**：
  - 新增纯 Rust 工作区成员 `rust/crates/salt-backup`（`age 0.13` scrypt + ChaCha20-Poly1305 流式加密 + `zip 9.10` `deflate-flate2-zlib-rs` ZIP64）：支持带严格预检（路径穿越、符号链接、大小写碰撞、未知必需组件、单条目与总大小上限、EOF 完整认证校验）的 `.saltbackup` 流式打包、验签与解包，以及可取消临时目录清理。
  - 在 `salt-types/src/recovery.rs` 与 `salt-crdt/src/recovery.rs` 确立格式版本契约（`VAULT_FORMAT_VERSION = 2`、`BACKUP_FORMAT_VERSION = 1`、`WORKFLOW_DB_SCHEMA_VERSION = 2`、`HISTORY_DB_SCHEMA_VERSION = 1`、`INDEX_DB_SCHEMA_VERSION = 2`）与稳定错误码（`stale_revision`、`source_changed`、`insufficient_space`、`unsupported_format`、`verification_failed`、`write_failed`、`commit_unknown`、`saved_index_pending`）。
  - 实现打开前只读 `inspect_vault`、`VaultMaintenanceLock` 与独占 `writer.lock`（拒绝并发写者损坏 Vault）、WAL `sync_data()` 与尾帧截断前取证拷贝及中段损坏识别、升级检查点（`create/verify/rollback_upgrade_checkpoint`）、脱敏便携配置导出/恢复（剥离密钥引用、默认关闭自动同步并写入 `.saltnote/local/config_sync_guard.json`），以及 `salt-ffi` 独立 `VaultRecoveryService`（`inspect_vault_json`、`create/rollback_upgrade_checkpoint_json`、`verify_backup_json`、`stage_restore_json` 冷重启哈希与抽样复核、`activate_restore_json`）与 `SaltEngine` 在线体检/重建索引/脱敏诊断接口。
- **学习目标、事务化根编辑与纯函数今日排程器（`salt-types` / `salt-crdt` / `salt-intel` / `salt-ffi` / `:app:composeApp`）**：
  - 在根文档 `__vault_root__` 新增 `study_goals`、`study_goal_revisions`、`plan_events` 容器与 `commit_root_edit`；支持多端修订冲突检测、暂停优先收敛与 `resolve_goal_conflict`；新增基于 `operation_id` 的幂等复习提交 `append_review_log_idempotent` / `submit_card_review_with_op`。
  - 在 `salt-intel/src/planner.rs` 实现离线纯函数 `compute_day_plan`、`preview_day_plan`、`preview_week_plan` 与 `build_planner_review_card_order`（支持规划复习 `< 5` 张卡且保持既有微复习 5–30 张卡兼容）：支持区间并集已学时长统计、50/30/20 桶分配与余量溢出、30 卡/30 分钟分段、多目标共享预算轮询、私密目标折叠与顺延积压提醒。
  - 在 `WelcomeHomeScreen` 集成可折叠 `TodayStudyPlanCard`（目标切换、距考试天数、进度条、优先续做未完成测验、下一步推荐任务、预算 ±15m 调整、7 天预览、冲突解决弹窗）与 `StudyGoalEditorDialog` / `WeekPlanPreviewDialog`，并在笔记菜单与 Salt Atlas 提供「加入学习计划」入口。
- **Salt Exam 闭卷模拟考、错题本与可选 AI 辅助出题/批改（`salt-types` / `salt-crdt` / `salt-workflow` / `salt-intel` / `salt-router` / `salt-ffi` / `:app:composeApp`）**：
  - 支持 5 种题型（单选、多选、填空含大小写/空白/数值误差规范化、简答、综合）与确定性 SplitMix64 离线组卷（快速小测、限时模拟考、错题重做、自定义组卷）；答卷草稿、手写笔迹与评分保存在 `workflow.sqlite`（`exam_papers` / `exam_attempts` / `exam_answers` / `exam_strokes` / `exam_grades` / `exam_review_drafts`），支持防时钟回拨计时器与启动崩溃恢复。
  - 闭卷作答视图 `ExamAnsweringView` 在数据结构层物理隔离 `ExamKey`，全屏 `ExamWorkspace` 复用 `StudyInkSurface` 提供每题独立撤销/重做、非纯色双编码题号导航、单调前景倒计时与里程碑无障碍播报，并在闭卷期间锁定命令面板与跨页快捷跳转。
  - 复盘阶段支持整数毫分制精确汇总（如 52/80 = 65%）、作废题重算、采分点自评、可选四协议 AI 辅助出题与主观题批改（前置 `#private` 零秘钥读取拦截 + 一次性 `preview_token` 预览确认 + 单题失败隔离 + 逐项采纳/忽略），并通过 `VaultStore::commit_exam_review` 以 `commit_hash` 单页原子幂等写入 `exam_records` / `exam_ink` / `mistake_events` / `exam_receipts`、新闪卡与订正子文档，**严格绝不写入 FSRS `ReviewLog`**。
  - 在 `salt-intel/src/exam_index.rs` 实现错题本（`PendingRetry -> Consolidating -> Mastered` 需跨自然日 2 次独立全对通过，同日多端去重、辅助/部分通过不晋级、失败重置），并与学习计划、资料反查（`ExamItem` / `Mistake`）及 Salt Atlas（`exam_count` / `open_mistake_count`）联动；新增 `MistakesDialog` 与复习页/首页快捷入口。
- **回收站事件、本机版本历史、WebDAV 远端兼容性与首次体验示例库（`salt-crdt` / `salt-workflow` / `salt-sync` / `:app:composeApp`）**：
  - 在 `salt-crdt/src/trash.rs` 新增 `trash_events` 与统一 `evaluate_effective_deletion`，支持删除记录列举与安全恢复（仅确认已观察删除 ID、自动先恢复父笔记、同名自动重命名、本机链接重绑提示）。
  - 在 `salt-workflow/src/history.rs` 新增 `.saltnote/local/history.sqlite` + 内容寻址 `history_blobs/`：10 分钟自动节流、强制记录 `PreDelete` / `PreRestore` / `ManualPin`、30 天与 512 MiB 软上限保护固定与删前快照、段落 LCS Diff 对比、默认「恢复为副本」（新 ID 且不复制 `ReviewLog`/`ExamRecord`）与可选「覆写当前」，且纳入 `.saltbackup` 便携导出/恢复。
  - 在 `salt-sync/src/webdav.rs` 新增 `check_remote_compatibility`（检测 `.saltnote/sync/vault_meta.json` 与旧版 v0.8 远端隔离提示）、恢复后配置防误上传守卫及 `FullRetention` 资产同步。
  - 新增纯离线 `DemoVaultBuilder`（生成标准 2 页 PDF 讲义、3 张闪卡、1 个学习目标与 1 套可复用小测，统一标记 `#saltnote-demo`，支持跳过与一键清除）。
  - 新增模块化五语资源 `SaltV10RcStrings.kt`（拆分为 `PlanStrings`、`ExamStrings`、`RecoveryStrings`、`ReleaseStrings`，完整覆盖简体中文、繁体中文、English、日本語、한국어，避开 JVM 255 构造参数上限）。
- **发布版本规范、签名配置与 CI/Release 流水线加固（`build.gradle.kts` / `.github/workflows/`）**：
  - 更新 `app/androidApp/build.gradle.kts` 为 `versionCode = 10`、`versionName = "1.0.0-rc.1"`，新增环境变量驱动的可选 Release 签名配置（`SALTNOTE_KEYSTORE_PATH` 等）；桌面端保持严格数字 `packageVersion = "1.0.0"` 与显示版本 `1.0.0-rc.1` 分离。
  - 升级 `.github/workflows/ci.yml` 与 `release.yml`：Rust CI 使用 `--locked`，Android 门禁精确按字节校验 `<= 36,700,160` 字节（35 MiB）并增编 `assembleSmokeAndroidTest`；Release 支持 `v1.0.0-rc.1` 标签、手动 `target_sha` 绑定与 `dry_run` 演练、可选签名与 `apksigner verify` 验签、签后生成 `SHA256SUMS.txt`、禁止静默覆写不同校验和的已发布版本，并优先载入 `docs/RELEASE_NOTES_<TAG>.md`。

### 修复
- **修复删页前丢最后一次编辑（`SaltAppState.deletePage`）**：删除当前笔记前先执行 `flushPendingDocumentEdits()`，刷盘失败时保留当前编辑内容并提示重试；刷盘成功后由 Rust 自动保存 `PreDelete` 快照再写入墓碑删除。
- **修复切库前过早持久化路径与并发写者冲突（`DesktopPlatformHooks` / `AndroidPlatformHooks` / `SaltAppState` / `NativeSaltClient`）**：移除目录选择器中的过早 `saveLastVaultDirectory` 调用，改在 `switchVaultAfterReaderWrites` 先只读 `inspectVault` 预检、打开新 Vault 成功后再持久化默认目录并释放旧引擎句柄；`NativeSaltNoteClient.close()` 确保 `inboxService` / `intelService` / `engine` 全部释放以可靠解锁 `writer.lock`。
- **修复 `write_meta_to_doc` 覆盖墓碑标记与派生索引部分失败恢复**：普通元信息编辑绝不重置 `is_deleted`；索引局部损坏时保留卡片状态更新并明确标记 `index_needs_rebuild`。

### 测试、基准与构建验证
- **Rust 工作区** `cargo test --workspace --locked --no-fail-fast` 全部通过（**179 passed, 0 failed, 2 ignored** 独立 `--release` 基准）：覆盖 `salt-backup` 流式加密/篡改/路径穿越/固定 v1 样本、WAL 截断取证与中段损坏拦截、冷重启恢复、多端目标冲突与 45 分钟排程矩阵、Salt Exam 52/80 评分与私密零秘钥拦截、错题跨日晋级、回收站/版本历史与完整备份恢复闭环。
- **桌面端测试套件**：`:app:nativeBridge:desktopTest`（**18 passed**，含 `SaltV10RcBridgeE2ETest`）、`:app:composeApp:desktopTest`（**84 passed**，含 `SaltV10RcUiTest` 覆盖五语反射完整性校验、360/720/1280 dp 响应式首页、Demo Vault 闭环、删页刷盘保护、加密备份→校验→暂存→冷重启激活切库闭环与闭卷 Exam/Recovery UI）以及 `-PsaltnoteReviewRegressions`（**4 passed**）全部通过。
- **桌面端实测性能与体积基准（Apple Silicon / macOS `--release`）**：
  - **v1.0-RC 基准（`v10_rc_bench_10g_10kc_1km_50q_2ks_full`）**：10 目标 / 10,000 闪卡 / 1,000 错题 `preview_day_plan` P95 **52.38 ms**（目标 < 200 ms），`list_mistakes` P95 **15.01 ms**（目标 < 150 ms）；50 题 / 2,000 笔迹 Exam 切题 P95 **1.44 ms**（目标 < 80 ms），50 题客观自动批改与交卷 **3.98 ms**（目标 < 150 ms）；加密完整备份（0.49 MiB）**3.95 s**，冷重启暂存恢复 **4.94 s**。
  - **v0.8 回归基准（`v08_bench_300p_30mib_1000c_500s_full`）**：300 页 30.14 MiB PDF 冷开 P95 **159.5 ms**，1,000 卡单页反查 P95 **9.95 ms**，全书 Salt Atlas P95 **14.48 ms**，完整初始同步 Loro 包 **0.65 MiB**（占 64 MiB 上限 1.01%）。
- **Android ARM64 & Desktop 打包构建**：
  - `buildRustAndroidArm64`、`assembleDebug`、`assembleRelease`、`assembleSmokeAndroidTest` 与 `lintVitalRelease` 全部通过；Release 未签名 APK 体积 **26,804,303 字节（25.56 MiB）**，显著低于 **36,700,160 字节（35.00 MiB）** 门禁上限；ARM64 `libsaltnote_ffi.so` 体积 **17,459,376 字节（16.65 MiB）**；Debug APK 通过 `apksigner verify --verbose --print-certs`（v2 签名校验通过）。（注：本地无连接的 ARM64 真机/模拟器，`connectedSmokeAndroidTest` 与 Android 真机运行态性能基准需在连接设备后补跑。）
  - Desktop `:app:composeApp:createDistributable` 构建验证通过。

## [v0.8-beta] (0.8.0-beta) - 2026-12-16

> Android `versionCode = 9`、`versionName = "0.8.0-beta"`；围绕教材 PDF 交付应用内阅读与批注、资料反向引用与精确返回、Salt Atlas 学习地图与按页定向复习、空白画布主动回忆（Salt Recall，离线全流程 + 可选多模态 AI 对照）以及完整五语本地化与同步/性能基准验证。

### 新增
- **应用内 PDF 阅读器与固定版本会话（`salt-types` / `salt-workflow` / `salt-ffi` / `:app:nativeBridge` / `:app:composeApp`）**：
  - 新增 `salt-workflow/src/reader.rs` 与 `salt-ffi/src/reader.rs`：每次打开资料返回带独立生命周期的 `ReaderSession`（`session_id` 仅对当前 `SaltEngine` 有效，`render_path` 永不写入 CRDT/同步/Markdown/日志/AI 请求）；对本机链接与 Android SAF 暂存输入采用限量流式复制并计算 SHA-256 生成只读快照（`.saltnote/local/reader_snapshots/owner-<ulid>/`），通过 OS 锁支持多引擎共存与崩溃后孤儿快照清理；严格校验 100 MiB 上限与源文件版本哈希。
  - 新增 `MaterialStudyState`、`PdfReaderScreen`、`PdfPageViewport` 与跨端 `CachedPdfRenderSession`（桌面端 Apache PDFBox 64 MiB 位图预算 / Android `PdfRenderer` 24 MiB 位图预算、单页 ≤ 200 万像素、按距离逐出远页并预取上下邻页）；统一资料夹、侧栏全部资料、命令面板与普通 `salt-material://` 链接的应用内打开入口，保留「用其他应用打开」，快速出处预览不覆盖阅读续读位置。
  - 支持分页跳转、双指/滚轮缩放平移、本机按 `(material_id, source_hash)` 隔离的续读位置/书签/自定义页段（持久化于 `workflow.sqlite` 的 `reader_prefs` 表）、分批可取消的跨页正文查找（优先当前页，沿用 60 页 / 24 MiB 解压 / 2 MiB 文本提取预算，扫描页与不可提取页明确标记），以及从阅读器预填页码启动现有 v0.7 PDF 生成工作流。
- **统一三类原文锚点、批注、独立手写层与手动摘录制卡（`salt-types` / `salt-crdt` / `:app:composeApp`）**：
  - 在 `salt-types/src/reading.rs` 建立跨端一致的 `PageGeometry` / `PageTransform` 坐标模型，支持 `paragraph`（段落高亮与规范化文本哈希校验，含 Unicode 标量到 UTF-16 选区显式映射）、`region`（归一化矩形框选，适配公式/图表/扫描页）与 `page`（整页便签/引用）三种锚点，在 `material_anchor_details` 容器向后兼容存储扩展详情（兼容 v0.7 既有 `MaterialSourceRef` 与旧客户端回退）。
  - 在 `salt-crdt/src/reading.rs` 新增页面级独立 Loro 容器 `pdf_annotations`、`pdf_ink`（按页内 16 位逻辑坐标量化压缩存储，绝不写入普通页面 `canvas`/`canvas_meta`）与 `study_receipts`（稳定 `operation_id` 幂等提交与墓碑删除不复活）；支持单次 WAL 事务提交摘录子文档与手动闪卡、删除资料前展示全库关联计数警告（笔记/卡片/批注/手写页/已保存回忆）。
  - 抽出可复用手写组件 `StudyInkSurface` 与 `PdfAnnotationUi`（浏览/笔/荧光笔/框选/便签/橡皮/撤销），触控笔模式落笔锁手势、切页自动刷盘。
- **资料反向引用索引、多出处选择与精准往返导航（`salt-intel` / `salt-crdt` / `:app:composeApp`）**：
  - 在 `salt-intel/src/material_links.rs` 新增 4 张可重建派生表（`material_anchors`、`material_mentions`、`material_page_items`、`material_index_meta`），支持全量重建与按页增量刷新，直接索引 v0.7 既有工作流产物及跨页 Markdown `salt-material://` 引用（Kotlin 与 Rust 共享字面链接解析语义、含百分号编码与伪链接过滤）。
  - 升级 `replace_leech_card_with_splits` 在同一 WAL 事务中向拆分后的原子卡继承 `card_source_refs` 来源出处；支持多出处卡片与单页/全资料反查过滤、分页加载及过期版本标记；严格贯彻隐私边界——公开资料反查与统计默认隐藏私密页面标题、正文与计数。
  - 新增 `MaterialLinksState` 与 `MaterialLinksPanel`，支持点击反查跳入笔记/卡片/批注/回忆并在编辑正文安全刷盘后通过 `StudyReturnTarget` 一键返回原 PDF 页码与缩放视口。
- **Salt Atlas 学习地图与按资料范围定向复习（`salt-types` / `salt-intel` / `:app:composeApp`）**：
  - 在 `salt-types/src/learning_map.rs` 与 `salt-intel/src/atlas.rs` 联合 `material_page_items` 与 `fsrs_card_state` 实时聚合每页及自定义页段的关联卡片、未练卡、到期卡、Leech 难点、估算回忆率、批注/笔迹数及回忆汇总（次数、上次时间、是否辅助、采纳遗漏数与补救新卡数），按固定状态优先级（`incomplete` / `unassessed` / `focus_review` / `due_review` / `recently_stable` / `learning`）与可解释原因码渲染并生成优先复习清单。
  - 扩展 `ReviewScope::Material` 与 `IntelService::build_material_review_session`，支持从 Salt Atlas 或阅读器一键「复习这几页」或「空白回忆」；严格保证打开/关闭地图与查看原文绝不写入 `ReviewLog`，仅在复习界面主动评级时写日志并刷新地图状态。
  - 新增 `AtlasState` 与 `SaltAtlasScreen`（整屏网格 + 自定义页段管理 + 单页详情与卡片列表，兼顾文字与图形双编码状态指示）。
- **空白画布主动回忆（Salt Recall）——离线完整闭环与可选多模态 AI 对照（`salt-types` / `salt-crdt` / `salt-canvas` / `salt-workflow` / `salt-router` / `salt-ffi` / `:app:composeApp`）**：
  - **离线完整流程**：支持从阅读器、Salt Atlas 或资料夹选定 1–10 页启动闭卷作答（独立手写画布 + 文本输入 + 可选倒计时 + 显式查看提示标记 `assisted`）；作答与笔迹持久化于 `workflow.sqlite` 的 `recall_attempts` / `recall_strokes` 表（绝不进入普通页面 `canvas` 与云端），支持乐观修订号并发与进程崩溃恢复（`Evaluating` / `Committing` 自动回退或按回执收敛）；交卷后冻结作答并对照原文逐项自评、记录遗漏点与纠错笔记、编辑补救卡草案（提供同范围相似卡去重提示），通过 `VaultStore::commit_recall_review` 在单次 WAL 事务中以 `attempt_id` 幂等写入 `recall_records`、`recall_ink`、`recall_receipts` 及选中卡片/纠错子文档；历史回看支持「复制到笔记画布」（生成独立可编辑副本）与墓碑删除（保留已生成卡片/笔记）。
  - **可选视觉与文本 AI 对照**：`salt-canvas::render_recall_answer_slices` 在内存中将手写作答裁切为 ≤ 4 张有界 WebP 切片（长边 ≤ 1280 px，跳过空白区，绝不写入 `assets/`）；桌面与 Android 平台钩子支持从当前阅读会话原始位图按逆变换裁取原图证据区（`cropPdfBitmapToPngBase64`）；`salt-router::evaluate_material_recall` 统一适配 OpenAI 兼容 / Ollama / Anthropic / Gemini 四协议多图请求，按 `captured_private OR current_page_private OR selected_source_private` 在读取秘钥与发送前硬拦截私密外发（零秘钥读取、零 HTTP 请求），发送前弹出绑定客户端 `preview_token` 与模型/端点/内容指纹的发送预览（任一配置或范围变更立即失效重审），超限（> 40 段落 / > 24,000 字符 / > 4 图 / > 6 MiB）明确报错绝不静默截断，视觉模型报错直接返回 `vision_unsupported` 绝不静默去图降级，错误/取消/重试完整保留用户手动结论，模型建议须逐项「采纳 / 修改 / 忽略」后方可入库。
- **五语本地化与 Markdown 导出说明（`:app:composeApp`）**：
  - 在 `SaltStrings.kt` 新增 `SaltV08BetaStrings` 与嵌套 `SaltV08RecallStrings`（完整覆盖简体中文、繁体中文、English、日本語、한국어 五语，避开 JVM 255 构造参数上限），并在设置与同步页的 Markdown 备份导出入口明确提示批注与回忆原笔迹无法通过 Markdown 导出完整恢复。

### 修复
- 修复资料卡片新增「空白回忆」按钮后，点击 `PageMaterialCard` 卡片区域可能落中子操作按钮的问题：将 `MaterialCardHeading` 设为独立可点击标题区，确保点击资料标题稳定进入阅读器而各子按钮互不遮挡。
- 修复 `salt-workflow/src/recall.rs` 单元测试模块缺少 `PageRange` 导入导致工作区全量编译报错的问题。
- 同步 Android 应用版本为 `versionCode = 9`、`versionName = "0.8.0-beta"`，关于页同步显示 `v0.8-beta (0.8.0-beta)`。

### 测试、基准与构建验证
- **Rust 工作区** `cargo test --workspace --locked --no-fail-fast` 全部通过（**151 passed, 0 failed**，另含 1 项 `--release` 重型基准测试单独运行通过）：涵盖两设备真 QUIC mTLS 局域网同步 + 离线并发冲突/墓碑收敛 + 本地草稿/偏好/路径零外泄 + 本机链接缺文件摘录回退、四协议视觉 AI 回忆对照与零秘钥隐私拦截、101 MiB 超限拒收与零快照泄漏、以及全量索引重建一致性。
- **桌面端测试套件**：`:app:nativeBridge:desktopTest`（**15 passed**）、`:app:composeApp:desktopTest`（**79 passed**，涵盖阅读器、批注手写、反向引用、Salt Atlas、离线/AI 主动回忆、360 dp 紧凑屏与 1280 dp 宽屏、五语完整性反射校验、Markdown 导出提示及 300 页 PDFBox 连续翻页基准）与 `-PsaltnoteReviewRegressions`（**4 passed**）全部通过。
- **桌面端实测性能与同步体积基准（Apple M2 / 8 GiB RAM / macOS 27.0.1）**：
  - 300 页 30.14 MiB 教材 PDF Rust 核心冷开 + 首页提取：P50 **157.4 ms** / P95 **190.7 ms**；Desktop PDFBox 端到端冷开首屏渲染 + 文本读取：P50 **43.7 ms** / P95 **77.5 ms**（目标 ≤ 3,000 ms）。
  - 300 页 PDF 连续翻页 100 次：预取命中 P50 **0.051 ms** / P95 **0.084 ms**（目标 ≤ 150 ms），预取未命中 P50 **4.2 ms** / P95 **6.4 ms**；位图缓存峰值 **59.18 MiB**（严格控制在 64 MiB 桌面预算内），文件描述符净增 **0**，关闭后残留快照 **0**。
  - 1,000 张关联闪卡跨 200 页：单页反查 P50 **2.96 ms** / P95 **9.03 ms**（目标 ≤ 300 ms）；300 页全书 Salt Atlas 摘要 P50 **13.08 ms** / P95 **13.54 ms**（目标 ≤ 300 ms）。
  - 同步体积实测（对照 `salt-sync/src/p2p.rs` 64 MiB 单包上限）：单页 500 笔 PDF 手写 + 10 次手写主动回忆（共 1,100 笔）完整初始同步 `loro_bytes` 仅 **258,669 字节（0.25 MiB，占 64 MiB 上限 0.39%）**；叠加 1,000 张关联闪卡的单页重负载完整初始同步 `loro_bytes` 仅 **677,553 字节（0.65 MiB，占上限 1.01%）**。
  - 压力样本：96.01 MiB 近上限 PDF 打开 + 快照 + 首页读取 **1,019.7 ms**；101 MiB 超限 PDF 立即返回 `input_limit_exceeded` 且无临时文件泄漏。
- **Android ARM64 构建**：`buildRustAndroidArm64`、`assembleDebug`、`assembleRelease` 与 `assembleSmokeAndroidTest` 全部通过；Release 未签名 APK 体积 **23.02 MB**（23,019,599 字节 / 21.95 MiB），远低于 35 MB 门禁上限（`connectedSmokeAndroidTest` 需连接 ARM64 真机或模拟器运行）。

## [v0.7.1-beta] (0.7.1-beta) - 2026-12-12

> Android `versionCode = 8`、`versionName = "0.7.1-beta"`；围绕设置页交付按供应商连接管理与跨协议只读模型发现、窄屏两级分类导航、统一单选下拉菜单，以及串行化保存、密钥隔离与只读连接测试契约。

### 新增
- **跨协议只读模型发现接口（`salt-types` / `salt-router` / `salt-ffi` / `:app:nativeBridge`）**：
  - 在 `salt-types` 新增 `DiscoveredModel` 与 `ModelDiscoveryResult`，在 `salt-router` 实现统一只读 `SaltRouter::discover_models`：
    - **OpenAI 兼容**：基于规范化 Base URL 追加 `/models` 并完整保留自定义网关路径前缀，拒绝非 JSON/HTML 200 门户响应。
    - **Anthropic**：复用 `x-api-key` 与 `anthropic-version: 2023-06-01` 请求 `/v1/models`，支持 `has_more` + `last_id` / `after_id` 游标分页与上限/循环截断保护。
    - **Gemini**：请求 `/v1beta/models`（兼容已带 `/v1beta` 的 Base URL）并处理 `nextPageToken` 分页、剥离 `models/` 前缀，利用 `supportedGenerationMethods` 辅助标注 `text` / `embedding` 能力。
    - **Ollama**：自动剥离推理端点 `/v1` 后缀按根地址请求 `GET /api/tags`。
  - 支持在内存中携带未保存密钥草稿发起只读发现请求，禁止重定向防凭据外泄，所有错误输出严格经密钥脱敏；通过 `SaltEngine::discover_provider_models_json` 与 `SaltNoteClient.discoverProviderModels` 暴露至双端。
- **按 Vault 持有的 `SettingsState` 与供应商连接聚合层（`:app:composeApp`）**：
  - 新增 `SettingsState.kt`，在设置层按 `(kind, normalizedBaseUrl, apiKeyRef)` 将平铺的 `router.json` 聚合为供应商连接卡片，完整保留既有模型本地 ID（兼容旧 Vault、默认路由与已有 PDF 工作流运行），新增模型按连接与远端模型 ID 去重，保存共享连接字段时以单次写入原子更新同组记录。
  - 新增「添加供应商」与连接内「获取模型列表」交互，支持目录搜索、勾选批量添加、手动填入模型 ID、协议能力标签 / 「能力未验证」标注，并区分「目录可见」与「连接已通过 / 配置已变更需重测」状态。
  - 新增切换 Vault 前未保存设置确认对话框（`VaultSwitchUnsavedDialog`），支持「保存并切换」「放弃并切换」「取消」。
- **统一单选控件 `SettingsSelectRow`、窄屏两级导航与五语本地化（`:app:composeApp`）**：
  - 拆出 `SettingsControls.kt`、`SettingsAiModelsSection.kt`、`SettingsSections.kt` 与 `SettingsScreen.kt`；新增基于 Material 3 `DropdownMenu` 的统一 `SettingsSelectRow`（支持按供应商分组、副标题/不可用原因、缺失 ID 显示「当前模型不可用」、纵向滚动与长标签换行），应用于界面语言、AI 输出语言、默认文本/视觉/语音模型、Embedding 模型及默认文档布局。
  - 完善键盘与无障碍体验：`SettingsSelectRow` 打开时焦点落于当前项或首个可用项，桌面端支持 `Tab` / 方向键 / `Enter` / `Esc` 并在关闭后恢复焦点至触发行；开关行升级为整行 `toggleable`（`Role.Switch`），资料默认存储改为纵向 `selectable` 单选（`Role.RadioButton`），交互热区不低于 48 dp；通过 `PlatformBackHandler` 接入 Android `BackHandler`，系统返回键先收起菜单，再从分类详情返回五类列表，最后退出设置。
  - 新增 `SaltV071BetaStrings`（80 项文案），完整覆盖简体中文、繁体中文、English、日本語、한국어 五语，并同步 PDF 工作流模型选择器展示 `连接名 · 模型 ID` 与已添加模型的就地远端模型 ID 编辑（保留原有本地 ID）。

### 修复
- **设置保存、密钥与测试/索引行为修正**：
  - 在 `SaltAppState` 引入 `routerConfigMutex` 与 `providerSecretMutex` 串行化写入，所有异步配置保存按分类合并至目标 Vault 最新已保存基线（避免跨分类互相覆盖），写入失败保留草稿与错误提示并支持重试，切库后隔离旧 Vault 迟到回调与跨 Vault 写入版本号。
  - 强化凭据安全与一致性：新建连接生成的 `vault://provider_<name>_<hex>` 句柄带随机后缀防多 Vault 互相覆盖；修改已保存连接的协议或源地址（scheme/host/port）时自动清空继承的密钥引用与内存草稿，避免旧密钥发送到新主机；AI 保存严格采用「先写密钥、全部成功后再写 `router.json`」顺序；`DesktopSecretVault` 完整传播 macOS Keychain / Linux `secret-tool` 写入失败并脱敏异常文本；无鉴权 OpenAI 兼容端点保留空 `apiKeyRef`，带密钥的 Ollama 代理连接在发现/测试/嵌入/推理链路统一携带 Bearer 鉴权并自动规范化 `/v1` 推理路径；基线配置加载前屏蔽 AI/智能学习误编辑与保存，并在合并连接 `groupId` 时迁移/清理遗留草稿与错误状态。
  - 密钥保存改为写入系统安全库成功后再清空对应草稿，失败时保留输入以便重试；成功更新密钥或修改地址/模型后自动将旧测试结果标记为过期并隐藏「连接已通过」徽章。
  - 移除隐式保存测试路径，连接测试改为严格只读已保存模型配置（并按规范化有效端点判断脏状态，拒绝 Anthropic/Gemini HTML 200 门户并脱敏自定义密钥），存在草稿时提示「请先保存更改后再测试」；更新向量索引严格按已保存配置运行，存在影响索引的待保存字段时提示「先保存设置」，进度、成功报告与失败错误独立呈现。
  - 语言与本机编辑偏好保持即时响应与异步写入，最新写入失败时就地提示未保存并支持重试。
- **统一设置路由与分类内容整理**：
  - 统一首页顶栏、桌面侧栏与命令面板（`SaltCommandPalette`）的设置入口至 `NavTab.Settings`（`openSettings` / `closeSettings`），修复窄屏命令面板无法打开设置、窗口缩窄将设置重置回首页、宽屏 `Sync`/`Hub` 进入设置后缩窄退出残留无效标签，以及单栏分类页按 `Esc` 无法退出设置的问题；`SettingsScreen` 按容器实际可用宽度自适应单/双栏并在缩放与退出重入后保留当前分类与未保存草稿，未完成的添加供应商草稿亦纳入切库未保存保护；所有首帧焦点请求均通过 `withFrameNanos` 与异常保护消除焦点初始化告警。
  - 将 Salt Relay 与 Whisper 地址归入「AI 服务 -> 本地与局域网」；「智能学习」禁用向量检索时清晰展示纯 FTS5 模式并保留旧配置 `embeddingModel` 覆盖项（重复选择同一项不清空，触发行展示实际生效模型）直至改选；「存储与编辑器」整理为「资料库与备份」「附件与 PDF 缓存」「编辑器默认项」三段，明确默认存储模式作用于「添加资料」命令并将清理按钮命名为「清理 PDF 提取缓存」附可重新提取说明；同步关于页版本为 `v0.7.1-beta (0.7.1-beta)`。

### 测试与验证
- Rust 工作区 `cargo test --workspace --locked --no-fail-fast` 全部通过（**108 passed, 0 failed**），新增 17 项测试覆盖四协议模型发现、网关前缀保留、分页与循环/缺游标截断、空对象/`null` 数组/权限错误/HTML 门户拒绝、非法请求头校验、带鉴权与根地址 Ollama 全链路、密钥脱敏与 FFI 只读保证。
- 桌面端 `:app:nativeBridge:desktopTest`（**10 passed**，含 `DesktopSecretVault` macOS/Linux 写入失败传播与脱敏单测）、`:app:composeApp:desktopTest`（**52 passed**，零焦点告警，含新增 `SettingsV071RegressionTest` 10 组完整回归测试）与缺陷回归套件 `-PsaltnoteReviewRegressions`（**4 passed**）全部通过，覆盖多 Vault 密钥句柄隔离、换源/换协议清空旧凭据、密钥先于路由落盘、基线加载前防覆写、连接合并草稿迁移、无鉴权 OpenAI 与鉴权 Ollama、就地编辑远端模型 ID、过期徽章隐藏、360 dp/中等/宽屏缩放与退出路由、菜单键盘焦点恢复与 Esc 层级、旧 Vault/PDF 兼容与五语完整性校验。
- Android ARM64 Debug / Release / SmokeAndroidTest 构建全部通过，Release 未签名 APK 体积 **20.99 MB**（20,987,983 字节），远低于 35 MB 门禁上限。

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
