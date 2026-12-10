# SaltNote (v0.5b / 0.5.0-beta)

永久免费开源（Apache-2.0）、本地优先（Local-First）、零中心后端依赖、支持 BYOK 多模态 AI 与 Material Design 3 界面的双模手账与 **AI Native Learning** 笔记应用，覆盖 Android (`arm64-v8a`) 与桌面端（JVM）。

## 核心特性

- **双模笔记与多画布 / 多子文档**：单页支持多画布与多子文档自由扩展；1Euro 滤波配合每点 16 字节二进制压缩及 `rstar` R-Tree 空间索引，支持万级笔画流畅缩放、Markdown + KaTeX 公式与内联 `salt-canvas` 画布块。
- **资料夹**：PPT/PPTX、DOC/DOCX、XLS/XLSX 和 PDF 可链接到本机文件，也可导入 Vault 作为跨设备同步的资产。文档中的 `salt-material://` 链接可直接打开资料。
- **文档编辑**：选中文字时，文档 SaltHalo 仅发送该选区。光标处没有选区时使用邻近上下文。自动配对 Markdown、数学和中英文标点时，光标停在分隔符中间。
- **Socratic Salt Halo（AI Native Learning）**：内置 4 支语义盐晕笔（琥珀黄概念扩充、冰川蓝提炼闪卡、矿石灰逐字 OCR、**翡翠绿苏格拉底诊断** `builtin.emerald_tutor`）；支持多轮盐晶对话、`thread` 持久化、快捷追问、Vault 校验引用 `[[page_id|Title]]`、一键误区制卡与 `[!salt-emerald]` Callout 融合。
- **FSRS 主动回忆与 Mastery Radar**：基于 `fsrs` 的时间预算微复习、`page` / `tag` 定向复习、渐进提示、费曼文本自解释评分与评级采纳、迁移应用测验、Leech 难点自动识别（`lapses >= 2 || (reps >= 3 && difficulty >= 7.8)`）及 1–3 张原子卡拆分；本地离线汇总保留率雷达并支持流式生成可存为子文档的 Weakness Briefing。
- **Zero-Bloat Vault Grounding 与盐池采集**：由 `.loro` CRDT 状态在本地 SQLite WAL 中派生 `page_chunks`、`chunks_fts`（FTS5 `unicode61`）与可选 `chunk_embeddings`（Cosine + RRF 混合检索），提供离线 Related Sparks 关联推荐与 Salt Inbox 目标页归档建议；支持文本、拍照、Ogg 语音采集以及 Android 系统分享接收、Glance 小组件与 Quick Settings 快捷磁贴。
- **严格隐私边界与系统级凭据隔离**：BYOK 秘钥与 WebDAV 密码通过 `vault://` 引用托管在 Android Keystore (AES-256-GCM) / Windows DPAPI / macOS Keychain / Linux SecretService；`#private` 页面、私密 Inbox 与跨页 `source_is_private` 会在读取秘钥前拦截任何发往非本机 / 非 RFC1918 内网端点的请求，云端检索与向量同步亦自动过滤私密分块。
- **双引擎多端同步与局域网算力中继**：支持 Apache OpenDAL WebDAV 原子增量同步（`PUT *.tmp -> MOVE`、指数退避、计费网络大资产延迟），以及基于 mDNS + UDP Beacon + QUIC mTLS 1.3 (`SLTV2`) 的局域网点对点同步和 `SaltRelay` 局域网大模型富化中继。
- **自适应界面与五语本地化**：支持 Compact / Medium / Expanded 三档响应式布局、亮/暗纸张纹理主题、全局命令面板，以及简体中文、繁体中文、English、日本語、한국어 五种界面语言。设置分为常规、AI 服务、智能学习、存储与编辑器、关于五类，支持宽屏侧栏和紧凑标签切换，保留未保存的 AI 配置。

## 核心架构

```text
+-----------------------------------------------------------------------------+
|            Compose Multiplatform Material Design 3 UI (Kotlin / Skiko)      |
|  [今日工作台 & 雷达]  [盐池采集]  [多画布/子文档]  [盐晶对话]  [FSRS 主动回忆] |
+-------------------------------------+---------------------------------------+
| Android 平台层 (:app:androidApp)    | Desktop 平台层 (:app:composeApp)      |
| - 运动预测湿墨 + CameraX + Glance   | - 键鼠缩放与速度模拟压感              |
| - 系统分享 / 快捷磁贴 / Keystore    | - Windows DPAPI / Keychain / libsecret |
+-------------------------------------+---------------------------------------+
                          ▲ UniFFI 0.28+ (:app:nativeBridge)
                          ▼
+-----------------------------------------------------------------------------+
|                        Shared Rust Core (rust/crates/*)                     |
|  salt-types   │  salt-crdt (Loro + WAL)  │  salt-canvas (rstar + 1€ 滤波)   |
|  salt-intel (SQLite FTS5 / Chunks / Embeddings / FSRS-rs)                   |
|  salt-router (OpenAI / Anthropic / Gemini / Ollama + Privacy Guard)         |
|  salt-sync (OpenDAL WebDAV + mDNS/QUIC mTLS SLTV2 & SaltRelay)              |
|  salt-ffi (全局 Tokio 运行时与跨端 FFI 门面)                                 |
+-----------------------------------------------------------------------------+
```

完整模块拓扑、CRDT 容器 Schema、SQLite 表结构、协议与安全不变量请参阅 [系统架构参考文档](docs/ARCHITECTURE.md)。

## 快速构建与验证

### 1. Rust 核心单元与混沌测试
```bash
cd rust
cargo test --workspace
```

### 2. 编译桌面端原生库并生成 Kotlin UniFFI 绑定
```bash
./gradlew :app:nativeBridge:buildRustDesktop :app:nativeBridge:generateUniFFIBindings
```

> **Windows 桌面端注意**：重新编译 `saltnote_ffi.dll` 前，请先关闭桌面端进程并执行 `./gradlew --stop` 以释放 DLL 文件句柄；若修改 Rust 源码后 Gradle 提示 `UP-TO-DATE`，请附加 `--rerun-tasks` 强制重编与重新生成绑定。

### 3. 运行桌面端 FFI 端到端测试 / 启动桌面端
```bash
./gradlew :app:nativeBridge:desktopTest
./gradlew :app:composeApp:run
```

### 4. 交叉编译 Android ARM64 动态库并构建 / 安装 APK
```bash
./gradlew :app:nativeBridge:buildRustAndroidArm64 :app:androidApp:assembleDebug
# 真机已通过 ADB 连接时：
./gradlew :app:nativeBridge:buildRustAndroidArm64 :app:androidApp:installDebug
```

> 请通过环境变量（`ANDROID_HOME`、`ANDROID_NDK_HOME`）或未纳入版本控制的 `local.properties` 指定本地 Android SDK 与 NDK（已验证 NDK `27.2.12479018`）。

### 5. 运行真实使用流程测试

```bash
./gradlew :app:nativeBridge:desktopTest :app:composeApp:desktopTest
./gradlew :app:nativeBridge:buildRustAndroidArm64 :app:androidApp:connectedSmokeAndroidTest
```

桌面测试通过临时资料库覆盖首次启动、快速采集、文档切换、搜索、备份、画布、FSRS 复习与 v0.5a 学习闭环。Android 测试需要支持 `arm64-v8a` 的设备或模拟器，测试包使用独立应用 ID `com.saltnote.alpha.smoke`，覆盖系统分享文本、链接和照片。

以下命令运行审查发现的缺陷回归用例（对应缺陷均已修复，Rust 侧 `review_regression_*` 已纳入默认 `cargo test --workspace`，不再忽略）：

```bash
./gradlew :app:composeApp:desktopTest -PsaltnoteReviewRegressions
cd rust
cargo test --workspace --locked --no-fail-fast review_regression_
```

## 文档导航

- [系统架构参考文档（v0.5b）](docs/ARCHITECTURE.md) —— 模块拓扑、Loro CRDT + SQLite 双层存储、UniFFI 桥接、隐私边界、双引擎同步与排障速查
- [Design Language 2.0 设计系统参考文档](docs/DESIGN_SYSTEM_V2.md)
- [v0.5b 资料夹、文档编辑与设置发布说明](docs/saltnote_v0.5-beta.md)
- [v0.5a AI Native Learning 发布说明](docs/saltnote_v0.5-alpha.md)
- [v0.2-alpha 盐池采集与碎片化 FSRS 设计文档](docs/saltnote_v0.2-alpha.md)
- [v0.1-alpha MVP 开发规范](docs/saltnote-alpha-v0.1-mvp.md)

## 开源协议

本项目采用 [Apache License 2.0](LICENSE)。
