# SaltNote 系统架构参考文档（v1.0.1-RC）

> 本文档面向开发者日常架构调阅与跨端联调维护，基于当前代码库 **v1.0.1-RC（Android `versionCode = 11`、`versionName = "1.0.1-RC"`，`applicationId = "com.saltnote.alpha"`，Desktop `packageVersion = "1.0.1"`）** 整理，涵盖跨端分层、Loro CRDT 与 SQLite / `salt-backup` 存储体系、UniFFI `SaltEngine` + `VaultRecoveryService` 双门面、核心子系统（双模画布、文档严格选区、双模式资料夹、PDF 应用内阅读与批注 / 反查 / Salt Atlas / Salt Recall、学习目标与今日动态排程、Salt Exam 闭卷测验与错题复练、回收站与版本历史、加密完整备份与冷重启恢复、BYOK 路由与隐私边界、双引擎同步、v1.0.1-RC 跨端 UI/UX 主题与窗口策略架构）以及构建验证速查。

---

## 1. 系统总览与设计原则

SaltNote 是一款**本地优先（Local-First）、零中心后端依赖、支持 BYOK 多模态 AI、双模手写/Markdown 与双模式资料夹**的知识管理与主动学习应用，核心设计遵循四条原则：

1. **共享 Rust 内核单一真源**：CRDT 文档状态、16 字节湿墨压缩与空间索引、双模式资料存储、AI 路由与隐私守卫、SQLite 全文/向量/FSRS 检索、WebDAV 与局域网 QUIC 同步均收敛在 Rust 工作区（[Cargo.toml](../rust/Cargo.toml)），Android 与桌面端 UI 仅负责呈现、手势采集与平台托管能力。
2. **权威 CRDT + 可重建派生索引分离**：`.loro` 文档与增量 `.delta` 是唯一跨设备权威真相；SQLite 检索与学习洞察索引完全从 CRDT 状态派生，随时可无损重建。
3. **凭据与本机/私密数据严格物理隔离**：API Key、WebDAV 密码等机密仅存系统安全库（Keystore / DPAPI / Keychain / SecretService）；本机文件路径/Android `content://` URI（`material_links.json`）仅存 `.saltnote/local/` 绝不入云；私密内容在触及网络与秘钥查找前强制拦截。
4. **优雅降级与离线可用**：所有局部智能能力（FTS5 中英文与资料元数据检索、Related Sparks、Inbox 目标页推荐、Mastery Radar、Leech 判定、Focus 微复习计划）均不依赖网络或外部 AI 模型。

### 核心技术栈与版本（源自 [libs.versions.toml](../gradle/libs.versions.toml) 与各 `Cargo.toml`）

| 层次 | 关键技术 / Crate / 依赖 | 版本 | 主要职责 |
| :--- | :--- | :--- | :--- |
| **SaltNote** | Android / Desktop 应用版本 | `v1.0.1-RC` / `1.0.1-RC` | Android `versionCode = 11`（`com.saltnote.alpha`），Desktop 安装包数字版本 `1.0.1` |
| **加密完整备份** | `salt-backup` (`age` + `zip`) | `0.13` / `9.10` (`deflate-flate2-zlib-rs`) | 纯 Rust 流式 scrypt + ChaCha20-Poly1305 加密 ZIP64 `.saltbackup` 归档与严格预检验签 |
| **Android & Kotlin** | AGP / Kotlin / Compose Multiplatform | `9.1.0` / `2.3.20` / `1.10.2` | 跨平台 UI 框架与 Android 构建工具链（`minSdk 29` / `targetSdk 36` / `compileSdk 37`） |
| **跨语言桥接** | `uniffi` + `uniffi-bindgen` / JNA | `0.28.3` / `5.16.0` | 生成 Kotlin 绑定、`async_runtime = "tokio"` 异步服务与回调接口 |
| **CRDT 文档核心** | `loro` / `sha2` / `chrono` | `1.10` | Loro 多容器 CRDT 文档、本地 WAL 崩溃恢复、`.md` 投影、内容寻址资产哈希与工作流原子提交 |
| **画布与图形引擎** | `rstar` / `image` (PNG/JPEG/WebP) | `0.12` / `0.25` | R-Tree 空间索引、OneEuro 滤波、WebP 切片与图片资产管线 |
| **PDF 提取与工作流** | `lopdf` / `pulldown-cmark` / Apache PDFBox / Android `PdfRenderer` | `0.48` / `0.13` / `3.0.8` / API 29+ | Rust 统一逐页正文提取与链接净化、节点工作流引擎与本地缓存、桌面端 PDFBox 预览、Android 原生 `PdfRenderer` 预览 |
| **本地索引与复习** | `rusqlite` (`bundled`) / `fsrs` | `0.32` / `7.0` | SQLite WAL + FTS5 (`unicode61`)、分块向量检索、工作流本机库与 FSRS 排程 |
| **AI 协议路由** | `reqwest` (`rustls-tls-webpki-roots`) / `tokio` | `0.12` / `1` | OpenAI Compatible / Anthropic / Gemini / Ollama SSE 流式、Embeddings 与只读模型发现 |
| **双引擎同步** | `opendal` (`services-webdav`) / `quinn` / `mdns-sd` / `rcgen` / `rustls` | `0.51` / `0.11` / `0.11` / `0.13` / `0.23` | WebDAV 单写者增量同步与局域网 mDNS + QUIC mTLS (`SLTV2`) P2P 同步/中继 |
| **UI 生态组件** | `latex-renderer` / `zxing` / `CameraX` / `Glance` | `1.6.3` / `3.5.3` / `1.4.2` / `1.1.1` | KaTeX 公式渲染、二维码配对生成与扫码、快捷拍照与桌面小组件 |

---

## 2. 仓库结构与模块依赖拓扑

```mermaid
flowchart TD
    AND[":app:androidApp\n(MainActivity / ShareIngestActivity / Widget / QuickTiles / FileProvider / PdfRenderer)"] --> UI
    UI[":app:composeApp\n(Compose Multiplatform UI + SaltAppState + MaterialStudyState + SettingsState + PlatformHooks)"] --> NB
    NB[":app:nativeBridge\n(SaltNoteClient / Reading & LearningMap & Recall & WorkflowModels / SecretVault / UniFFI)"] -->|"JNI / JNA"| FFI
    FFI["salt-ffi (saltnote_ffi)\nSaltEngine + 独立 VaultRecoveryService + FfiError"] --> CRDT["salt-crdt\n(Loro CRDT + WAL/锁 + 计划/测验/回收站原子提交)"]
    FFI --> BACKUP["salt-backup\n(Pure-Rust age + ZIP64 流式加密备份与安全解包)"]
    FFI --> CANVAS["salt-canvas\n(1Euro + rstar R-Tree + Bounded WebP Recall Slicing)"]
    FFI --> WORKFLOW["salt-workflow\n(lopdf Reader & Extract + DAG + Recall/Exam + history.sqlite)"]
    FFI --> INTEL["salt-intel\n(SQLite FTS5 + Planner + Mistakes + Backlinks + Atlas + FSRS 7)"]
    FFI --> ROUTER["salt-router\n(BYOK Router + Model Discovery + Recall & Exam AI + Privacy Guard)"]
    FFI --> SYNC["salt-sync\n(WebDAV Remote Compat + QUIC SLTV2 + SaltRelay)"]
    BACKUP --> TYPES
    WORKFLOW --> CRDT
    WORKFLOW --> ROUTER
    SYNC --> CRDT
    SYNC --> ROUTER
    INTEL --> CRDT
    INTEL --> CANVAS
    CRDT --> TYPES["salt-types\n(Shared DTO / Workflow Types / Error / Privacy Guard)"]
    CANVAS --> TYPES
    WORKFLOW --> TYPES
    INTEL --> TYPES
    ROUTER --> TYPES
    SYNC --> TYPES
    FFI --> TYPES
    UB["rust/uniffi-bindgen"] -.->|"Generate Kotlin Bindings"| NB
```

### Rust 工作区成员（[rust/Cargo.toml](../rust/Cargo.toml)）

| Crate / Binary | 核心源码 | 职责摘要 |
| :--- | :--- | :--- |
| `salt-types` | [lib.rs](../rust/crates/salt-types/src/lib.rs), [plan.rs](../rust/crates/salt-types/src/plan.rs), [exam.rs](../rust/crates/salt-types/src/exam.rs), [recovery.rs](../rust/crates/salt-types/src/recovery.rs), [workflow.rs](../rust/crates/salt-types/src/workflow.rs), [reading.rs](../rust/crates/salt-types/src/reading.rs), [learning_map.rs](../rust/crates/salt-types/src/learning_map.rs), [recall.rs](../rust/crates/salt-types/src/recall.rs) | 全局错误 `SaltError` 与稳定错误码、格式版本常量、笔刷与盐晕预设、资料/阅读/反查/Atlas/回忆模型；v1.0-RC 新增学习目标与计划事件 DTO、Salt Exam 毫分制计分/客观自动判分/闭卷视图/错题 DTO、完整备份/恢复/体检/诊断/回收站/版本历史与远端兼容性契约 |
| `salt-backup` | [lib.rs](../rust/crates/salt-backup/src/lib.rs) | v1.0-RC 新增纯 Rust 流式加密归档库（`age` scrypt + ChaCha20-Poly1305 + ZIP64），提供路径穿越/符号链接/大小写碰撞/未知必需组件/体积上限与 EOF 完整认证预检及临时目录清理 |
| `salt-canvas` | [lib.rs](../rust/crates/salt-canvas/src/lib.rs) | `OneEuroFilter` 笔迹平滑、16B/点二进制压缩、LOD 三角网格细分、`CanvasSpatialIndex` (`rstar`) 视口/橡皮擦/套索查询、WebP 切片渲染、有界 WebP 回忆/测验手写作答切片与 Markdown 游标上下文提取 |
| `salt-crdt` | [lib.rs](../rust/crates/salt-crdt/src/lib.rs), [recovery.rs](../rust/crates/salt-crdt/src/recovery.rs), [study_plan.rs](../rust/crates/salt-crdt/src/study_plan.rs), [exam.rs](../rust/crates/salt-crdt/src/exam.rs), [trash.rs](../rust/crates/salt-crdt/src/trash.rs), [workflow.rs](../rust/crates/salt-crdt/src/workflow.rs), [reading.rs](../rust/crates/salt-crdt/src/reading.rs), [recall.rs](../rust/crates/salt-crdt/src/recall.rs) | `VaultPaths`、`VaultStore`、独占 `writer.lock` 与维护锁、只读 `inspect_vault`、WAL `sync_data` + 截断前取证拷贝、升级检查点与冷重启逻辑哈希校验、脱敏便携配置、根文档学习目标/计划事件事务与多端冲突收敛、基于 `operation_id` 的幂等复习日志、`commit_exam_review` 单页原子提交、`trash_events` 统一墓碑与安全恢复 |
| `salt-workflow` | [lib.rs](../rust/crates/salt-workflow/src/lib.rs), [exam.rs](../rust/crates/salt-workflow/src/exam.rs), [history.rs](../rust/crates/salt-workflow/src/history.rs), [portable.rs](../rust/crates/salt-workflow/src/portable.rs), [store.rs](../rust/crates/salt-workflow/src/store.rs), [pdf.rs](../rust/crates/salt-workflow/src/pdf.rs), [reader.rs](../rust/crates/salt-workflow/src/reader.rs), [recall.rs](../rust/crates/salt-workflow/src/recall.rs) | `lopdf` 逐页正文提取与安全预算、工作流节点图与模板、`ReaderManager` 只读阅读快照、本机回忆草稿；v1.0-RC 新增 `workflow.sqlite` 版本化迁移与 Salt Exam 6 张表（离线 SplitMix64 组卷、防时钟回拨计时、崩溃恢复）、独立本机版本历史库 `HistoryStore`（`history.sqlite` + `history_blobs/`、10 分钟节流、段落 LCS Diff 与副本/覆写恢复）以及便携草稿导入导出 |
| `salt-intel` | [lib.rs](../rust/crates/salt-intel/src/lib.rs), [planner.rs](../rust/crates/salt-intel/src/planner.rs), [exam_index.rs](../rust/crates/salt-intel/src/exam_index.rs), [material_links.rs](../rust/crates/salt-intel/src/material_links.rs), [atlas.rs](../rust/crates/salt-intel/src/atlas.rs) | `IntelEngine`、`pages_fts`、分块向量混合 RRF、`fsrs_card_state`、资料反查（含 `ExamItem`/`Mistake`）、Salt Atlas（含 `exam_count`/`open_mistake_count`）；v1.0-RC 新增纯函数今日/7 天排程器与错题跨自然日晋级投影 |
| `salt-router` | [lib.rs](../rust/crates/salt-router/src/lib.rs), [exam_ai.rs](../rust/crates/salt-router/src/exam_ai.rs) | `SaltRouter`、`enforce_privacy_guard`、SSE 多轮对话、只读四协议模型发现、PDF 工作流与视觉回忆对照；v1.0-RC 新增四协议 Salt Exam 出题与主观题批改（前置零秘钥隐私拦截与单题失败隔离） |
| `salt-sync` | [lib.rs](../rust/crates/salt-sync/src/lib.rs), [p2p.rs](../rust/crates/salt-sync/src/p2p.rs), [webdav.rs](../rust/crates/salt-sync/src/webdav.rs) | `WebDavSyncClient`（新增 `.saltnote/sync/vault_meta.json` 远端兼容性预检、恢复配置防上传守卫与 `FullRetention` 资产同步）与 `LanP2pNode`（QUIC mTLS 1.3 `SLTV2` + `SaltRelay`） |
| `salt-ffi` | [lib.rs](../rust/crates/salt-ffi/src/lib.rs), [maintenance.rs](../rust/crates/salt-ffi/src/maintenance.rs), [plan.rs](../rust/crates/salt-ffi/src/plan.rs), [exam.rs](../rust/crates/salt-ffi/src/exam.rs), [workflow.rs](../rust/crates/salt-ffi/src/workflow.rs), [reader.rs](../rust/crates/salt-ffi/src/reader.rs), [recall.rs](../rust/crates/salt-ffi/src/recall.rs) | `saltnote_ffi` 双门面：导出活跃 Vault `SaltEngine`（含计划、Salt Exam、错题、回收站、版本历史、体检、加密备份、诊断与远端兼容预检全套接口）以及打开前独立无状态 `VaultRecoveryService` |
| `uniffi-bindgen` | `rust/uniffi-bindgen` | 构建期从 `saltnote_ffi` 产物生成 Kotlin UniFFI 绑定 |

### Gradle 模块（[settings.gradle.kts](../settings.gradle.kts)）

| Gradle 模块 | 关键源码 | 职责摘要 |
| :--- | :--- | :--- |
| `:app:nativeBridge` | [SaltClient.kt](../app/nativeBridge/src/commonMain/kotlin/com/saltnote/bridge/SaltClient.kt), [SaltModels.kt](../app/nativeBridge/src/commonMain/kotlin/com/saltnote/bridge/SaltModels.kt), [NativeSaltClient.kt](../app/nativeBridge/src/jvmAndroidMain/kotlin/com/saltnote/bridge/NativeSaltClient.kt) | 定义跨平台 `SaltNoteClient` / `SecretVault` 接口、Kotlin DTO（含资料与扩展 `LocalUiPrefsDto`）、JVM/Android 统一 JNI 适配及系统安全存储实现（[AndroidSecretVault.kt](../app/nativeBridge/src/androidMain/kotlin/com/saltnote/bridge/AndroidSecretVault.kt)、[DesktopSecretVault.kt](../app/nativeBridge/src/desktopMain/kotlin/com/saltnote/bridge/DesktopSecretVault.kt)） |
| `:app:composeApp` | [SaltNoteApp.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/SaltNoteApp.kt), [SaltAppState.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/SaltAppState.kt), [PlatformHooks.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/platform/PlatformHooks.kt) | 自适应 Compose Multiplatform UI、状态容器、5 语本地化、桌面启动入口（[Main.kt](../app/composeApp/src/desktopMain/kotlin/com/saltnote/desktop/Main.kt)）与桌面/Android 平台钩子 |
| `:app:androidApp` | [MainActivity.kt](../app/androidApp/src/main/kotlin/com/saltnote/android/MainActivity.kt), [SaltClientRegistry.kt](../app/androidApp/src/main/kotlin/com/saltnote/android/SaltClientRegistry.kt), [AndroidManifest.xml](../app/androidApp/src/main/AndroidManifest.xml) | Android 宿主与系统集成：SAF `OpenDocument` 文件选择与持久化 URI 授权、`FileProvider`（`${applicationId}.fileprovider` + [saltnote_file_paths.xml](../app/androidApp/src/main/res/xml/saltnote_file_paths.xml)）外部打开桥接、系统分享接收、Glance 小组件、Quick Settings 磁贴、CameraX/权限桥接、打包 `arm64-v8a` APK |

---

## 3. 双层存储架构（权威 CRDT + 可重建派生索引）

### 3.1 Vault 磁盘布局（定义于 [salt-crdt](../rust/crates/salt-crdt/src/lib.rs) `VaultPaths`）

```text
<vault_root>/
├── pages/                                      # 可阅读/可同步：每页对应 {page_id}.loro + {page_id}.md 投影
├── assets/                                     # 可同步二进制资产（照片、语音及 VaultAsset 资料，SHA-256 内容寻址）
└── .saltnote/
    ├── config/                                 # 共享配置（严禁写入明文密码/API Key）
    │   ├── router.json                         # BYOK 模型端点与 Grounding / Embedding 设置
    │   ├── halo_presets.json                   # Halo 预设列表（open 时自动补齐 builtin.emerald_tutor）
    │   └── webdav.json                         # WebDAV 地址、root_path 与 password_key_ref
    ├── sync/                                   # 多端协同增量与清单区
    │   ├── manifests/{device_id}.json          # 各设备版本向量 (Version Vector) 与清单
    │   └── deltas/{device_id}/{ts}_{seq}.delta # 序列化 DeltaPacket 增量包
    └── local/                                  # [同步硬编码忽略] 严禁上传 WebDAV 或写入 CRDT delta
        ├── index.sqlite                        # SQLite WAL 派生检索/FSRS/分块向量/资料反查/Atlas/错题索引库
        ├── workflow.sqlite                     # 本机 PDF 缓存、工作流、阅读偏好、回忆草稿与 Salt Exam 6 张草稿表
        ├── history.sqlite                      # v1.0-RC 本机版本历史索引库（自动节流/删前/固定快照元数据）
        ├── history_blobs/                      # v1.0-RC 内容寻址版本历史快照正文与笔迹载荷
        ├── writer.lock                         # v1.0-RC 独占写者文件锁，防止多进程并发写入损坏 Vault
        ├── config_sync_guard.json              # v1.0-RC 恢复后配置未复核守卫（防止自动上传脱敏配置）
        ├── workflow_snapshots/                 # 工作流只读运行快照（运行结束或清理时回收）
        ├── reader_snapshots/                   # v0.8-beta 阅读会话只读快照（按 owner-<ulid> 进程锁目录隔离，关闭释放、重启清理孤儿）
        ├── wal.bin                             # 本地崩溃恢复预写日志 (Write-Ahead Log)
        ├── cache/slices/                       # Canvas WebP 局部切片缓存
        ├── device_state.json                   # 当前设备 ID、名称与本地同步修订号
        ├── paired_peers.json                   # 已配对 LAN 设备及 Ed25519 指纹列表
        ├── sync_prefs.json                     # 自动同步、计费网络与镜像策略偏好
        ├── material_links.json                 # 本机 LocalMaterialBinding 映射 (material_id -> 路径 / URI)
        └── ui_prefs.json                       # 界面、笔刷、最近访问记录与编辑器/资料/默认布局本机偏好
```

### 3.2 Loro CRDT 容器 Schema

- **根文档 `VAULT_ROOT_DOC_ID` (`"__vault_root__"`)**
  - `inbox`（`LoroMap`）：v0.1 兼容采集容器（只读/迁移保留）。
  - `inbox_v2`（`LoroMap`）：v0.2+ 并发安全盐池，各字段独立键写入，支持多端并发 AI 富化与 `consume_into_page` 归档不互相覆盖。
  - `study_goals` / `study_goal_revisions` / `plan_events`（`LoroMap` / `LoroList`）：v1.0-RC 新增，由 `commit_root_edit` 写入，存储多目标范围与预算、多端并发修订候选与冲突收敛记录，以及追加式计划任务事件日志。
- **单页文档（每个 `page_id` 对应独立 `LoroDoc`）**
  - `meta` (`LoroMap`)：`page_id`、`title`、`mode` (`study` / `journal`)、`is_private`、`tags`、`created_at_utc`、`updated_at_utc`、`is_deleted`（墓碑删除防复活）。
  - `body` (`LoroText`)：主文档（`MAIN_DOC_ID = "main"`）Markdown 正文。
  - `doc_body_{doc_id}` (`LoroText`) + `doc_meta` (`LoroMap`)：v0.3+ 多子文档正文与元信息（如 `doc_{ulid}`）。
  - `canvas` (`LoroMap`) + `canvas_meta` (`LoroMap`)：多画布容器（含默认 `MAIN_CANVAS_ID = "main"` 与 `cvs_{ulid}`），内部存储笔画二进制包、图片节点 `CanvasImageNode` 与删除/变换墓碑。
  - `materials` (`LoroMap`)：v0.5b 新增，通过 `ensure_mergeable_map` 为每个 `material_id` 维护并发安全的子 `LoroMap`，记录 `title`、`file_name`、`file_ext`、`mime_type`、`kind`、`storage_mode`、`asset_rel_path`、`asset_hash`、`file_size_bytes`、`source_device_id`、`source_device_name`、`note`、`sort_order`、`created_at_utc`、`updated_at_utc` 与 `deleted` 墓碑；并发重命名、修改备注、升级为 `VaultAsset` 与删除互不整体覆盖。本机文件路径 / Android 内容 URI 单独写入 `.saltnote/local/material_links.json`，绝不进入 CRDT 状态。
  - `halos` (`LoroMap`)：盐晕标注与 AI 结果，v0.5a 向后兼容扩展了 `thread: Vec<HaloTurn>`、`citations: Vec<HaloCitation>`、`source_is_private: bool`（老版本反序列化自动提供默认值）。
  - `cards` (`LoroMap`)：FSRS 闪卡主数据，v0.5a 扩展了 `card_kind`（如 `"atomic_split"`）、`hint_text`、`misconception_note` 及归档标志。
  - `fsrs_logs` (`LoroList`)：追加写复习事件日志，与 `cards` 分离以避免多端并发复习相互覆盖。
  - `material_source_refs` / `card_source_refs` / `workflow_receipts` (`LoroMap`)：v0.7b 新增，分别存储资料段落出处（`ref_id -> MaterialSourceRef`）、闪卡与出处的关联映射（`card_id -> Vec<ref_id>`，独立于 `cards` 以兼容旧版编辑卡片时的 JSON 序列化），以及工作流提交幂等回执（`run_id -> WorkflowCommitReceipt`）；三者与新子文档、选中卡片在同一 `commit_page_edit` WAL 事务中原子落盘并随页面 `.delta` 同步。
  - `material_anchor_details` / `pdf_annotations` / `pdf_ink` / `study_receipts` (`LoroMap`)：v0.8-beta 新增，向后兼容扩展三类原文锚点详情（`paragraph` / `region` / `page` + `PageGeometry`）、PDF 批注（墓碑删除防复活）、独立按页量化压缩的 PDF 手写笔迹（绝不混入页面 `canvas`/`canvas_meta`），以及基于 `operation_id` 的幂等提交回执；全部纳入 `compute_page_state_hash` 规范化哈希校验。
  - `recall_records` / `recall_ink` / `recall_receipts` (`LoroMap`)：v0.8-beta 新增，以 `attempt_id` 为幂等键通过 `VaultStore::commit_recall_review` 在单次 WAL 事务中原子落盘已确认回忆记录、独立按需加载的回忆原笔迹（与普通笔记画布彻底分离，用户主动点击「复制到笔记画布」才创建独立可编辑副本）、选中补救卡、可选纠错子文档与回执。未确认的本机草稿与未采纳 AI 建议仅驻留 `workflow.sqlite`，绝不进入 CRDT 与同步。
  - `exam_records` / `exam_ink` / `mistake_events` / `exam_receipts` / `trash_events` (`LoroMap` / `LoroList`)：v1.0-RC 新增，以 `commit_hash` 单页原子幂等写入确认后的 Salt Exam 测验记录、独立测验笔迹、错题事件流与回执（绝不伪造 `fsrs_logs`），以及覆盖页面/子文档/画布/资料/卡片/记录的统一墓碑与恢复事件流（全部纳入 `canonical_study_state` 逻辑哈希）。
- **持久化、WAL 压缩与安全边界**：所有对 `LoroDoc` 的修改先受 `wal_lock` 保护写入 `.saltnote/local/wal.bin`；`VaultStore::open` 启动时先重放磁盘 `deltas/`，再重放未刷盘的 `wal.bin`；`flush_page_delta` 仅在落盘前后 `oplog_vv` 未继续变化时移除脏标记，防止并发写入漏刷盘；`flush_all_dirty_deltas()` 在全部干净落盘后通过 `try_compact_wal_if_clean()` 严格按锁序安全截断压缩 `wal.bin`；`import_delta_packet_bytes` 强制校验 `device_id`/`page_id` 合法路径段以防目录穿越；Markdown 导出使用 `page_id` 末尾 8 位随机段避免同名碰撞并禁止导出到当前 Vault 内部；Leech 卡拆分（`replace_leech_card_with_splits`）在单次 WAL 写入中同时归档原卡并生成 1–3 张新原子卡，保留复习日志完整性。

### 3.3 SQLite 派生索引 Schema（`IntelEngine` in [salt-intel](../rust/crates/salt-intel/src/lib.rs)）

数据库运行于 `PRAGMA journal_mode = WAL; PRAGMA synchronous = NORMAL;`，由 `IntelEngine::spawn_background_listener` 监听 `DocChangeEvent` 实时更新，并可在损坏或升级时调用 `rebuild_from_vault` 全量重建：

| 表 / 虚表名称 | 类型 / 索引 | 存储内容与用途 |
| :--- | :--- | :--- |
| `pages_meta` | 普通表（含 `tags_json` 列迁移） | 页面 `page_id`、`title`、`is_private`、`updated_at_utc`、`tags_json`，供标签匹配、隐私过滤与火花推荐使用 |
| `pages_fts` | `FTS5` (`unicode61`) | 通过 `tokenize_cjk_and_latin` 对 CJK 字符与拉丁词干混合分词；v0.5b `snapshot_index_content` 会附加该页活跃资料的 `title`、`file_name`、`file_ext` 与 `note`，使全文搜索可直接命中 PPT/DOCX/XLSX/PDF 等资料 |
| `fsrs_card_state` | 普通表 + `idx_fsrs_due(due_at_utc)` | 从 `cards` + `fsrs_logs` 回放计算的当前 FSRS `stability` / `difficulty` / `reps` / `lapses` / `state` / `due_at_utc` / `archived`，支撑微复习计划与 Mastery Radar |
| `page_chunks` | 普通表 + `idx_chunks_page(page_id)` | `split_markdown_into_chunks` 生成的文档分块（含主/子文档 `doc_id`、`heading`、原文偏移量 `char_offset` 与内容哈希）；刻意**仅切分 Markdown 正文而不包含资料元数据**，避免污染 AI Grounding 与向量空间，同时不膨胀 `.loro` 文件体积 |
| `chunks_fts` | `FTS5` (`unicode61`) | 对 `page_chunks` 标题与正文分词索引，支撑离线 Vault Grounding 与 Inbox 归档建议 |
| `chunk_embeddings` | 复合主键 `(chunk_id, model_id)` | 可选存储 `dims`、浮点向量 `vector_blob` 与 `content_hash`，用于混合检索（Cosine + RRF 重排） |
| `material_anchors` / `material_mentions` / `material_page_items` / `material_index_meta` | 普通表 + 资料/页码索引 | v0.8-beta 新增可重建资料反查索引表，索引跨页 `salt-material://` 链接、出处锚点、闪卡、批注、手写页与已保存回忆，支撑全资料/单页反查与 Salt Atlas 聚合（支持全量重建与按页增量刷新，私密源严格隔离） |

---

## 4. 跨语言桥接（UniFFI & `:app:nativeBridge`）

`salt-ffi` 将复杂的并发、I/O 与模型路由封装为少而稳的强边界接口：

- **导出核心对象（[salt-ffi/src/lib.rs](../rust/crates/salt-ffi/src/lib.rs)）**：
  - `SaltEngine`：应用级单实例入口（`open(vault_path, device_name, secret_store)`），内部持有共享 `VaultStore`、全局 Tokio 运行时、`IntelEngine`、`SaltRouter` 与可选 `LanP2pNode`。
  - `InboxService` / `IntelService`：带有 `#[uniffi::export(async_runtime = "tokio")]` 的异步业务服务，覆盖 Inbox 采集/富化/消费以及微复习与聚焦微复习会话构建。
  - `HaloCancelHandle`：跨语言取消句柄（包裹 `CancellationToken`），控制流式 Halo 与 Weakness Briefing 中止。
- **跨语言回调与异常**：
  - `PlatformSecretStore`：Kotlin 侧实现 `get_secret(key_ref)`，供 Rust `SaltRouter` 与 `WebDavSyncClient` 在真正发起网络请求前按需解析凭据。
  - `HaloStreamCallback`：`on_delta(chunk)`、`on_complete(full_markdown, halo_json)`、`on_error(code, message)` 驱动流式气泡与简报。
  - `FfiError`：映射 `PrivacyBlocked`、`NotFound`、`InvalidInput`、`Cancelled`、`Internal`（内部错误自动经过 `redact_sensitive_text` 脱敏）。
- **Kotlin 桥接层**：[SaltNoteClient](../app/nativeBridge/src/commonMain/kotlin/com/saltnote/bridge/SaltClient.kt) 定义 `commonMain` 跨平台接口，[NativeSaltClient](../app/nativeBridge/src/jvmAndroidMain/kotlin/com/saltnote/bridge/NativeSaltClient.kt) 在 `jvmAndroidMain` 共享 UniFFI 调用与 `kotlinx.serialization` JSON 编解码；基础对象采用强类型 UniFFI Record，迭代频繁的复杂快照、资料与 AI 负载通过 `*_json` 通道传回并反序列化到 [SaltModels.kt](../app/nativeBridge/src/commonMain/kotlin/com/saltnote/bridge/SaltModels.kt)，大幅降低二进制绑定破坏风险。
- **v0.5b 资料管理通道与零 JNA 大内存拷贝导入**：
  - `SaltEngine` 新增 8 个资料相关方法并同步触发 `reindex_page_in_intel`：`add_page_material_local_link_json`、`import_page_material_file_json`、`convert_material_to_vault_asset_json`、`rebind_local_material_link`、`update_page_material_json`、`delete_page_material`、`list_page_materials_json`、`list_all_materials_json`。
  - 大文件导入（最高支持 100 MiB，`MAX_VAULT_MATERIAL_BYTES`）不经过跨 JNA `ByteArray` 传递，避免移动端 OOM：Desktop 直接把本地绝对路径传给 Rust；Android 通过 `stageMaterialSourceFile` 以 64 KiB 缓冲区将 SAF `content://` 流式复制到 `cacheDir/material_import_*.<ext>`（超出上限立即删除临时文件并中止），再交由 Rust `read_material_file` 校验读取并按 SHA-256 写入 `assets/`，完成后调用 `deleteStagedMaterialFile` 清理临时文件。
- **v0.7b PDF 工作流与出处通道（[salt-ffi/src/workflow.rs](../rust/crates/salt-ffi/src/workflow.rs)）**：
  - `SaltEngine` 新增 19 个工作流与出处方法及轻量回调 `WorkflowProgressListener`（仅推送 `run_id`、`step_id`、`status`，正文按需通过 `get_workflow_run_json` / `get_workflow_extracted_pages_json` 读取）：涵盖节点描述与图校验（`list_workflow_node_types_json`、`validate_workflow_json`）、模板 CRUD（`list/save/delete_workflow_template*`）、异步运行与恢复（`start_pdf_workflow`、`confirm_partial_extraction`、`retry_workflow_generation`、`cancel_workflow`、`discard_workflow_run`、`cleanup_workflow_cache_json`）、乐观修订号审核与原子入库（`update_workflow_review_json`、`commit_workflow_review_json`），以及跨端原文定位（`resolve_material_source_json`、`extract_material_pdf_page_json`、`get_card_material_sources_json`）。
  - 启动本地/Android `content://` PDF 运行时，`SaltEngine::start_pdf_workflow` 在返回前即持有已打开的只读文件句柄并落盘不可变运行快照，Android 侧可在返回后立即安全删除临时暂存文件；切换 Vault 或 `SaltEngine::drop` 时统一取消该引擎所有活动任务并隔离迟到回调。
- **v0.7.1-beta 只读模型发现通道**：
  - `SaltEngine::discover_provider_models_json(kind, base_url, api_key_ref, api_key_override)` 与 `SaltNoteClient.discoverProviderModels` 以严格只读方式请求四协议模型目录（支持内存态草稿密钥 `api_key_override` 仅用于本次请求，绝不写入 `router.json` 或系统安全库，且禁用 HTTP 重定向与强制错误脱敏）。
- **v0.8-beta PDF 阅读、批注、反查、Salt Atlas 与主动回忆通道（[salt-ffi/src/reader.rs](../rust/crates/salt-ffi/src/reader.rs)、[salt-ffi/src/recall.rs](../rust/crates/salt-ffi/src/recall.rs)）**：
  - `SaltEngine` 导出 20 个阅读与学习地图接口（`open/close/shutdown_pdf_reader*`、`prepare/discard_pdf_reader_stage`、`read_pdf_page_json`、`get_pdf_page_overlay_json`、`apply_pdf_annotation_json`、`append/erase_pdf_ink_json`、`create_material_citation_json`、`commit_material_excerpt_json`、`get_material_linked_counts_json`、`search_pdf_text_json` + `StudyProgressListener`、`cancel_study_task`、`get/save_reader_prefs_json`、`parse_material_links_json`、`get_material_atlas*`）、反查与索引重建接口（`list_material_backlinks_json`、`attach_card_material_sources`、`rebuild_study_index`），以及 15 个主动回忆接口（`start/load/list_recall*`、`save_recall_answer_json`、`append/erase_recall_ink_json`、`reveal_recall_json`、`update/commit_recall_review_json`、`discard_recall`、`delete_recall_record`、`copy_recall_ink_to_canvas_json`、`list_recall_similar_cards_json`、`prepare_recall_evaluation_json`、`evaluate_recall_json`）；`IntelService` 新增 `build_material_review_session`。
  - `prepare_recall_evaluation_json` 颁发仅在当前 `SaltEngine` 有效的 `preview_token`（`Drop` 时清空），绑定内容/范围指纹、模型、端点与隐私状态，任何配置漂移在 `evaluate_recall_json` 时即报错要求重新预览；`StudyTasks` 在切换 Vault 或释放 `SaltEngine` 时统一取消活动查找与 AI 评估任务。
- **凭据安全存储**：
  - Android（[AndroidSecretVault.kt](../app/nativeBridge/src/androidMain/kotlin/com/saltnote/bridge/AndroidSecretVault.kt)）：使用 `AndroidKeyStore` 生成 AES-256-GCM 主密钥（别名 `saltnote_byok_master_v1`），密文按 `IV (12B) + Ciphertext` 存在应用私有 `SharedPreferences` (`saltnote_encrypted_secrets`)。
  - Desktop（[DesktopSecretVault.kt](../app/nativeBridge/src/desktopMain/kotlin/com/saltnote/bridge/DesktopSecretVault.kt)）：Windows 使用 JNA DPAPI 存入 `%LOCALAPPDATA%\SaltNote\secrets\*.dpapi`；macOS 存入 Keychain (`security`)；Linux 存入 `secret-tool`。

---

## 5. 核心子系统设计

### 5.1 双模画布与低延迟湿墨（[salt-canvas](../rust/crates/salt-canvas/src/lib.rs) + `PlatformInkSurface`）

1. **实时湿墨层**：Android 在 `PlatformInkSurface` 使用硬件加速与 `androidx.input:input-motionprediction` 预测笔迹路径，支持仅手写笔防误触（`stylusOnlyMode`）与内联画布滚动透传；Desktop 将鼠标速度映射为模拟压感与滚轮/双指缩放。
2. **数据压缩、平滑与异步渲染缓存**：抬笔后原始采样经 `OneEuroFilter` 去抖，以每点 **16 字节**的紧密二进制结构写入 Loro（`compress_stroke`），支持实时 `tessellate_stroke` LOD 网格三角化渲染，兼顾 10,000+ 笔画页面流畅缩放与低 CRDT 存储开销；干墨路径缓存 `DryStrokePathCache` 以包围盒与起止点几何签名作为键值，确保笔画平移/缩放后即时失效重建；画布与页面中的 Vault 图片统一经 `rememberVaultImageBitmap` / `rememberDecodedCanvasImages` 在 `Dispatchers.IO` 异步解码并写入带同步锁的 LRU 缓存，同时响应 `LocalSyncVersion` 自动刷新。
3. **空间检索与盐晕提取**：每页画布维护基于 `rstar` 的 `CanvasSpatialIndex`，支撑视口剔除查询（`query_rect`）、橡皮擦碰撞（`query_eraser_hits`）与圈选套索（`resolve_lasso_selection`）。圈选触发 Halo 时，引擎依据预设策略裁剪高精度 WebP 画布局部切片（`render_canvas_slice_webp`）或抽取锚点周边文本（`extract_markdown_context`）。

### 5.2 文档编辑交互与严格选区 SaltHalo（[DocumentEditingUtils.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/DocumentEditingUtils.kt) + [DocumentEditorView.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/DocumentEditorView.kt)）

1. **严格选区触发的 SaltHalo 链路**：
   - `DocumentEditorView` 以受控 `TextFieldValue` 维护编辑状态，双向同步 `SaltAppState.activeDocumentSelection` 并在外部内容缩短时钳位选区范围；工具栏上的 `DocumentSaltHaloButton` 通过 `awaitFirstDown(PointerEventPass.Initial)` 在编辑器失焦折叠选区**之前**先行快照当前 `TextHaloPayload`（由 `resolveDocumentTextHaloPayload` 计算，包含 `selectedText`、`hasExplicitSelection`、`anchorOffset`）。
   - **发送语义二分**：
     - **存在非空白选中文本时**：UI 仅向 `SaltNoteClient.triggerTextHaloInDoc` 传入 `selectedText`；Rust `salt-ffi::trigger_text_halo_in_doc` 检测到 `!selected_text.trim().is_empty()` 后，跳过 `extract_markdown_context`，强制置 `context_markdown = ""` 并将选中文本作为唯一主题放入 `user_prompt_extra`，`stream_initial_halo` 执行 Vault Grounding 时亦传入 `exclude_page_id = Some(&halo.page_id)`，确保**只把选中文本发送给 AI**，不会夹带同页未选中段落。
     - **无选区或仅选中空白时**：回退为以 `anchor_offset` 调用 `extract_markdown_context` 抽取光标周边上下文（若匹配为空则退化至当前子文档末尾最多 320 个字符）。
2. **闭合分隔符自动配对与快捷格式统一管线**：
   - **键盘智能配对（`processAutoPairEdit`，受 `LocalUiPrefs.editor_auto_pair_delimiters` 开关控制）**：
     - 在 `newValue.composition != null` 时立即返回原值，完全尊重中文/日文/韩文等 IME 组合输入态（待组合结束提交后再做空对光标居中校验）。
     - 支持成对符号：中文/英文括号与引号（`()`、`[]`、`{}`、`""`、`（）`、`【】`、`《》`、`「」`、`“”`）以及 Markdown 标记（`**`、`***`、`~~`、`` ` ``、```` ```\n\n``` ````、`$`、`$$`、`$$\n\n$$`）。
     - 覆盖四种交互：一次性输入或粘贴对称空对（含 `** **`）自动将光标居中；存在选区时输入左分隔符直接完成**选区包裹**并平移选区；紧邻右分隔符再键入相同闭符时执行**覆写跳过**（overtype）；空对中间按退格键执行**成对删除**。
   - **快捷格式工具条（`applyQuickFormat`）**：`QuickFormatAction`（标题、加粗、斜体、删除线、行内代码、无序列表、块级公式、代码块与 Markdown 片段/资料链接插入）统一复用受控 `TextFieldValue` 插入与选区包裹逻辑，在有选区时保留选区内部范围，无选区时精确停留在格式标志之间。

### 5.3 资料夹与双模式文件存储架构（[salt-crdt](../rust/crates/salt-crdt/src/lib.rs) + [PageMaterialsView.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/PageMaterialsView.kt)）

```mermaid
flowchart LR
    PICK["Pick File\nDesktop JFileChooser / Android SAF OpenDocument"] --> MODE{"Storage Mode"}
    MODE -->|"LocalLink (Default)"| LOCAL_BIN["Keep Original Path or Persistable Content URI\n(.saltnote/local/material_links.json)"]
    LOCAL_BIN --> CRDT_META["Sync PageMaterial Metadata in Loro CRDT\n(Zero Asset Bloat)"]
    MODE -->|"VaultAsset (max 100 MiB)"| STAGE["64 KiB 流式暂存 → Rust SHA-256 → assets/"]
    STAGE --> CRDT_META
    CRDT_META --> SYNC["LAN QUIC SLTV2 / WebDAV Sync"]
    SYNC --> OTHER_DEV["Peer Device Reads Materials"]
    OTHER_DEV -->|"LocalLink"| REBIND["Shows Source Device Name\nPrompts Rebind on This Device"]
    OTHER_DEV -->|"VaultAsset"| OPEN["Synced in assets/\nReady for External Open"]
    LOCAL_BIN -.->|"In-place Upgrade (Keeps material_id)"| STAGE
```

1. **双模式设计与原地升级**：
   - **本机链接（`MaterialStorageMode::LocalLink`，默认）**：不复制大文件进入 Vault；仅在 Loro `materials` 容器写入文件元信息（`MaterialKind` 按扩展名识别 `pdf`、`ppt`/`pptx`、`doc`/`docx`、`xls`/`xlsx`、图片、音频、压缩包等），本机真实路径或 Android SAF 持久化 `content://` URI 独立保存于 `.saltnote/local/material_links.json`。多端同步后，其它设备可看到该资料卡片与来源设备名称（`source_device_name`），并支持本机重新绑定路径（`rebind_local_material_link`）打开同一份拷贝。
   - **导入 Vault 同步（`MaterialStorageMode::VaultAsset`）**：受限于 `MAX_VAULT_MATERIAL_BYTES` (100 MiB)，以 SHA-256 内容寻址存入 `assets/` 并全端同步；支持对已有 `LocalLink` 原地调用 `convert_material_to_vault_asset` 升级为 `VaultAsset`，**保留原 `material_id` 与所有已插入正文中的 `salt-material://<id>` 链接不失效**。
2. **组织与检索视图**：每页在原有「画布 / 文档」之外新增第三个核心视图模式 `EditorViewMode.Materials`（[PageMaterialsView.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/PageMaterialsView.kt)），同时笔记侧边栏顶部提供「笔记 / 全部资料」切换（`SidebarAllMaterialsView`），按 PDF / PPT / Word / Excel / 全部/其他 筛选并联动 [SaltCommandPalette.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/SaltCommandPalette.kt)（`action:open_materials`、`action:add_material`、`material:<id>`）及 `pages_fts` 全文检索。
3. **Markdown 内链与跨端外部打开**：
   - 编辑器快捷栏与资料卡片支持生成 `[标题](salt-material://<material_id>)` 链接（`materialMarkdownLink`）；[MarkdownRenderer.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/MarkdownRenderer.kt) 与 [MathRenderer.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/MathRenderer.kt) 共享 `appendMarkdownLink` / `appendMarkdownLinkAt` 解析，通过 `LocalOnOpenMaterial` CompositionLocal 交由 `SaltAppState` 打开对应资料。
   - **Desktop（[DesktopPlatformHooks.kt](../app/composeApp/src/desktopMain/kotlin/com/saltnote/ui/platform/DesktopPlatformHooks.kt)）**：通过 `java.awt.Desktop.open` 调用系统默认应用打开文件，并支持 `revealMaterialInFolder` 在资源管理器/Finder 中高亮定位。
   - **Android（[AndroidPlatformHooks.kt](../app/composeApp/src/androidMain/kotlin/com/saltnote/ui/platform/AndroidPlatformHooks.kt) + [MainActivity.kt](../app/androidApp/src/main/kotlin/com/saltnote/android/MainActivity.kt)）**：选择本地文件时调用 `contentResolver.takePersistableUriPermission` 持久保留 SAF 读权限；打开时若为 SAF `content://` URI 则校验可读后直接授权打开，若为 `VaultAsset` 或本地磁盘路径则复制到 `cacheDir/material_open/<safeId>/<fileName>`，经 `FileProvider`（`${applicationId}.fileprovider`，见 [saltnote_file_paths.xml](../app/androidApp/src/main/res/xml/saltnote_file_paths.xml)）生成受限 `content://` URI 并附带 `Intent.FLAG_GRANT_READ_URI_PERMISSION` 交由外部阅读器/Office 应用打开。

### 5.4 PDF 应用内阅读与批注、反向引用、Salt Atlas、空白画布回忆与工作流架构（v0.7b / v0.8-beta）

1. **统一固定版本阅读会话与批注手写（`salt-workflow/src/reader.rs` + `salt-crdt/src/reading.rs` + `PdfReaderScreen.kt`）**：
   - 打开 PDF 返回 `ReaderSession { session_id, owner_page_id, material_id, source_hash, page_count, render_path, capabilities }`，本机链接与 Android SAF 暂存输入经限量流式复制算 SHA-256 存入 `.saltnote/local/reader_snapshots/owner-<ulid>/`（仅本机提供给平台渲染器，绝不入同步/日志/AI 请求）。平台层 `CachedPdfRenderSession` 复用单打开文档句柄，按桌面 64 MiB / Android 24 MiB 位图预算和单页 ≤ 200 万像素逐出远页并预取邻页。
   - `PageGeometry` 与 `PageTransform` 统一处理旋转与裁切框，使 `paragraph` / `region` / `page` 三类锚点与 PDF 独立手写笔迹（`pdf_ink`，不进入普通页面 `canvas`）在 Android 与桌面端精确对齐；批注与摘录通过稳定 `operation_id` 幂等提交，`StudyReturnTarget` 记录往返视口并在跳入笔记前确认正文刷盘成功。
2. **资料反向引用、Salt Atlas 与范围复习（`salt-intel/src/material_links.rs` + `salt-intel/src/atlas.rs`）**：
   - 派生索引从当前 CRDT 页面投影重建 `material_anchors` / `material_mentions` / `material_page_items` / `material_index_meta`，覆盖 v0.7 既有工作流产物、跨页 Markdown 链接及 Leech 拆卡继承出处；公开反查与 Atlas 默认隐藏私密页面标题、正文与计数。
   - Salt Atlas 联合 `fsrs_card_state` 实时计算单页与自定义页段的掌握状态、原因码、估算回忆率与主动回忆统计，驱动 `ReviewScope::Material` 定向微复习；浏览原文与打开/关闭地图绝不写入 `ReviewLog`。
3. **空白画布主动回忆 Salt Recall（`salt-workflow/src/recall.rs` + `salt-crdt/src/recall.rs` + `salt-canvas` + `salt-router` + `RecallWorkspace.kt`）**：
   - 离线闭卷作答将文本与独立手写笔迹持久化在 `workflow.sqlite`（`recall_attempts` / `recall_strokes`），支持乐观修订号与重启崩溃恢复；交卷冻结后并排对照原文、手动登记遗漏并经 `VaultStore::commit_recall_review` 单次 WAL 事务幂等写入 `recall_records` / `recall_ink` / 卡片 / 纠错子文档。
   - 可选多模态 AI 对照由 `salt-canvas::render_recall_answer_slices` 在内存中生成 ≤ 4 张长边 ≤ 1280 px 的有界 WebP 切片（绝不落盘 `assets/`），叠加平台原始位图逆变换裁片（`cropPdfBitmapToPngBase64`），先经 `enforce_privacy_guard` 校验 `captured_private OR current_page_private OR selected_source_private` 并由用户确认 `preview_token` 预览清单后再由 `SaltRouter::evaluate_material_recall` 发往四协议视觉模型；视觉报错直接返回 `vision_unsupported` 绝不静默降级，错误与取消保留人工结论。
4. **PDF 资料生成工作流与节点画布预留（v0.7b，[salt-workflow](../rust/crates/salt-workflow/src/lib.rs) + [PdfWorkflowState.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/PdfWorkflowState.kt)）**：

```mermaid
flowchart LR
    MAT["资料夹 PDF\n(VaultAsset / LocalLink)"] --> SNAP["SHA-256 校验与只读运行快照\n(<=100 MiB · 60 页 · 24 MiB 解压预算)"]
    SNAP --> EXT["pdf.extract@1 (lopdf)\n0 基物理页 + 归一化 paragraph_id\n缓存至 workflow.sqlite"]
    EXT -->|"部分页面无文字"| PART["待确认可用页列表"]
    PART --> GEN
    EXT -->|"全部可用"| GEN["study.draft@1 (SaltRouter)\n合并来源与页面隐私 -> 先检端点再读秘钥\n严格校验引用 ID 并净化 salt-material://"]
    GEN --> REV["人工审核 (draft_revision 乐观并发)\n桌面并排原文 / 紧凑屏切页保进度"]
    REV -->|"commit_material_workflow"| WAL["单次 WAL 原子提交\n子文档 + 闪卡 + material_source_refs\n+ card_source_refs + workflow_receipts"]
    WAL --> VIEW["Markdown salt-material://?ref=\n与 FSRS 查看原文共享应用内 PDF 预览\n(Desktop PDFBox / Android PdfRenderer)"]
```

1. **统一提取与按平台渲染**：Rust `salt-workflow` 使用无多余特性的 `lopdf 0.48` 统一完成逐页文本抽取与段落编号，将提取缓存（按 `(pdf_sha256, extractor_version, page_index)` 命中）、自定义模板、可恢复运行草稿持久化于 `.saltnote/local/workflow.sqlite`；应用内视觉预览由 Compose 平台钩子按需渲染当前页及相邻页（桌面端独占 Apache PDFBox `3.0.8`，Android 使用 API 29+ 内置 `PdfRenderer`，零额外 Android 体积开销，单页强制像素上限防 OOM）。
2. **节点画布接口预留**：运行时与参数配置界面共同读写可版本化的 `WorkflowDefinition`（`schema_version`、`nodes`、`edges` 与可选 `WorkflowEditorLayout` 坐标/缩放/折叠信息），内置注册 `pdf.source@1`、`pdf.extract@1` 与 `study.draft@1`，通过 `validate_workflow` 统一校验节点版本、参数范围、必填端口、数据类型与无环依赖，未来引入节点画布时直接复用同一验证器、权限守卫与 `commit_workflow_review` 入库入口。
3. **跨设备与异常降级**：出处记录 `MaterialSourceRef` 随页面同步并保存有限长度原文摘录；即使另一台设备尚未下载附件（`vault_asset_pending`）、本机文件缺失（`missing_file`）或源 PDF 改版（`version_changed`），预览弹窗仍可展示已保存摘录与页码并提示重绑或等待同步。

### 5.5 AI Native Learning 与 BYOK 路由（[salt-router](../rust/crates/salt-router/src/lib.rs) + [salt-intel](../rust/crates/salt-intel/src/lib.rs)）

#### 四支语义盐晕笔（`default_halo_presets()` in [salt-types](../rust/crates/salt-types/src/lib.rs)）

| Preset ID | 笔刷枚举 & 颜色 | 视觉策略 (`VisionPolicy`) | 输出模式 (`HaloOutputMode`) | 功能与 v0.5a/b 增强 |
| :--- | :--- | :--- | :--- | :--- |
| `builtin.amber_expand` | `HaloAmber` (`#F5C242`) | `TextShortCircuitIfClean` | `MarkdownExpand` | 概念扩充、直觉类比、Markdown+LaTeX 总结；文档有选区时严格仅作用于选区 |
| `builtin.glacier_card` | `HaloGlacier` (`#4EA8DE`) | `TextShortCircuitIfClean` | `FlashcardJson` | 提炼 1–3 张 Q/A FSRS 闪卡并一键入库 |
| `builtin.mineral_ocr` | `HaloMineral` (`#8D99AE`) | `ForceWebpSlice` | `OcrMarkdown` | 严格逐字 OCR 转写笔迹与数学公式 |
| `builtin.emerald_tutor` | `HaloEmerald` (`#2A9D8F`) | `TextShortCircuitIfClean` | `SocraticTutor` | **v0.5a 苏格拉底诊断**：首轮不剧透答案、多轮对话 `thread`、快捷追问、校验 Vault 引用 `[[page_id|Title]]`、一键抽取误区卡 (`[!salt-emerald]` 融合) |

#### 关键 AI 与学习链路
- **多协议 BYOK 适配与只读模型发现（`AiProviderKind`）**：统一适配 `open_ai_compatible`、Anthropic (`x-api-key`)、Gemini (`x-goog-api-key`) 与本地 `ollama_local`；`stream_chat` 支持多轮上下文、`CancellationToken` 协作取消，当视觉多模态请求遭模型拒绝时可自动回退纯文本模式继续诊断；v0.7.1-beta 新增 `discover_models` 统一只读目录拉取（OpenAI `GET {base}/models` 保留网关前缀、Anthropic `GET /v1/models` 游标分页、Gemini `GET /v1beta/models` 翻页与 `models/` 前缀剥离 + `supportedGenerationMethods` 能力标注、Ollama 剥离 `/v1` 请求 `GET /api/tags`）。
- **FSRS 主动回忆与 Leech 治理**：
  - 渐进提示（`generate_card_hint`）、费曼文本自解释评分与建议评级采纳（`evaluate_feynman_recall`）、迁移应用题测验（`generate_transfer_quiz`）。
  - **Leech 自动判定**：`is_leech_card` 规则为 `lapses >= 2 || (reps >= 3 && difficulty >= 7.8)`；触发后调用 `propose_leech_split` 生成原因诊断、助记提示与 1–3 张可编辑原子卡草案，确认后由 `apply_leech_split_json` 在单次 WAL 事务中原子替换并归档原卡。
- **Vault Grounding、Related Sparks 与 Inbox 建议**：
  - `query_grounding_chunks` 使用 `chunks_fts` BM25 检索；当启用并已同步 `chunk_embeddings` 时，叠加余弦相似度并以 RRF（Reciprocal Rank Fusion）重排；模型输出经 `extract_verified_citations` 对照本地 Vault 元数据校验，防止幻觉引用。
  - `find_related_notes`（基于标签重合 + FTS 匹配）驱动笔记页底部的离线 Related Sparks；`suggest_target_page_for_text` 驱动盐池抽屉离线归档推荐。
- **Mastery Radar & Weakness Briefing**：
  - `compute_learning_insights` 在本地离线汇总平均保留率、近 7 天复习量、高危卡数、Leech 数及薄弱页面/标签榜；支持 `build_focused_micro_review_plan` 定向微复习，以及 `stream_weakness_briefing` 流式生成可存为子文档的薄弱点简报。

### 5.6 隐私边界与安全不变量

```mermaid
flowchart LR
    REQ["AI / Grounding / Embedding / PDF 工作流请求"] --> SRC{"判定私密 provenance\npage.is_private || inbox.is_private\n|| halo.source_is_private || workflow.source_is_private"}
    SRC -->|"非私密"| CLOUD_OK["正常检索非私密分块 (is_private = 0)\n允许请求任意已配置 Endpoint"]
    SRC -->|"私密"| GUARD["SaltRouter::enforce_privacy_guard\n校验 is_local_or_rfc1918_endpoint(base_url)"]
    GUARD -->|"localhost / 127.0.0.1 / ::1\n.local / RFC1918 内网地址"| SECRET["调用 PlatformSecretStore 读取秘钥\n仅发往局域网/本机模型"]
    GUARD -->|"公网云端域名 / IP"| BLOCK["在读取秘钥前立即拦截!\n返回 PrivacyBlocked，零网络请求与零秘钥读取"]
```

1. **秘钥读取前拦截**：`enforce_privacy_guard` 严禁在确认端口安全前调用 `PlatformSecretStore::get_secret`，防止未发送请求却触发秘钥解密或内存暴露。
2. **跨页私密溯源 (`source_is_private`)**：即使私密盐池条目或私密推导生成的 Halo 挂载在公开页面上，`HaloAnnotation.source_is_private = true` 依然锁死后续跟进对话、误区制卡、Feynman 评估与简报生成不得发往云端。
3. **云端 Grounding / Embedding 零泄漏**：当目标为非本地端点时，SQL 查询强制加入 `is_private = 0` 条件；云端向量同步（`sync_vault_embeddings_json`）跳过所有私密页面分块；配置保存前校验 `validate_router_config_no_plaintext_keys`（禁止明文密钥落盘），错误日志统一经 `redact_sensitive_text` 过滤认证头。
4. **本机资料路径隔离与最小权限共享**：本机文件路径与 Android SAF URI 仅存储在同步硬编码忽略的 `.saltnote/local/material_links.json`，不经 `.delta`/WebDAV/QUIC 外泄设备目录结构；Android `FileProvider` 通过 [saltnote_file_paths.xml](../app/androidApp/src/main/res/xml/saltnote_file_paths.xml) 仅对 `<cache-path name="material_open" path="material_open/" />` 目录授予临时单次只读授权，不暴露整个 Vault 目录树。

### 5.7 双引擎同步与局域网算力中继（[salt-sync](../rust/crates/salt-sync/src/lib.rs)）

| 同步引擎 | 传输与安全层 | 核心机制与策略 |
| :--- | :--- | :--- |
| **局域网 P2P (`LanP2pNode`)** | mDNS (`_saltsync._tcp.local.`) + UDP Beacon (`47822`) + QUIC (`47821`) 双向 mTLS 1.3 | 自签 Ed25519 证书指纹钉扎；256-bit Pairing Token / 6 位 PIN（10 分钟有效期，累计 5 次错误强制锁定并轮换）；二进制帧协议 `SLTV2`（`FRAME_PAIR_REQ 0x01` ~ `FRAME_ASSET 0x13`、`FRAME_RELAY_REQ/RESP 0x20/0x21`、`FRAME_ERROR 0x7F`）；支持流式 64KB 分块传输画布切片与 `VaultAsset` 资料、入站同步自动刷新已配对设备最新 IP（不覆盖端口）、本机 IP 漫游时同步重注册 mDNS、`SaltRelay`（120s 推理读超时）局域网大模型富化中继，以及 `LanP2pNode` / `SaltEngine` 的 `Drop` 自动停机清理 |
| **云端 WebDAV (`WebDavSyncClient`)** | Apache OpenDAL (`services-webdav`) + `reqwest` (`rustls`) | 单写者增量模式：通过 `SaltEngine::webdav_sync_lock` 串行化同步；上传本地 `deltas/` 与引用资产（`VaultStore::collect_referenced_assets()` 将 `VaultAsset` 资料登记为 `is_lightweight = false` 非轻量资产，`LocalLink` 不进入同步清单），采用带 ULID nonce 的原子 `PUT *.tmp -> MOVE` 防并发覆盖与半写损坏，仅更新自身 `manifests/{device_id}.json`；列举远端清单与下载资产时严格区分 `NotFound` 与 403/权限/落盘失败并写入 `SyncReport.errors`，建目录遇离线/鉴权失败立即中止，校验远端路径段安全；遇 HTTP 429/网络波动执行指数退避 (`2s -> 4s -> 8s -> 30s`)；**计费网络策略**自动延迟超过门槛的非轻量附件（含大体积 `VaultAsset` 资料），仅同步文本 delta 与小缩略图；硬编码排除 `.saltnote/local/**` |

---

## 6. Compose UI 与双端平台层架构

### 6.1 状态管理、自适应布局与国际化的组织

- **全局状态中枢（[SaltAppState.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/SaltAppState.kt)）**：单向维护页面列表、多画布/子文档/资料夹切换（`EditorViewMode`：`Canvas` / `Document` / `Materials`）、`pageMaterials` 与 `allMaterials` 状态列表、`activeDocumentSelection` 选区状态、`uiPrefs`（含 `editorAutoPairDelimiters`、`defaultMaterialStorageMode`、`defaultStylusOnlyMode`、`defaultDocumentLayout`）、设备级外观偏好（`appearancePrefs` + `platformAppearanceStore()`）、笔记保存状态（`DocumentSaveStatus`）与右侧检查器/盐晕互斥状态（`NotesInspectorTab`）、盐池跨断点筛选（`hubKindFilterIndex`）、输入防抖与退出/切后台同步落盘（`flushPendingDraftsBlocking`）、取消旧请求并带请求 ID 守卫的检索队列、通过 `syncMutex` 串行化的自动/手动 WebDAV 与 LAN 同步、切库全量状态复位、流式 Halo 气泡（`activeCrystal`）、微复习状态与提交锁、Mastery Radar、Weakness Briefing（`WeaknessBriefingState`）、同步进度与错误 Toast 提示。
- **主导航与窗口策略（`NavTab` & [WindowPolicy.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/WindowPolicy.kt)）**：桌面端与移动端统一四个核心入口（`Home` 今日 / `Notes` 笔记 / `Hub` 盐池 / `Review` 复习），移除旧版 Compact 下 `Hub → Home` 重定向；`Sync`（WebDAV 与局域网互传/扫码配对）与 `Settings`（五类响应式设置页）保持独立入口并在窄屏自动以弹层/返回栈呈现。`WindowPolicy` 以纯函数集中管理 `Compact (<600dp)` / `Medium (600–959dp)` / `Expanded (>=960dp)` 断点、编辑器分栏 `652dp / 320dp / 12dp` 保底计算（不覆盖已保存比例）、首页双列阈值、右侧检查器停靠/浮层判定与跨断点路由保护；`SaltNavigationShell` 通过 `onSizeChanged` 实测可见底栏净高作为 `LocalSaltCompactBottomBarInset` 单一来源。
- **设置页五类响应式架构与保存契约（[SettingsState.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/SettingsState.kt)、[SettingsScreen.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsScreen.kt)、[SettingsControls.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsControls.kt)、[SettingsAiModelsSection.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsAiModelsSection.kt)、[SettingsSections.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsSections.kt)）**：
  - 统一首页顶栏、桌面侧栏与命令面板的设置入口至 `NavTab.Settings`（`openSettings` / `closeSettings`）。`SettingsScreen` 通过 `BoxWithConstraints` 按设置容器实际宽度（`< 720dp` 为单栏两级分类导航，否则左右双栏）自适应切换，窗口缩放与退出重入后保留当前分类、非密钥草稿与会话内发现目录。
  - 五类内容为：`General`（外观模式三选、阅读字面切换、桌面快捷键与带一行说明的语言下拉）、`AiModels`（文本/视觉/语音默认模型分组下拉、按 `(kind, normalizedBaseUrl, apiKeyRef)` 聚合的供应商连接卡片、跨协议模型发现与添加、本地与局域网 Salt Relay / Whisper）、`Intelligence`（Vault 检索开关与 `#private` 说明、Embedding 模型下拉与按已保存配置驱动的向量索引状态）、`StorageAndEditor`（资料库与备份、附件与 PDF 缓存、编辑器默认项）、`About`（同步版本 `v1.0.1-RC (1.0.1-RC)` 与设备统计）。
  - 统一 `SettingsSelectRow`（Material 3 `DropdownMenu`，键盘 `Tab`/方向键/`Enter`/`Esc` 与焦点恢复至触发行）、整行 `toggleable` `Role.Switch`、`selectable` `Role.RadioButton` 与最小 48 dp 触控热区，配合 `PlatformBackHandler` 在 Android 实现「先收起菜单 -> 返回分类 -> 退出设置」的返回层级。
  - `SaltAppState` 通过 `routerConfigMutex` 与 `providerSecretMutex` 串行化全部设置写入：语言、AI 服务、智能学习仅将各自分类字段合并到目标 Vault 最新基线，写入失败保留草稿供重试，切换 Vault 前对未保存草稿弹窗确认；连接测试与向量索引严格只读已保存配置，配置/密钥变化自动标记旧测试结果过期。

```mermaid
flowchart LR
    UI["SettingsScreen (单栏两级 / 双栏)\nSettingsSelectRow · Switch · Radio"] --> STATE["SettingsState (按 Vault 持有)\n连接聚合 · 草稿 · 目录 · 测试指纹"]
    STATE -->|"按分类合并写\nrouterConfigMutex"| SAVE["SaltAppState 串行写入\nLanguage / AI / Intelligence"]
    STATE -->|"单连接写\nproviderSecretMutex"| SEC["SecretVault\n成功后才清空草稿"]
    STATE -->|"只读发现\n内存草稿密钥"| DISC["SaltRouter::discover_models\nOpenAI / Anthropic / Gemini / Ollama"]
    STATE -->|"仅读已保存配置"| TEST["testProviderConnectivity &\nsyncVaultEmbeddings"]
    SAVE --> DISK["router.json (保持平铺旧 ID 兼容)"]
```
- **三档响应式布局（`WindowTier`）**：`Compact (<600dp)` 使用单栏与底部导航/折叠雷达、`Medium (600–960dp)` 使用侧边导轨与自适应分栏、`Expanded (>=960dp)` 展示完整三区或双模分屏工作台。
- **五语本地化（[SaltStrings.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/i18n/SaltStrings.kt) / [SaltV10RcStrings.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/i18n/SaltV10RcStrings.kt) / [SaltV4Strings.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/i18n/SaltV4Strings.kt)）**：完整覆盖 **简体中文 / 繁体中文 / English / 日本語 / 한국어**（按版本模块化拆分 `SaltV05BetaStrings`、`SaltV07BetaStrings`、`SaltV071BetaStrings`、`SaltV08BetaStrings`、`SaltV10RcStrings` 与 `SaltV4Strings`），并与 `SaltAppState` 的 AI 输出语言跟随策略协同。

### 6.2 核心组件与屏幕索引

| 源码文件 | 核心职责 |
| :--- | :--- |
| [SaltNoteApp.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/SaltNoteApp.kt), [SaltNoteTheme.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/theme/SaltNoteTheme.kt), [AppearancePrefs.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/theme/AppearancePrefs.kt), [WindowPolicy.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/WindowPolicy.kt) & [SaltPrimitives.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/SaltPrimitives.kt) | 自适应 `SaltNavigationShell` 四入口壳层、纸感日间（`#FFFDF8`）与炭灰夜间（`#191C22`）语义色板、13 档字阶角色 `SaltTextStyles`、`SaltContours`、设备级外观持久化、纯函数窗口断点/分栏策略及 10 个基础扁平组件原语 |
| [WelcomeHomeScreen.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/WelcomeHomeScreen.kt), [HomeUiState.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/HomeUiState.kt), [StudyPlanState.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/StudyPlanState.kt), [StudyPlanComponents.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/StudyPlanComponents.kt) & [LearningInsightsComponents.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/LearningInsightsComponents.kt) | 任务优先今日工作台（`HomeNextAction` / `HomePlanState`）、360×800 首屏主任务与计划摘要抽屉、`GoalPrivacyStatus`（fail-closed）与 `mergeStudyGoalScopes` 范围往返保护、Mastery Radar 与流式 Weakness Briefing |
| [NotesWorkspaceScreen.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/NotesWorkspaceScreen.kt), [DualCanvasView.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/DualCanvasView.kt), [DocumentEditorView.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/DocumentEditorView.kt) | 三模视图（画布 / 文档 / 资料夹）、侧边栏笔记与「全部资料」切换、多画布/多子文档切换、工具停靠栏、4 支语义盐晕笔切换、内联画布块 `salt-canvas`、目录大纲、快捷格式工具条与 `DocumentSaltHaloButton` 选区触发器 |
| [PageMaterialsView.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/PageMaterialsView.kt) | 页面级资料夹 (`PageMaterialsView`) 与侧边栏跨页聚合视图 (`SidebarAllMaterialsView`)，支持类型筛选、本机链接/导入 Vault、重绑、升级转换、插入 `[标题](salt-material://...)` 链接，以及 PDF 条目的「生成学习资料 / 继续草稿」入口 |
| [PdfWorkflowState.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/PdfWorkflowState.kt), [PdfSourcePreviewState.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/PdfSourcePreviewState.kt), [PdfWorkflowView.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/PdfWorkflowView.kt) & [PdfSourcePreviewDialog.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/PdfSourcePreviewDialog.kt) | PDF 工作流状态与审核工作台及共享原文快速预览弹窗 |
| [MaterialStudyState.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/MaterialStudyState.kt), [PdfReaderScreen.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/PdfReaderScreen.kt), [PdfPageViewport.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/PdfPageViewport.kt), [StudyInkSurface.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/StudyInkSurface.kt) & [PdfAnnotationUi.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/PdfAnnotationUi.kt) | v0.8-beta 学习工作区状态与宿主、应用内 PDF 阅读器（页码/书签/正文/查找/批注/相关侧栏）、缩放视口、独立手写输入层与批注/摘录交互 |
| [MaterialLinksState.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/MaterialLinksState.kt), [MaterialLinksPanel.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/MaterialLinksPanel.kt), [AtlasState.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/AtlasState.kt) & [SaltAtlasScreen.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SaltAtlasScreen.kt) | v0.8-beta 资料反向引用面板（全资料/单页过滤与往返跳转）与 Salt Atlas 学习地图（整屏物理页网格、自定义页段、优先清单与按页定向复习） |
| [RecallState.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/RecallState.kt) & [RecallWorkspace.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/RecallWorkspace.kt) | v0.8-beta 空白画布主动回忆工作台（选页闭卷手写/键入、草稿恢复、交卷对照、可选视觉 AI 预览确认与逐项采纳/修改/忽略、审核入库与历史回看） |
| [DocumentEditingUtils.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/DocumentEditingUtils.kt) | 闭合分隔符配对与居中（`processAutoPairEdit`）、IME 组合态旁路、选区包裹、快捷格式光标定位（`applyQuickFormat`）及严格选区载荷计算（`resolveDocumentTextHaloPayload`） |
| [Android FileProvider](../app/androidApp/src/main/AndroidManifest.xml) & [saltnote_file_paths.xml](../app/androidApp/src/main/res/xml/saltnote_file_paths.xml) | 将 Vault 资料缓存副本转换为主机安全的 `content://` URI，并仅向外部查看器授予单文件临时读权限 |
| [SaltHaloCrystalOverlay.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/SaltHaloCrystalOverlay.kt), [MarkdownRenderer.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/MarkdownRenderer.kt) & [MathRenderer.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/MathRenderer.kt) | 盐晶悬浮对话气泡（多轮追问、快捷诊断芯片、`[[page_id|Title]]` 跳转、误区制卡、融合进正文）、语义 Callout / KaTeX / 表格递归渲染，以及共享 `appendMarkdownLink` 解析可点击 `salt-material://` 资料链接（经 `LocalOnOpenMaterial` 回调） |
| [FsrsReviewScreen.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/FsrsReviewScreen.kt) | 卡片记忆复习队列、时间预算微复习、`focus_page/tag` 定向复习、Hint / Feynman 评分 / Transfer Quiz 与 Leech 诊断拆分弹窗 |
| [SaltTrayDrawer.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/SaltTrayDrawer.kt) & [FragmentHubScreen.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/FragmentHubScreen.kt) | 盐池图片/语音/文本抽屉、离线目标页智能推荐按钮、照片 Halo 圈选与拖拽插入画布/文档 |
| [SyncScreen.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SyncScreen.kt), [QrPairingComponents.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/QrPairingComponents.kt) | 局域网二维码配对（ZXing + CameraX）、PIN 配对、WebDAV 同步 |
| [SettingsState.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/SettingsState.kt), [SettingsScreen.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsScreen.kt), [SettingsControls.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsControls.kt), [SettingsAiModelsSection.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsAiModelsSection.kt) & [SettingsSections.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsSections.kt) | v0.7.1-beta 按 Vault 持有的设置状态、连接聚合与多模型发现、统一单选下拉 `SettingsSelectRow` 与键盘/无障碍控件、窄屏两级分类导航、分类独立未保存横幅、只读测试/向量索引与切库未保存确认弹窗 |

### 6.3 平台层与生命周期入口

- **平台抽象（[PlatformHooks.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/platform/PlatformHooks.kt)）**：通过 Kotlin Multiplatform `expect / actual` 为 Android 与 Desktop 分别提供目录/备份导出选择器（`pickVaultDirectory`、`exportMarkdownBackupWithPicker`）、资料文件选择与跨端打开/定位/流式暂存钩子（`pickMaterialFile`、`stageMaterialSourceFile`、`openMaterialExternally`、`revealMaterialInFolder`）、应用内 PDF 页数查询与像素预算页面渲染钩子（`getPdfPageCount`、`renderPdfPageBitmap`，Desktop 使用 Apache PDFBox `3.0.8`，Android 使用 `android.graphics.pdf.PdfRenderer`）、系统返回键钩子（`PlatformBackHandler`，Android 接入 `androidx.activity.compose.BackHandler`）、剪贴板、语音录音/播放、网络与计费状态监听、局域网组播锁（`WifiManager.MulticastLock`）、CameraX 拍照与扫码、以及高帧率 `PlatformInkSurface`。
- **Android 多入口单例协同（[SaltClientRegistry.kt](../app/androidApp/src/main/kotlin/com/saltnote/android/SaltClientRegistry.kt)）**：[MainActivity.kt](../app/androidApp/src/main/kotlin/com/saltnote/android/MainActivity.kt)（冷启动与主题切换时经 `DisposableEffect` 同步 edge-to-edge `SystemBarStyle` 与 `window.decorView` 底色；注册 SAF `OpenDocumentTree`、`OpenDocument` 资料选择器与 `FileProvider` 查看器协同；`onPause()` 先调用 `flushPendingDraftsBlocking()` 再刷盘 `flushDeltas()`，`onDestroy()` 清空全部 `AndroidPlatformContext` Activity 桥接防内存泄漏）、系统分享接收 [ShareIngestActivity.kt](../app/androidApp/src/main/kotlin/com/saltnote/android/ShareIngestActivity.kt)、桌面小组件 [SaltInboxWidget.kt](../app/androidApp/src/main/kotlin/com/saltnote/android/SaltInboxWidget.kt)（Glance `ColorProvider(day, night)` 对齐 v4 日/夜语义色板）与下拉快捷磁贴 [SaltQuickTiles.kt](../app/androidApp/src/main/kotlin/com/saltnote/android/SaltQuickTiles.kt) 共享同一个进程级 `SaltNoteClient` 单例，彻底避免多引擎并发打开带来的 WAL 与 SQLite 锁竞争，并在后台采集后智能触发 LAN / WebDAV 尽力同步。
- **Desktop 入口（[Main.kt](../app/composeApp/src/desktopMain/kotlin/com/saltnote/desktop/Main.kt)）**：使用默认 `1280x820dp` 窗口承载 `SaltNoteApp` 并同步窗口底色与深浅色主题，窗口关闭时依次调用 `appState.dispose()`、`client.flushDeltas()` 与 `client.stopLanP2p()` 确保零丢失落盘与端口释放。

---

## 7. 构建、测试与开发排障速查

### 常用验证命令

| 验证目标 | 执行命令 | 备注 |
| :--- | :--- | :--- |
| **Rust 工作区单测与混沌测试** | `cd rust; cargo test --workspace --locked` | 涵盖 CRDT 收敛、WAL 压缩与截断取证、`salt-backup` 加密归档与安全解包、学习计划排程矩阵、Salt Exam 评分与私密零秘钥拦截、错题跨日晋级、回收站/版本历史、冷重启恢复、WebDAV 远端兼容与 QUIC P2P 同步（Windows 本机实测 **178 passed, 0 failed, 2 ignored** `--release` 重型基准） |
| **桌面端原生库与 UniFFI 生成** | `./gradlew :app:nativeBridge:buildRustDesktop :app:nativeBridge:generateUniFFIBindings` | 修改 Rust FFI 签名后执行；可附加 `--rerun-tasks` 强制重编 |
| **桌面端全套测试（Bridge + Compose）** | `./gradlew :app:nativeBridge:desktopTest :app:composeApp:desktopTest` | 使用临时 Vault 验证真实 E2E 与 Compose 全链路，覆盖 `SaltV10RcBridgeE2ETest`、`SaltV10RcUiTest` 及 v1.0.1-RC 5 套 UI 回归套件（**18** Bridge + **111** Compose passed） |
| **桌面端运行与打包** | `./gradlew :app:composeApp:run` / `./gradlew :app:composeApp:createDistributable` | 直接启动或生成桌面端自包含应用包 |
| **Android ARM64 交叉编译与 APK 体积门禁** | `./gradlew :app:nativeBridge:buildRustAndroidArm64 :app:androidApp:assembleDebug :app:androidApp:assembleRelease :app:androidApp:assembleSmokeAndroidTest` | 需通过环境变量或 `local.properties` 提供 `ANDROID_HOME` 与 `ANDROID_NDK_HOME`（已验证 NDK `27.2.12479018`）；v1.0.1-RC Release 未签名 APK 实测 **26,919,083 字节（25.67 MiB）**（门禁 `<= 36,700,160` 字节 / 35 MiB） |
| **Android 分享烟测（需设备/模拟器）** | `./gradlew :app:nativeBridge:buildRustAndroidArm64 :app:androidApp:connectedSmokeAndroidTest` | 使用独立包名 `com.saltnote.alpha.smoke` |
| **缺陷回归验证集** | `./gradlew :app:composeApp:desktopTest -PsaltnoteReviewRegressions` / `cd rust; cargo test --workspace --locked --no-fail-fast review_regression_` | 验证全部已修复的审查回归缺陷（Kotlin **4 passed** + Rust **2 passed**，并已纳入 GitHub Actions CI） |

### 高频排障注意事项

1. **Windows 下重编 `saltnote_ffi.dll` 被占用**：重编桌面动态库前先关闭运行中的 SaltNote 桌面进程并执行 `.\gradlew.bat --stop` 释放 Gradle Daemon 对 DLL 的句柄。
2. **Rust 改动后 Gradle 提示 `UP-TO-DATE`**：若发现 `saltnote_ffi.dll` 或生成的 `saltnote_ffi.kt` 未随 Rust 改动更新，执行 `.\gradlew.bat :app:nativeBridge:buildRustDesktop :app:nativeBridge:generateUniFFIBindings --rerun-tasks`。
3. **Android Release `.so` 符号保留**：`buildRustAndroidArm64` 在 strip 动态库时需保留供 `uniffi-bindgen` 检查的符号表信息；此外团队协作中尽量通过会话环境变量指定 `ANDROID_HOME` / `ANDROID_NDK_HOME` 或保持未跟踪 `local.properties`，避免将本机绝对路径提交入库。

---

## 8. 版本演进与文档导航

| 版本阶段 | 核心演进内容 | 参考文档 |
| :--- | :--- | :--- |
| **v0.1 MVP / v0.1-beta** | 确立 Local-First Loro CRDT + WAL 双层架构、低延迟湿墨画布、3 支盐晕笔、WebDAV 同步、UniFFI 跨端底座与发布流水线 | [v0.1 MVP 开发文档](saltnote-alpha-v0.1-mvp.md) |
| **v0.2-alpha / v0.2-beta** | 引入 `inbox_v2` 并发盐池、碎片化 FSRS 微复习与 Slice Preview、`SLTV2` 局域网 QUIC mTLS 同步与 `SaltRelay` 中继 | [v0.2 演进开发文档](saltnote_v0.2-alpha.md) |
| **v0.3-alpha / UI Remaster** | 欢迎首页工作台、单页多画布与多子文档、自定义笔刷调色板、照片渲染与五语自适应界面重构 | 代码演进记录（`7317bd9`, `a531dc7`） |
| **v0.5a (`0.5.0-alpha`)** | **AI Native Learning**：第 4 支翡翠绿苏格拉底辅导笔、多轮盐晶对话、FSRS 主动回忆（Hint/Feynman/Transfer Quiz/Leech 拆卡）、Zero-Bloat Vault Grounding & Embeddings、Mastery Radar & Weakness Briefing 及跨页 `source_is_private` 隐私溯源 | [v0.5a 发布说明](saltnote_v0.5-alpha.md) |
| **v0.5-beta (`0.5.0-beta`)** | 资料夹双模式存储（本机链接 + 100 MiB 内 SHA-256 Vault 资产与 `salt-material://` 内链）、文档 SaltHalo 严格选区发送及闭合分隔符配对、五类响应式设置架构、Design Language 2.0 视觉系统与稳定性加固 | [v0.5b 发布说明](saltnote_v0.5-beta.md) |
| **v0.7-beta (`0.7.0-beta`)** | **PDF 资料学习工作流**：`salt-workflow` (`lopdf` 逐页提取与预算、节点画布预留契约与可复用模板、`workflow.sqlite` 缓存与崩溃恢复)、结构化学习草稿校验与链接净化、单次 WAL 原子幂等入库（`material_source_refs` / `card_source_refs` / `workflow_receipts`）、桌面 PDFBox 与 Android `PdfRenderer` 应用内共享原文定位预览 | [v0.7b 实现方案与发布说明](saltnote_v0.7-beta.md) |
| **v0.7.1-beta (`0.7.1-beta`)** | **设置页交互改进与供应商模型发现**：跨协议只读模型发现（OpenAI 兼容 / Anthropic / Gemini / Ollama）、按连接聚合模型且兼容旧 `router.json` ID、按 Vault 持有 `SettingsState` 与串行按分类合并保存、只读连接测试与已保存配置向量索引、窄屏两级分类导航、统一无障碍单选菜单 `SettingsSelectRow`、切库未保存确认与五语 `SaltV071BetaStrings` | [v0.7.1-beta 设置改进方案与发布说明](saltnote_v0.7.1-beta.md) |
| **v0.8-beta (`0.8.0-beta`)** | **PDF 阅读与批注、资料反查、Salt Atlas 与空白画布主动回忆**：固定版本不可变阅读会话与跨端位图缓存、三类原文锚点与独立 PDF 手写层、可重建 `material_links` 反查索引与精确往返、Salt Atlas 学习地图与 `ReviewScope::Material` 按页定向复习、离线闭卷手写/键入主动回忆（独立 `recall_ink` 与单次 WAL 幂等提交）、可选四协议多图视觉 AI 对照（有界 WebP 切片 + 原始位图裁片 + `preview_token` 预览确认 + 私密零外发拦截）及五语本地化 | [v0.8-beta 实现与发布说明](saltnote_v0.8-beta.md) |
| **v1.0.0-rc.1 (`1.0.0-rc.1`)** | **学习目标与今日动态排程、Salt Exam 闭卷模拟考与错题本、加密完整备份与冷重启恢复、回收站与版本历史**：新增纯 Rust `salt-backup`（`age` + ZIP64）、独立 `VaultRecoveryService`、独占 `writer.lock` 与 WAL 截断前取证、根文档 `study_goals`/`plan_events` 与离线纯函数排程器、Salt Exam 五题型/闭卷手写/毫分制复盘/错题跨日晋级、`trash_events` 与本机 `history.sqlite` 段落 Diff、WebDAV 远端兼容预检、离线 Demo 体验库、五语 `SaltV10RcStrings` 及精确字节 APK 门禁与 RC 发布流水线 | [v1.0.0-rc.1 发布说明](RELEASE_NOTES_v1.0.0-rc.1.md) / [实现方案](saltnote_v1.0-RC.md) |
| **v1.0.1-RC (`1.0.1-RC`)** | **跨端 UI/UX 全面重构（A–G 批次）与 Windows 备份/恢复可靠性修复**：落地纸感浅色（`#FFFDF8`）与炭灰深色（`#191C22`）语义色板、13 档字阶角色 `SaltTextStyles` 与设备级外观持久化（`AppearancePrefs`）；抽离纯函数窗口断点与 652dp 分栏策略（`WindowPolicy`）并统一双端四入口与实测底栏占位；补强学习目标隐私保护（`GoalPrivacyStatus`）与范围往返无损（`mergeStudyGoalScopes`）、360×800 任务首屏（`HomeUiState`）、新建笔记直入编辑与右侧大纲/关联互斥面板、闪卡复习动态高度/四档语义评分/2×2 窄屏回退、PDF `<600dp` 翻页优先工具栏、Android edge-to-edge 系统栏与 Glance 小组件对齐，并修复 Windows 下加密备份/检查点 `os error 5` 文件句柄与路径问题 | [v1.0.1-RC 发布说明](RELEASE_NOTES_v1.0.1-RC.md) / [UI 重构方案](UI_REFACTOR_PLAN.md) |
