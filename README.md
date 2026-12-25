# SaltNote (v1.0.1-RC)

永久免费开源（Apache-2.0）、本地优先（Local-First）、零中心后端依赖、支持 BYOK 多模态 AI 与 Material Design 3 界面的个人学习系统与双模笔记本，覆盖 Android (`arm64-v8a`) 与桌面端（JVM）。

## 核心特性

- **双端 UI/UX 全面重构与纸感深浅主题（v1.0.1-RC）**：全新温润纸感浅色（`#FFFDF8`）与炭灰深色（`#191C22`）语义色板、钴蓝主色、五语字阶角色（Noto Serif SC / Noto Sans SC / Plus Jakarta Sans / JetBrains Mono / STIX Two Text）与本机外观持久化（跟随系统 / 浅色 / 深色 + 正文字面切换）；统一桌面与手机四入口（今日 / 笔记 / 盐池 / 复习）与窗口断点策略，重做今日任务首屏与学习目标隐私/范围往返保护，强化新建笔记直入编辑、右侧大纲/关联互斥面板、闪卡复习动态高度与四档语义评分、PDF 窄屏翻页优先工具栏，以及 Android edge-to-edge 系统栏与 Glance 小组件深浅色对齐。

- **学习目标与今日动态计划（v1.0.0-rc.1）**：围绕笔记、标签与教材 PDF 范围建立多学习目标（目标/考试日期、每日预算、活跃星期、固定模考位），首页离线生成今日学习计划与 7 天预览，自动分配到期复习、错题重做、主动回忆与精读任务，支持预算微调、区间并集进度统计、多端冲突解决、私密目标折叠与基于 `operation_id` 的幂等复习提交。
- **Salt Exam 闭卷模拟考与错题本（v1.0.0-rc.1）**：支持快速小测、限时模拟考、错题重做与自定义组卷（单选、多选、填空、简答、综合五类题型，确定性离线组卷）；闭卷作答物理隔离参考答案、锁定命令面板与跨页快捷跳转，集成可撤销 `StudyInkSurface` 手写草稿与防回拨计时器；复盘支持整数毫分制计分、作废题重算、采分点自评与可选四协议 AI 辅助出题/批改（前置 `#private` 零秘钥拦截 + 预览确认 + 逐项采纳），单页原子入库且绝不伪造 FSRS `ReviewLog`；错题本按「跨自然日 2 次独立全对」推进掌握阶段并联动学习计划、资料反查与 Salt Atlas。
- **加密完整备份、独立恢复、回收站与版本历史（v1.0.0-rc.1）**：基于纯 Rust `salt-backup`（`age` scrypt + ChaCha20-Poly1305 + ZIP64）一键生成并校验可迁移的 `.saltbackup` 完整备份（含笔记、资产、脱敏便携配置、工作流/测验/回忆草稿与版本历史）；支持打开前只读体检、冷重启哈希验证的新目录安全恢复、独占 `writer.lock`、刷盘删页保护、回收站安全还原、段落 Diff 版本历史（「恢复为副本」默认 / 「覆写当前」确认）、脱敏诊断报告、WebDAV 远端兼容性预检，以及可一键删除的离线 Demo 体验库。

- **应用内 PDF 阅读与批注（v0.8-beta）**：资料夹与 Markdown 链接默认在应用内分页阅读 PDF（桌面端 Apache PDFBox 64 MiB 缓存 / Android 原生 `PdfRenderer` 24 MiB 缓存、单页 ≤ 200 万像素、邻页预取与 100 MiB 上限校验），支持续读位置/缩放/书签/自定义页段、分批可取消的跨页全文查找、段落高亮、区域框选、便签、独立手写笔迹层（与笔记普通画布完全隔离）、一键摘录生成带出处子文档与手动闪卡，并保留「用其他应用打开」。
- **资料反向引用与精确往返（v0.8-beta）**：基于可重建的 SQLite `material_links` 索引，按全资料或物理页反查关联笔记、闪卡、批注、手写页与已保存回忆（兼容 v0.7 既有工作流产物、支持多出处卡片与 Leech 拆卡出处继承），支持双向跳转并在编辑正文刷盘后返回原 PDF 页码与缩放视口；公开视图默认隐藏私密页面标题、内容与计数。
- **Salt Atlas 学习地图与按页定向复习（v0.8-beta）**：按物理页网格与自定义页段直观呈现关联卡片数、到期、Leech 难点、估算回忆率、批注/笔迹与主动回忆记录，提供可解释状态码与优先复习清单，支持选页一键发起 FSRS 定向复习（`ReviewScope::Material`）或进入空白回忆；仅在复习界面主动评级时写入 `ReviewLog`。
- **空白画布主动回忆 Salt Recall（v0.8-beta）**：支持对单份 PDF 选定 1–10 页进行完全离线的闭卷手写或键入作答（带倒计时、本机草稿恢复与显式提示标记），交卷冻结后并排对照原文自评、记录遗漏点并经单次 WAL 事务幂等入库（独立 `recall_ink` 存储，按需可复制独立副本至笔记画布）；另支持可选的多模态视觉/文本 AI 协助比对（内存有界 WebP 切片 + 原始位图区域裁片 + 发送前清单预览确认 + 四协议适配 + 严格不降级与私密零外发拦截）。
- **供应商模型目录与可靠设置中心（v0.7.1-beta）**：在「AI 服务」按供应商连接聚合管理 OpenAI 兼容 / Anthropic / Gemini / Ollama 端点与共享凭据，支持带路径前缀与分页的跨协议只读模型发现（`SaltRouter::discover_models`）、搜索勾选或手动添加多模型并分配为不同默认路由，同时完整保留 `router.json` 旧有 ID 兼容；设置页采用统一单选下拉 `SettingsSelectRow`（支持键盘导航、焦点恢复与无障碍语义）、按容器宽度自适应的窄屏两级分类导航及统一命令面板入口；所有配置写入串行按分类合并、失败保留重试、切库前确认草稿，连接测试与向量索引严格只读已保存配置。
- **PDF 资料学习工作流（v0.7b）**：在资料夹选中带文字层的 PDF（支持 Vault 同步附件与本机链接），通过 Rust `lopdf` 按物理页提取正文并生成带段落出处的结构化学习笔记与 FSRS 闪卡草稿；支持内置与自定义可复用工作流模板、桌面端审核与原文并排编辑 / 紧凑屏切换保留进度、乐观并发草稿恢复与单次 WAL 事务幂等入库；笔记中的 `salt-material://<id>?ref=<ref>` 链接与 FSRS 卡片「查看原文」共用应用内 PDF 预览（桌面 Apache PDFBox / Android `PdfRenderer`），直达对应物理页并高亮原文段落。
- **双模笔记与多画布 / 多子文档**：单页支持多画布与多子文档自由扩展；1Euro 滤波配合每点 16 字节二进制压缩及 `rstar` R-Tree 空间索引，支持万级笔画流畅缩放、Markdown + KaTeX 公式与内联 `salt-canvas` 画布块。
- **资料夹**：PPT/PPTX、DOC/DOCX、XLS/XLSX 和 PDF 可链接到本机文件，也可导入 Vault 作为跨设备同步的资产。文档中的 `salt-material://` 链接可直接打开资料，带 `?ref=` 的引用链接可打开应用内 PDF 原文预览。
- **文档编辑**：选中文字时，文档 SaltHalo 仅发送该选区。光标处没有选区时使用邻近上下文。自动配对 Markdown、数学和中英文标点时，光标停在分隔符中间。
- **Socratic Salt Halo（AI Native Learning）**：内置 4 支语义盐晕笔（琥珀黄概念扩充、冰川蓝提炼闪卡、矿石灰逐字 OCR、**翡翠绿苏格拉底诊断** `builtin.emerald_tutor`）；支持多轮盐晶对话、`thread` 持久化、快捷追问、Vault 校验引用 `[[page_id|Title]]`、一键误区制卡与 `[!salt-emerald]` Callout 融合。
- **FSRS 主动回忆与 Mastery Radar**：基于 `fsrs` 的时间预算微复习、`page` / `tag` 定向复习、渐进提示、费曼文本自解释评分与评级采纳、迁移应用测验、Leech 难点自动识别（`lapses >= 2 || (reps >= 3 && difficulty >= 7.8)`）及 1–3 张原子卡拆分；本地离线汇总保留率雷达并支持流式生成可存为子文档的 Weakness Briefing。
- **Zero-Bloat Vault Grounding 与盐池采集**：由 `.loro` CRDT 状态在本地 SQLite WAL 中派生 `page_chunks`、`chunks_fts`（FTS5 `unicode61`）与可选 `chunk_embeddings`（Cosine + RRF 混合检索），提供离线 Related Sparks 关联推荐与 Salt Inbox 目标页归档建议；支持文本、拍照、语音采集以及 Android 系统分享接收、Glance 小组件与 Quick Settings 快捷磁贴。
- **严格隐私边界与系统级凭据隔离**：BYOK 秘钥与 WebDAV 密码通过 `vault://` 引用托管在 Android Keystore (AES-256-GCM) / Windows DPAPI / macOS Keychain / Linux SecretService；`#private` 页面、私密 Inbox、私密 PDF 工作流与跨页 `source_is_private` 会在读取秘钥前拦截任何发往非本机 / 非 RFC1918 内网端点的请求，云端检索与向量同步亦自动过滤私密分块。
- **双引擎多端同步与局域网算力中继**：支持 Apache OpenDAL WebDAV 原子增量同步（`PUT *.tmp -> MOVE`、指数退避、计费网络大资产延迟），以及基于 mDNS + UDP Beacon + QUIC mTLS 1.3 (`SLTV2`) 的局域网点对点同步和 `SaltRelay` 局域网大模型富化中继。
- **Design Language 2.0 / v4 纸感排版与五语本地化**：支持 Compact / Medium / Expanded 三档响应式布局、纸感日间与炭灰夜间语义色板、设备级外观持久化（跟随系统 / 浅色 / 深色 + 无衬线 / 衬线阅读字面）、全局命令面板，以及简体中文、繁体中文、English、日本語、한국어 五种界面语言；设置分为常规、AI 服务、智能学习、存储与编辑器、关于五类，统一宽窄屏与命令面板入口，支持本机 PDF 提取缓存清理与全流程草稿保护。

## 核心架构

```mermaid
flowchart TB
    subgraph UI["Compose Multiplatform Material Design 3 UI (Kotlin / Skiko)"]
        direction LR
        U1["今日计划 & 首页工作台"]
        U2["盐池采集 & 多画布 / 文档 / 资料夹"]
        U3["PDF 阅读批注 · 反查 · Salt Atlas"]
        U4["Salt Exam · 错题本 · 空白回忆 · FSRS"]
        U5["回收站 · 版本历史 · 加密备份/恢复"]
        U6["设置中心 & 供应商模型目录"]
    end

    subgraph PLAT["平台适配层"]
        direction LR
        AND["Android 平台层 (:app:androidApp)\n运动预测湿墨 · PdfRenderer · SAF 备份\nCameraX · Glance · 系统分享 · Keystore"]
        DESK["Desktop 平台层 (:app:composeApp)\n键鼠模拟压感 · Apache PDFBox\nDPAPI / Keychain / libsecret"]
    end

    BRIDGE["UniFFI 0.28+ 跨语言桥接 (:app:nativeBridge / salt-ffi)\nSaltEngine + 独立 VaultRecoveryService · 流式回调 · 凭据注入"]

    subgraph CORE["Shared Rust Core (rust/crates/*)"]
        direction LR
        C1["salt-types\n共享模型 · 计划/测验/恢复 · 隐私守卫"]
        C2["salt-crdt\nLoro CRDT · WAL/锁 · 事务提交 · 回收站"]
        C3["salt-canvas\nrstar R-Tree · 1€ 滤波 · 有界 WebP 切片"]
        C4["salt-workflow\nlopdf 阅读/提取 · 工作流 · Exam/回忆/历史库"]
        C5["salt-intel\nFTS5 · 排程器 · 错题 · 反查 · Atlas · FSRS 7"]
        C6["salt-router\n多协议流式/嵌入/模型发现/回忆与测验 AI"]
        C7["salt-sync\nWebDAV 兼容预检 · QUIC mTLS SLTV2"]
        C8["salt-backup\n纯 Rust age + ZIP64 加密流式备份"]
    end

    UI --> PLAT
    PLAT --> BRIDGE
    BRIDGE --> CORE
```

完整模块拓扑、CRDT 容器 Schema、SQLite 表结构、工作流节点契约、协议与安全不变量请参阅 [系统架构参考文档](docs/ARCHITECTURE.md)。

## 快速构建与验证

### 1. Rust 核心单元、工作流与混沌测试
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
./gradlew :app:nativeBridge:buildRustAndroidArm64 :app:androidApp:assembleDebug :app:androidApp:assembleRelease
# 真机已通过 ADB 连接时：
./gradlew :app:nativeBridge:buildRustAndroidArm64 :app:androidApp:installDebug
```

> 请通过环境变量（`ANDROID_HOME`、`ANDROID_NDK_HOME`）或未纳入版本控制的 `local.properties` 指定本地 Android SDK 与 NDK（已验证 NDK `27.2.12479018`）。Release APK 受精确字节门禁 `<= 36,700,160` 字节（35 MiB）约束；配置 `SALTNOTE_KEYSTORE_PATH` / `SALTNOTE_KEYSTORE_PASSWORD` / `SALTNOTE_KEY_ALIAS` / `SALTNOTE_KEY_PASSWORD` 环境变量即可启用 Release 签名。

### 5. 运行真实使用流程与回归测试

```bash
./gradlew :app:nativeBridge:desktopTest :app:composeApp:desktopTest
./gradlew :app:nativeBridge:buildRustAndroidArm64 :app:androidApp:connectedSmokeAndroidTest
```

桌面测试通过临时资料库覆盖首次启动、Demo 体验库、快速采集、文档切换、搜索、画布、FSRS 复习、v0.5a 学习闭环、v0.7b PDF 工作流、v0.7.1-beta 设置与模型发现、v0.8-beta PDF 阅读批注/反查/Salt Atlas/空白回忆、v1.0.0-rc.1 学习目标与排程、Salt Exam 闭卷与复盘、错题重做、删页刷盘保护、回收站与版本历史、加密 `.saltbackup` 备份与冷重启恢复、五语完整性反射校验与 300 页 PDFBox 基准，以及 v1.0.1-RC 的学习目标隐私与范围往返、外观解析与持久化、窗口断点与 652dp 分栏策略、切主题保草稿、复习评分边界与 PDF 360dp 翻页组回归（**111** Compose + **18** Bridge + **4** review-regression）。Android 烟测需要支持 `arm64-v8a` 的设备或模拟器，测试包使用独立应用 ID `com.saltnote.alpha.smoke`，覆盖系统分享文本、链接和照片。

以下命令运行审查发现的缺陷回归用例（对应缺陷均已修复，Rust 侧 `review_regression_*` 已纳入默认 `cargo test --workspace`，不再忽略）：

```bash
./gradlew :app:composeApp:desktopTest -PsaltnoteReviewRegressions
cd rust
cargo test --workspace --locked --no-fail-fast review_regression_
```

## 文档导航

- [变更日志（CHANGELOG）](CHANGELOG.md) —— 基于提交历史维护的各版本更新记录
- [系统架构参考文档（v1.0.1-RC）](docs/ARCHITECTURE.md) —— 模块拓扑、Loro CRDT + SQLite + `salt-backup` 存储、学习计划/Salt Exam/错题/回收站/版本历史架构、v4 UI/窗口策略架构、BYOK 路由、UniFFI 桥接、隐私边界、双引擎同步与排障速查
- [v1.0.1-RC 发布说明](docs/RELEASE_NOTES_v1.0.1-RC.md) —— 双端 UI/UX 全面重构、Windows 备份可靠性修复与构建验证摘要
- [v1.0.1-RC 桌面端与移动端 UI 重构方案](docs/UI_REFACTOR_PLAN.md) —— A–G 批次设计决策、色板/字阶/断点规范与验收记录
- [v1.0.0-rc.1 发布说明](docs/RELEASE_NOTES_v1.0.0-rc.1.md) —— 首个候选版新特性、升级指引与验证说明
- [v0.9 → v1.0-RC 实现方案与验收记录](docs/saltnote_v1.0-RC.md) —— 候选版数据保护、学习计划、Salt Exam、回收站、历史版本与发布门禁完整规格与验收结果
- [v0.8-beta PDF 阅读与批注、Salt Atlas、资料反查与空白画布回忆发布说明](docs/saltnote_v0.8-beta.md)
- [v0.7.1-beta 设置页交互改进与供应商模型发现](docs/saltnote_v0.7.1-beta.md)
- [v0.7b PDF 资料工作流实现方案与发布说明](docs/saltnote_v0.7-beta.md)
- [Design Language 2.0 设计系统参考文档](docs/DESIGN_SYSTEM_V2.md)
- [v0.5b 资料夹、文档编辑与设置发布说明](docs/saltnote_v0.5-beta.md)
- [v0.5a AI Native Learning 发布说明](docs/saltnote_v0.5-alpha.md)
- [v0.2-alpha 盐池采集与碎片化 FSRS 设计文档](docs/saltnote_v0.2-alpha.md)
- [v0.1-alpha MVP 开发规范](docs/saltnote-alpha-v0.1-mvp.md)

## 开源协议

本项目采用 [Apache License 2.0](LICENSE)。
