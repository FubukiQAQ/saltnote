# SaltNote 系统架构参考文档（v0.5a / 0.5.0-alpha）

> 本文档面向开发者日常架构调阅与跨端联调维护，基于当前代码库 **v0.5a（Android `versionCode = 5`、`versionName = "0.5.0-alpha"`）** 整理，涵盖跨端分层、Loro CRDT 与 SQLite 双层存储、UniFFI 桥接、核心子系统、隐私边界不变量、Compose 平台层以及构建排障速查。

---

## 1. 系统总览与设计原则

SaltNote 是一款**本地优先（Local-First）、零中心后端依赖、支持 BYOK 多模态 AI 与双模手写/Markdown** 的知识管理与主动学习应用，核心设计遵循四条原则：

1. **共享 Rust 内核单一真源**：CRDT 文档状态、16 字节湿墨压缩与空间索引、AI 路由与隐私守卫、SQLite 全文/向量/FSRS 检索、WebDAV 与局域网 QUIC 同步均收敛在 Rust 工作区（[Cargo.toml](../rust/Cargo.toml)），Android 与桌面端 UI 仅负责呈现、手势采集与平台托管能力。
2. **权威 CRDT + 可重建派生索引分离**：`.loro` 文档与增量 `.delta` 是唯一跨设备权威真相；SQLite 检索与学习洞察索引完全从 CRDT 状态派生，随时可无损重建。
3. **凭据与隐私数据严格物理隔离**：API Key、WebDAV 密码等机密只保存在系统安全库（Keystore / DPAPI / Keychain / SecretService），同步配置仅存 `vault://` 逻辑引用；私密内容在触及网络与秘钥查找前强制拦截。
4. **优雅降级与离线可用**：所有局部智能能力（FTS5 中英文检索、Related Sparks、Inbox 目标页推荐、Mastery Radar、Leech 判定、Focus 微复习计划）均不依赖网络或外部 AI 模型。

### 核心技术栈与版本（源自 [libs.versions.toml](../gradle/libs.versions.toml) 与各 `Cargo.toml`）

| 层次 | 关键技术 / Crate / 依赖 | 版本 | 主要职责 |
| :--- | :--- | :--- | :--- |
| **Android & Kotlin** | AGP / Kotlin / Compose Multiplatform | `9.1.0` / `2.3.20` / `1.10.2` | 跨平台 UI 框架与 Android 构建工具链（`minSdk 29` / `targetSdk 36` / `compileSdk 37`） |
| **跨语言桥接** | `uniffi` + `uniffi-bindgen` / JNA | `0.28.3` / `5.16.0` | 生成 Kotlin 绑定、`async_runtime = "tokio"` 异步服务与回调接口 |
| **CRDT 文档核心** | `loro` / `sha2` / `chrono` | `1.10` | Loro 多容器 CRDT 文档、本地 WAL 崩溃恢复、`.md` 投影 |
| **画布与图形引擎** | `rstar` / `image` (PNG/JPEG/WebP) | `0.12` / `0.25` | R-Tree 空间索引、OneEuro 滤波、WebP 切片与图片资产管线 |
| **本地索引与复习** | `rusqlite` (`bundled`) / `fsrs` | `0.32` / `7.0` | SQLite WAL + FTS5 (`unicode61`)、分块向量检索与 FSRS 排程 |
| **AI 协议路由** | `reqwest` (`rustls-tls-webpki-roots`) / `tokio` | `0.12` / `1` | OpenAI Compatible / Anthropic / Gemini / Ollama SSE 流式与 Embeddings |
| **双引擎同步** | `opendal` (`services-webdav`) / `quinn` / `mdns-sd` / `rcgen` / `rustls` | `0.51` / `0.11` / `0.11` / `0.13` / `0.23` | WebDAV 单写者增量同步与局域网 mDNS + QUIC mTLS (`SLTV2`) P2P 同步/中继 |
| **UI 生态组件** | `latex-renderer` / `zxing` / `CameraX` / `Glance` | `1.6.3` / `3.5.3` / `1.4.2` / `1.1.1` | KaTeX 公式渲染、二维码配对生成与扫码、快捷拍照与桌面小组件 |

---

## 2. 仓库结构与模块依赖拓扑

```mermaid
flowchart TD
    AND[":app:androidApp<br/>(MainActivity / ShareIngestActivity / Widget / QuickTiles)"] --> UI
    UI[":app:composeApp<br/>(Compose Multiplatform UI + SaltAppState + PlatformHooks)"] --> NB
    NB[":app:nativeBridge<br/>(SaltNoteClient / SecretVault / UniFFI Kotlin)"] -->|JNI / JNA| FFI
    FFI["salt-ffi (saltnote_ffi)<br/>Global Tokio Facade + FfiError"] --> CRDT["salt-crdt<br/>(Loro CRDT + WAL + VaultPaths)"]
    FFI --> CANVAS["salt-canvas<br/>(1Euro + rstar R-Tree + WebP Slice)"]
    FFI --> INTEL["salt-intel<br/>(SQLite FTS5 + Chunks + FSRS 7)"]
    FFI --> ROUTER["salt-router<br/>(BYOK Router + Privacy Guard)"]
    FFI --> SYNC["salt-sync<br/>(WebDAV + QUIC SLTV2 + SaltRelay)"]
    SYNC --> CRDT
    SYNC --> ROUTER
    INTEL --> CRDT
    INTEL --> CANVAS
    CRDT --> TYPES["salt-types<br/>(Shared DTO / Preset / Error / Endpoint Guard)"]
    CANVAS --> TYPES
    INTEL --> TYPES
    ROUTER --> TYPES
    SYNC --> TYPES
    FFI --> TYPES
    UB["rust/uniffi-bindgen"] -.->|Generate Kotlin Bindings| NB
```

### Rust 工作区成员（[rust/Cargo.toml](../rust/Cargo.toml)）

| Crate / Binary | 核心源码 | 职责摘要 |
| :--- | :--- | :--- |
| `salt-types` | [lib.rs](../rust/crates/salt-types/src/lib.rs) | 全局错误 `SaltError`、笔刷与盐晕预设（`BrushKind::HaloEmerald` / `builtin.emerald_tutor`）、`HaloAnnotation` / `FlashCard` / `RouterConfig` 数据模型、私有地址判断与日志脱敏、AI 输出解析 |
| `salt-canvas` | [lib.rs](../rust/crates/salt-canvas/src/lib.rs) | `OneEuroFilter` 笔迹平滑、16B/点二进制压缩、LOD 三角网格细分、`CanvasSpatialIndex` (`rstar`) 视口/橡皮擦/套索查询、WebP 切片渲染、Markdown 上下文提取 |
| `salt-crdt` | [lib.rs](../rust/crates/salt-crdt/src/lib.rs) | `VaultPaths`、`VaultStore`、`DeltaPacket`、多画布/多子文档 CRDT 存储、本地 `wal.bin` 崩溃恢复、Loro 增量打包与远端合并、`replace_leech_card_with_splits` 原子写入 |
| `salt-intel` | [lib.rs](../rust/crates/salt-intel/src/lib.rs) | `IntelEngine`、`pages_fts`/`chunks_fts` (CJK+Latin 分词)、`page_chunks`/`chunk_embeddings` 混合检索与 RRF 融合、`fsrs_card_state` 调度、`compute_learning_insights`、`is_leech_card` |
| `salt-router` | [lib.rs](../rust/crates/salt-router/src/lib.rs) | `SaltRouter`、`enforce_privacy_guard`、SSE 多轮对话 `stream_chat`（含视觉失败回退与取消令牌）、Prompt 组装、Active Recall 工具方法、Embeddings 与 Inbox 多模态富化 |
| `salt-sync` | [lib.rs](../rust/crates/salt-sync/src/lib.rs), [p2p.rs](../rust/crates/salt-sync/src/p2p.rs), [webdav.rs](../rust/crates/salt-sync/src/webdav.rs) | `WebDavSyncClient`（OpenDAL 单写者同步）与 `LanP2pNode`（mDNS + UDP Beacon + QUIC mTLS 1.3 `SLTV2` + `SaltRelay` 中继） |
| `salt-ffi` | [lib.rs](../rust/crates/salt-ffi/src/lib.rs) | `saltnote_ffi` 动态库总门面，导出 `SaltEngine` / `InboxService` / `IntelService` / `HaloCancelHandle` 与跨平台回调接口 |
| `uniffi-bindgen` | `rust/uniffi-bindgen` | 构建期从 `saltnote_ffi` 产物生成 Kotlin UniFFI 绑定 |

### Gradle 模块（[settings.gradle.kts](../settings.gradle.kts)）

| Gradle 模块 | 关键源码 | 职责摘要 |
| :--- | :--- | :--- |
| `:app:nativeBridge` | [SaltClient.kt](../app/nativeBridge/src/commonMain/kotlin/com/saltnote/bridge/SaltClient.kt), [SaltModels.kt](../app/nativeBridge/src/commonMain/kotlin/com/saltnote/bridge/SaltModels.kt), [NativeSaltClient.kt](../app/nativeBridge/src/jvmAndroidMain/kotlin/com/saltnote/bridge/NativeSaltClient.kt) | 定义跨平台 `SaltNoteClient` / `SecretVault` 接口、Kotlin DTO、JVM/Android 统一 JNI 适配及系统安全存储实现（[AndroidSecretVault.kt](../app/nativeBridge/src/androidMain/kotlin/com/saltnote/bridge/AndroidSecretVault.kt)、[DesktopSecretVault.kt](../app/nativeBridge/src/desktopMain/kotlin/com/saltnote/bridge/DesktopSecretVault.kt)） |
| `:app:composeApp` | [SaltNoteApp.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/SaltNoteApp.kt), [SaltAppState.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/SaltAppState.kt), [PlatformHooks.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/platform/PlatformHooks.kt) | 自适应 Compose Multiplatform UI、状态容器、5 语本地化、桌面启动入口（[Main.kt](../app/composeApp/src/desktopMain/kotlin/com/saltnote/desktop/Main.kt)）与桌面/Android 平台钩子 |
| `:app:androidApp` | [MainActivity.kt](../app/androidApp/src/main/kotlin/com/saltnote/android/MainActivity.kt), [SaltClientRegistry.kt](../app/androidApp/src/main/kotlin/com/saltnote/android/SaltClientRegistry.kt) | Android 宿主与系统集成：系统分享接收、Glance 小组件、Quick Settings 磁贴、CameraX/权限桥接、打包 `arm64-v8a` APK |

---

## 3. 双层存储架构（权威 CRDT + 可重建派生索引）

### 3.1 Vault 磁盘布局（定义于 [salt-crdt](../rust/crates/salt-crdt/src/lib.rs) `VaultPaths`）

```text
<vault_root>/
├── pages/                                      # 可阅读/可同步：每页对应 {page_id}.loro + {page_id}.md 投影
├── assets/                                     # 可同步二进制资产（照片 WebP、缩略图、Ogg 语音等）
└── .saltnote/
    ├── config/                                 # 共享配置（严禁写入明文密码/API Key）
    │   ├── router.json                         # BYOK 模型端点与 Grounding / Embedding 设置
    │   ├── halo_presets.json                   # Halo 预设列表（open 时自动补齐 builtin.emerald_tutor）
    │   └── webdav.json                         # WebDAV 地址、root_path 与 password_key_ref
    ├── sync/                                   # 多端协同增量与清单区
    │   ├── manifests/{device_id}.json          # 各设备版本向量 (Version Vector) 与清单
    │   └── deltas/{device_id}/{ts}_{seq}.delta # 序列化 DeltaPacket 增量包
    └── local/                                  # [同步硬编码忽略] 严禁上传 WebDAV
        ├── index.sqlite                        # SQLite WAL 派生检索/FSRS/分块向量库
        ├── wal.bin                             # 本地崩溃恢复预写日志 (Write-Ahead Log)
        ├── cache/slices/                       # Canvas WebP 局部切片缓存
        ├── device_state.json                   # 当前设备 ID、名称与本地同步修订号
        ├── paired_peers.json                   # 已配对 LAN 设备及 Ed25519 指纹列表
        ├── sync_prefs.json                     # 自动同步、计费网络与镜像策略偏好
        └── ui_prefs.json                       # 界面主题、笔刷、Paper 样式、最近访问记录
```

### 3.2 Loro CRDT 容器 Schema

- **根文档 `VAULT_ROOT_DOC_ID` (`"__vault_root__"`)**
  - `inbox`（`LoroMap`）：v0.1 兼容采集容器（只读/迁移保留）。
  - `inbox_v2`（`LoroMap`）：v0.2+ 并发安全盐池，各字段独立键写入，支持多端并发 AI 富化与 `consume_into_page` 归档不互相覆盖。
- **单页文档（每个 `page_id` 对应独立 `LoroDoc`）**
  - `meta` (`LoroMap`)：`page_id`、`title`、`mode` (`study` / `journal`)、`is_private`、`tags`、`created_at_utc`、`updated_at_utc`、`is_deleted`（墓碑删除防复活）。
  - `body` (`LoroText`)：主文档（`MAIN_DOC_ID = "main"`）Markdown 正文。
  - `doc_body_{doc_id}` (`LoroText`) + `doc_meta` (`LoroMap`)：v0.3+ 多子文档正文与元信息（如 `doc_{ulid}`）。
  - `canvas` (`LoroMap`) + `canvas_meta` (`LoroMap`)：多画布容器（含默认 `MAIN_CANVAS_ID = "main"` 与 `cvs_{ulid}`），内部存储笔画二进制包、图片节点 `CanvasImageNode` 与删除/变换墓碑。
  - `halos` (`LoroMap`)：盐晕标注与 AI 结果，v0.5a 向后兼容扩展了 `thread: Vec<HaloTurn>`、`citations: Vec<HaloCitation>`、`source_is_private: bool`（老版本反序列化自动提供默认值）。
  - `cards` (`LoroMap`)：FSRS 闪卡主数据，v0.5a 扩展了 `card_kind`（如 `"atomic_split"`）、`hint_text`、`misconception_note` 及归档标志。
  - `fsrs_logs` (`LoroList`)：追加写复习事件日志，与 `cards` 分离以避免多端并发复习相互覆盖。
- **持久化与原子性**：所有对 `LoroDoc` 的修改先受 `wal_lock` 保护写入 `.saltnote/local/wal.bin`；`VaultStore::open` 启动时先重放磁盘 `deltas/`，再重放未刷盘的 `wal.bin`；Leech 卡拆分（`replace_leech_card_with_splits`）在单次 WAL 写入中同时归档原卡并生成 1–3 张新原子卡，保留复习日志完整性。

### 3.3 SQLite 派生索引 Schema（`IntelEngine` in [salt-intel](../rust/crates/salt-intel/src/lib.rs)）

数据库运行于 `PRAGMA journal_mode = WAL; PRAGMA synchronous = NORMAL;`，由 `IntelEngine::spawn_background_listener` 监听 `DocChangeEvent` 实时更新，并可在损坏或升级时调用 `rebuild_from_vault` 全量重建：

| 表 / 虚表名称 | 类型 / 索引 | 存储内容与用途 |
| :--- | :--- | :--- |
| `pages_meta` | 普通表（含 `tags_json` 列迁移） | 页面 `page_id`、`title`、`is_private`、`updated_at_utc`、`tags_json`，供标签匹配、隐私过滤与火花推荐使用 |
| `pages_fts` | `FTS5` (`unicode61`) | 通过 `tokenize_cjk_and_latin` 对 CJK 字符与拉丁词干混合分词，支撑毫秒级全文搜索 |
| `fsrs_card_state` | 普通表 + `idx_fsrs_due(due_at_utc)` | 从 `cards` + `fsrs_logs` 回放计算的当前 FSRS `stability` / `difficulty` / `reps` / `lapses` / `state` / `due_at_utc` / `archived`，支撑微复习计划与 Mastery Radar |
| `page_chunks` | 普通表 + `idx_chunks_page(page_id)` | `split_markdown_into_chunks` 生成的文档分块（含主/子文档 `doc_id`、`heading`、原文偏移量 `char_offset` 与内容哈希），避免污染 `.loro` 文件体积 |
| `chunks_fts` | `FTS5` (`unicode61`) | 对 `page_chunks` 标题与正文分词索引，支撑离线 Vault Grounding 与 Inbox 归档建议 |
| `chunk_embeddings` | 复合主键 `(chunk_id, model_id)` | 可选存储 `dims`、浮点向量 `vector_blob` 与 `content_hash`，用于混合检索（Cosine + RRF 重排） |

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
- **Kotlin 桥接层**：[SaltNoteClient](../app/nativeBridge/src/commonMain/kotlin/com/saltnote/bridge/SaltClient.kt) 定义 `commonMain` 跨平台接口，[NativeSaltClient](../app/nativeBridge/src/jvmAndroidMain/kotlin/com/saltnote/bridge/NativeSaltClient.kt) 在 `jvmAndroidMain` 共享 UniFFI 调用与 `kotlinx.serialization` JSON 编解码；基础对象采用强类型 UniFFI Record，迭代频繁的复杂快照与 AI 负载通过 `*_json` 通道传回并反序列化，大幅降低二进制绑定破坏风险。
- **凭据安全存储**：
  - Android（[AndroidSecretVault.kt](../app/nativeBridge/src/androidMain/kotlin/com/saltnote/bridge/AndroidSecretVault.kt)）：使用 `AndroidKeyStore` 生成 AES-256-GCM 主密钥（别名 `saltnote_byok_master_v1`），密文按 `IV (12B) + Ciphertext` 存在应用私有 `SharedPreferences` (`saltnote_encrypted_secrets`)。
  - Desktop（[DesktopSecretVault.kt](../app/nativeBridge/src/desktopMain/kotlin/com/saltnote/bridge/DesktopSecretVault.kt)）：Windows 使用 JNA DPAPI 存入 `%LOCALAPPDATA%\SaltNote\secrets\*.dpapi`；macOS 存入 Keychain (`security`)；Linux 存入 `secret-tool`。

---

## 5. 核心子系统设计

### 5.1 双模画布与低延迟湿墨（[salt-canvas](../rust/crates/salt-canvas/src/lib.rs) + `PlatformInkSurface`）

1. **实时湿墨层**：Android 在 `PlatformInkSurface` 使用硬件加速与 `androidx.input:input-motionprediction` 预测笔迹路径，支持仅手写笔防误触（`stylusOnlyMode`）与内联画布滚动透传；Desktop 将鼠标速度映射为模拟压感与滚轮/双指缩放。
2. **数据压缩与平滑**：抬笔后原始采样经 `OneEuroFilter` 去抖，以每点 **16 字节**的紧密二进制结构写入 Loro（`compress_stroke`），支持实时 `tessellate_stroke` LOD 网格三角化渲染，兼顾 10,000+ 笔画页面流畅缩放与低 CRDT 存储开销。
3. **空间检索与盐晕提取**：每页画布维护基于 `rstar` 的 `CanvasSpatialIndex`，支撑视口剔除查询（`query_rect`）、橡皮擦碰撞（`query_eraser_hits`）与圈选套索（`resolve_lasso_selection`）。圈选触发 Halo 时，引擎依据预设策略裁剪高精度 WebP 画布局部切片（`render_canvas_slice_webp`）或抽取锚点周边文本（`extract_markdown_context`）。

### 5.2 AI Native Learning 与 BYOK 路由（[salt-router](../rust/crates/salt-router/src/lib.rs) + [salt-intel](../rust/crates/salt-intel/src/lib.rs)）

#### 四支语义盐晕笔（`default_halo_presets()` in [salt-types](../rust/crates/salt-types/src/lib.rs)）

| Preset ID | 笔刷枚举 & 颜色 | 视觉策略 (`VisionPolicy`) | 输出模式 (`HaloOutputMode`) | 功能与 v0.5a 增强 |
| :--- | :--- | :--- | :--- | :--- |
| `builtin.amber_expand` | `HaloAmber` (`#F5C242`) | `TextShortCircuitIfClean` | `MarkdownExpand` | 概念扩充、直觉类比、Markdown+LaTeX 总结 |
| `builtin.glacier_card` | `HaloGlacier` (`#4EA8DE`) | `TextShortCircuitIfClean` | `FlashcardJson` | 提炼 1–3 张 Q/A FSRS 闪卡并一键入库 |
| `builtin.mineral_ocr` | `HaloMineral` (`#8D99AE`) | `ForceWebpSlice` | `OcrMarkdown` | 严格逐字 OCR 转写笔迹与数学公式 |
| `builtin.emerald_tutor` | `HaloEmerald` (`#2A9D8F`) | `TextShortCircuitIfClean` | `SocraticTutor` | **v0.5a 苏格拉底诊断**：首轮不剧透答案、多轮对话 `thread`、快捷追问、校验 Vault 引用 `[[page_id|Title]]`、一键抽取误区卡 (`[!salt-emerald]` 融合) |

#### 关键 AI 与学习链路
- **多协议 BYOK 适配（`AiProviderKind`）**：统一适配 `open_ai_compatible`、Anthropic (`x-api-key`)、Gemini (`x-goog-api-key`) 与本地 `ollama_local`；`stream_chat` 支持多轮上下文、`CancellationToken` 协作取消，当视觉多模态请求遭模型拒绝时可自动回退纯文本模式继续诊断。
- **FSRS 主动回忆与 Leech 治理**：
  - 渐进提示（`generate_card_hint`）、费曼文本自解释评分与建议评级采纳（`evaluate_feynman_recall`）、迁移应用题测验（`generate_transfer_quiz`）。
  - **Leech 自动判定**：`is_leech_card` 规则为 `lapses >= 2 || (reps >= 3 && difficulty >= 7.8)`；触发后调用 `propose_leech_split` 生成原因诊断、助记提示与 1–3 张可编辑原子卡草案，确认后由 `apply_leech_split_json` 在单次 WAL 事务中原子替换并归档原卡。
- **Vault Grounding、Related Sparks 与 Inbox 建议**：
  - `query_grounding_chunks` 使用 `chunks_fts` BM25 检索；当启用并已同步 `chunk_embeddings` 时，叠加余弦相似度并以 RRF（Reciprocal Rank Fusion）重排；模型输出经 `extract_verified_citations` 对照本地 Vault 元数据校验，防止幻觉引用。
  - `find_related_notes`（基于标签重合 + FTS 匹配）驱动笔记页底部的离线 Related Sparks；`suggest_target_page_for_text` 驱动盐池抽屉离线归档推荐。
- **Mastery Radar & Weakness Briefing**：
  - `compute_learning_insights` 在本地离线汇总平均保留率、近 7 天复习量、高危卡数、Leech 数及薄弱页面/标签榜；支持 `build_focused_micro_review_plan` 定向微复习，以及 `stream_weakness_briefing` 流式生成可存为子文档的薄弱点简报。

### 5.3 隐私边界与安全不变量

```mermaid
flowchart LR
    REQ["AI / Grounding / Embedding 请求"] --> SRC{"判定私密 provenance<br/>page.is_private || inbox.is_private<br/>|| halo.source_is_private"}
    SRC -->|非私密| CLOUD_OK["正常检索非私密分块 (is_private = 0)<br/>允许请求任意已配置 Endpoint"]
    SRC -->|私密| GUARD["SaltRouter::enforce_privacy_guard<br/>校验 is_local_or_rfc1918_endpoint(base_url)"]
    GUARD -->|"localhost / 127.0.0.1 / ::1<br/>.local / RFC1918 内网地址"| SECRET["调用 PlatformSecretStore 读取秘钥<br/>仅发往局域网/本机模型"]
    GUARD -->|公网云端域名 / IP| BLOCK["在读取秘钥前立即拦截!<br/>返回 PrivacyBlocked，零网络请求与零秘钥读取"]
```

1. **秘钥读取前拦截**：`enforce_privacy_guard` 严禁在确认端口安全前调用 `PlatformSecretStore::get_secret`，防止未发送请求却触发秘钥解密或内存暴露。
2. **跨页私密溯源 (`source_is_private`)**：即使私密盐池条目或私密推导生成的 Halo 挂载在公开页面上，`HaloAnnotation.source_is_private = true` 依然锁死后续跟进对话、误区制卡、Feynman 评估与简报生成不得发往云端。
3. **云端 Grounding / Embedding 零泄漏**：当目标为非本地端点时，SQL 查询强制加入 `is_private = 0` 条件；云端向量同步（`sync_vault_embeddings_json`）跳过所有私密页面分块；配置保存前校验 `validate_router_config_no_plaintext_keys`（禁止明文密钥落盘），错误日志统一经 `redact_sensitive_text` 过滤认证头。

### 5.4 双引擎同步与局域网算力中继（[salt-sync](../rust/crates/salt-sync/src/lib.rs)）

| 同步引擎 | 传输与安全层 | 核心机制与策略 |
| :--- | :--- | :--- |
| **局域网 P2P (`LanP2pNode`)** | mDNS (`_saltsync._tcp.local.`) + UDP Beacon (`47822`) + QUIC (`47821`) 双向 mTLS 1.3 | 自签 Ed25519 证书指纹钉扎；256-bit Pairing Token / 6 位 PIN（10 分钟有效期，累计 5 次错误强制锁定并轮换）；二进制帧协议 `SLTV2`（`FRAME_PAIR_REQ 0x01` ~ `FRAME_ASSET 0x13`、`FRAME_RELAY_REQ/RESP 0x20/0x21`、`FRAME_ERROR 0x7F`）；支持流式 64KB 分块传资产与 `SaltRelay` 将手机端语音/照片转发到桌面端局域网大模型富化 |
| **云端 WebDAV (`WebDavSyncClient`)** | Apache OpenDAL (`services-webdav`) + `reqwest` (`rustls`) | 单写者增量模式：上传本地 `deltas/` 与签名资产，采用原子 `PUT *.tmp -> MOVE` 防半写损坏，仅更新自身 `manifests/{device_id}.json`；遇 HTTP 429/网络波动执行指数退避 (`2s -> 4s -> 8s -> 30s`)；**计费网络策略**自动延迟大附件，仅同步文本 delta 与小缩略图；硬编码排除 `.saltnote/local/**` |

---

## 6. Compose UI 与双端平台层架构

### 6.1 状态管理、自适应布局与国际化的组织

- **全局状态中枢（[SaltAppState.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/SaltAppState.kt)）**：单向维护页面列表、多画布/子文档切换、输入防抖刷盘、流式 Halo 气泡（`activeCrystal`）、微复习状态、Mastery Radar、Weakness Briefing（`WeaknessBriefingState`）、同步进度与 Toast 提示。
- **6 大主导航（`NavTab`）**：`Home`（今日工作台/雷达）、`Hub`（盐池碎片与语音/拍照采集）、`Notes`（双模笔记工作区）、`Review`（FSRS 闪卡与主动回忆）、`Sync`（WebDAV 与局域网互传/扫码配对）、`Settings`（BYOK 模型路由、Vault Grounding、Embedding 同步与主题语言）。
- **三档响应式布局（`WindowTier`）**：`Compact (<600dp)` 使用单栏与底部导航/折叠雷达、`Medium (600–960dp)` 使用侧边导轨与自适应分栏、`Expanded (>=960dp)` 展示完整三区或双模分屏工作台。
- **五语本地化（[SaltStrings.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/i18n/SaltStrings.kt)）**：完整覆盖 **简体中文 / 繁体中文 / English / 日本語 / 한국어**，并与 `SaltAppState` 的 AI 输出语言跟随策略协同。

### 6.2 核心组件与屏幕索引

| 源码文件 | 核心职责 |
| :--- | :--- |
| [SaltNoteApp.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/SaltNoteApp.kt) & [SaltNoteTheme.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/theme/SaltNoteTheme.kt) | 自适应应用壳层、纸张纹理与光影色调（含 `haloEmerald` / `haloEmeraldSoft`、`PaperSalt` / 暗夜模式）、全局快捷键与命令面板入口 |
| [WelcomeHomeScreen.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/WelcomeHomeScreen.kt) & [LearningInsightsComponents.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/LearningInsightsComponents.kt) | 今日脉搏、最近笔记与卡片、快速采集、Mastery Radar 指标与薄弱点、流式 Weakness Briefing 弹窗、Related Sparks 条带 |
| [NotesWorkspaceScreen.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/NotesWorkspaceScreen.kt), [DualCanvasView.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/DualCanvasView.kt), [DocumentEditorView.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/DocumentEditorView.kt) | 多画布/多子文档切换、工具停靠栏、4 支语义盐晕笔切换、内联画布块 `salt-canvas`、目录大纲与 Markdown 工具条 |
| [SaltHaloCrystalOverlay.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/SaltHaloCrystalOverlay.kt) & [MarkdownRenderer.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/MarkdownRenderer.kt) | 盐晶悬浮对话气泡（多轮追问、快捷诊断芯片、`[[page_id|Title]]` 跳转、误区制卡、融合进正文）与 `[!salt-emerald]` 等语义 Callout、KaTeX 公式、表格递归渲染 |
| [FsrsReviewScreen.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/FsrsReviewScreen.kt) | 卡片记忆复习队列、时间预算微复习、`focus_page/tag` 定向复习、Hint / Feynman 评分 / Transfer Quiz 与 Leech 诊断拆分弹窗 |
| [SaltTrayDrawer.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/SaltTrayDrawer.kt) & [FragmentHubScreen.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/FragmentHubScreen.kt) | 盐池图片/语音/文本抽屉、离线目标页智能推荐按钮、照片 Halo 圈选与拖拽插入画布/文档 |
| [SyncScreen.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SyncScreen.kt), [QrPairingComponents.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/QrPairingComponents.kt), [SettingsScreen.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsScreen.kt) | 局域网二维码配对（ZXing + CameraX）、PIN 配对、WebDAV 同步、模型配置测试及 Vault Grounding / Embedding 同步控制台 |

### 6.3 平台层与生命周期入口

- **平台抽象（[PlatformHooks.kt](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/platform/PlatformHooks.kt)）**：通过 Kotlin Multiplatform `expect / actual` 为 Android 与 Desktop 分别提供文件选择器、剪贴板、Ogg 录音/播放、网络与计费状态监听、局域网组播锁（`WifiManager.MulticastLock`）、CameraX 拍照与扫码、以及高帧率 `PlatformInkSurface`。
- **Android 多入口单例协同（[SaltClientRegistry.kt](../app/androidApp/src/main/kotlin/com/saltnote/android/SaltClientRegistry.kt)）**：[MainActivity.kt](../app/androidApp/src/main/kotlin/com/saltnote/android/MainActivity.kt)、系统分享接收 [ShareIngestActivity.kt](../app/androidApp/src/main/kotlin/com/saltnote/android/ShareIngestActivity.kt)、桌面小组件 [SaltInboxWidget.kt](../app/androidApp/src/main/kotlin/com/saltnote/android/SaltInboxWidget.kt) 与下拉快捷磁贴 [SaltQuickTiles.kt](../app/androidApp/src/main/kotlin/com/saltnote/android/SaltQuickTiles.kt) 共享同一个进程级 `SaltNoteClient` 单例，彻底避免多引擎并发打开带来的 WAL 与 SQLite 锁竞争，并在后台采集后智能触发 LAN / WebDAV 尽力同步。
- **Desktop 入口（[Main.kt](../app/composeApp/src/desktopMain/kotlin/com/saltnote/desktop/Main.kt)）**：使用默认 `1280x820dp` 窗口承载 `SaltNoteApp`，窗口关闭时依次调用 `appState.dispose()`、`client.flushDeltas()` 与 `client.stopLanP2p()` 确保零丢失落盘与端口释放。

---

## 7. 构建、测试与开发排障速查

### 常用验证命令

| 验证目标 | 执行命令 | 备注 |
| :--- | :--- | :--- |
| **Rust 工作区单测与混沌测试** | `cd rust; cargo test --workspace` | 涵盖 CRDT 收敛、WAL 恢复、FSRS、FTS5/向量混合、Router SSE 与隐私守卫、QUIC/WebDAV |
| **桌面端原生 DLL 与 UniFFI 生成** | `.\gradlew.bat :app:nativeBridge:buildRustDesktop :app:nativeBridge:generateUniFFIBindings` | 修改 Rust FFI 签名后执行；可附加 `--rerun-tasks` 强制重编 |
| **桌面端全套测试（Bridge + Compose）** | `.\gradlew.bat :app:nativeBridge:desktopTest :app:composeApp:desktopTest` | 使用临时 Vault 验证真实 E2E 链路与 Compose 工作流 |
| **桌面端运行应用** | `.\gradlew.bat :app:composeApp:run` | 直接启动 Desktop JVM 客户端 |
| **Android ARM64 交叉编译与 Debug APK** | `.\gradlew.bat :app:nativeBridge:buildRustAndroidArm64 :app:androidApp:assembleDebug` | 需通过环境变量或 `local.properties` 提供 `ANDROID_HOME` 与 `ANDROID_NDK_HOME`（已验证 NDK `27.2.12479018`） |
| **Android 分享烟测（需设备/模拟器）** | `.\gradlew.bat :app:nativeBridge:buildRustAndroidArm64 :app:androidApp:connectedSmokeAndroidTest` | 使用独立包名 `com.saltnote.alpha.smoke` |
| **基线已知缺陷回归集** | `.\gradlew.bat :app:composeApp:desktopTest -PsaltnoteReviewRegressions` / `cd rust; cargo test --workspace --locked --no-fail-fast review_regression_ -- --ignored` | 运行记录在基线提交的待修缺陷复现用例 |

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
