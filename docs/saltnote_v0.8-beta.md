# SaltNote v0.8-beta｜PDF 阅读与批注、Salt Atlas、资料反向引用和空白画布主动回忆

**状态**　已实现并验证（`v0.8-beta` / `0.8.0-beta`，Android `versionCode = 9`）。基于 `master` 的 `v0.7.1-beta` 完成全部 M1–M7 交付与回归、基准及打包验证。本文中的「页面」指 SaltNote 笔记页，「第 N 页」指 PDF 物理页。

**版本目标**　让用户打开一份教材，就能回答三个问题——我在这里记过什么、哪些内容该复习、合上书还能写出什么。四项功能共用一套原文定位和跳转机制。阅读、批注、反查、Atlas 统计、闭卷书写、自评和手动制卡全程可离线使用。AI 只在用户选择生成资料或请求回忆对照时介入。

[阅读器交互](#3-阅读器的入口布局与返回) · [批注与定位](#4-pdf-阅读与批注的实现) · [反向引用](#5-资料反向引用) · [Salt Atlas](#6-salt-atlas-学习地图) · [空白回忆](#7-空白画布主动回忆-salt-recall) · [代码与接口](#9-工程拆分与接口约定) · [开发与验收](#10-开发顺序与验收)

## 1. 先跑通一段真实学习过程

以《计算机网络》第 126–128 页为例。第 126 页有一张流程图，第 127 页有公式，第 128 页是扫描图。

1. 从资料夹点「阅读」，跳到第 126 页，在流程图上圈出发送窗口，写下「确认丢失后怎么办？」，再从第 127 页正文面板选中一段话，保存高亮，生成一条带出处的笔记。第 128 页也可以用笔批注。
2. 回到第 126 页，点「本页相关」，看到以前生成的卡片、刚写的批注和其他页面中引用这里的笔记。进入某条笔记后返回，仍停在刚才的图和缩放位置。
3. 打开「学习地图 · Salt Atlas」，发现第 126 页关联两张到期卡，其中一张反复遗忘。点「复习这几页」只练关联的到期卡。未制卡的第 128 页显示「未评估」。
4. 选第 126–128 页开始「空白回忆」，在空白画布复现流程图。交卷后对照原文，自评遗漏，也可请求视觉模型协助比对。勾选一个遗漏点，修改并确认制成一张卡。以后从该卡回到原图，从该页也能找到本次回忆。

```mermaid
flowchart LR
    A["资料夹 / 笔记链接 / 复习卡"] --> B["阅读器 · 定位到页或区域"]
    B --> C["批注、摘录、制卡"]
    B --> D["本页相关 · 反向引用"]
    C --> E["出处与学习记录"]
    E --> D
    E --> F["Salt Atlas"]
    F --> G["按页复习到期卡"]
    G -->|"用户评级"| F
    B --> H["空白回忆"]
    F --> H
    H --> I["自评 / 可选 AI 对照"]
    I -->|"审核保存"| E
    D -->|"精确返回"| B
```

| 交付范围 | v0.8-beta 验收内容 | 后续扩展 |
| --- | --- | --- |
| 阅读与批注 | 应用内分页阅读、跳页、缩放、续读、书签、文本查找、段落高亮、区域框选、便签、手写和擦除 | 双页连续排版、可编辑 PDF 文件批注导出、自动 OCR、逐字选区 |
| 资料反向引用 | 全资料及单页反查，笔记、卡片、批注、已保存回忆双向跳转，多出处选择，旧数据重建 | 任意网页和跨资料库引用、自动迁移改版教材的出处 |
| Salt Atlas | 按物理页及自定义页段显示关联卡片、到期、难点、预计回忆率，定向复习与回忆 | 自动识别目录、知识点依赖图、备考计划 |
| 空白回忆 Salt Recall | 单份 PDF 的选页闭卷手写或键入、草稿恢复、交卷对照、可选 AI、审核制卡、历史回看 | 跨资料考试、多人评分、自动调整学习计划 |

**明确边界。** 沿用 [v0.7-beta 工作流](saltnote_v0.7-beta.md) 和 [v0.7.1-beta 供应商管理](saltnote_v0.7.1-beta.md)。阅读器可以预填页码启动已有生成流程。现有图校验固定为来源、提取和草稿三个节点，此版无需改动节点协议。空白回忆有独立的交卷和审核状态。[图校验](../rust/crates/salt-workflow/src/definition.rs#L318)

## 2. 现有代码能复用什么

| 当前实现与限制 | 本版改造位置 |
| --- | --- |
| [资料夹](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/PageMaterialsView.kt#L270) 有生成和恢复入口。[普通链接](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/SaltAppState.kt#L2047) 走外部打开，带 `ref` 的链接走引用预览。 | PDF 默认应用内打开，保留「用其他应用打开」。无引用也能阅读。两个资料列表、命令和 Markdown 使用同一个打开入口。 |
| [预览状态](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/PdfSourcePreviewState.kt#L98) 管理临时文件、引用和草稿，[预览组件](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/PdfSourcePreviewDialog.kt#L91) 分开显示位图与文本。 | 提取公用视口和页面加载器。保留工作流审核内嵌预览，阅读会话取得独立文件生命周期和可写权限。 |
| [逐页提取](../rust/crates/salt-workflow/src/lib.rs#L822) 会选活动工作流快照，并在读缓存前读取 PDF 校验哈希。[文本行](../rust/crates/salt-workflow/src/pdf.rs#L509) 用估算宽度排版，[段落](../rust/crates/salt-types/src/workflow.rs#L46) 只有标识、文本和字符偏移。 | 阅读会话固定文件版本，按需解码，避免翻一页重读整本书。段落定位与用户手绘区域分开保存。 |
| [工作流提交](../rust/crates/salt-crdt/src/workflow.rs#L18) 已有出处、卡片关联、笔记链接和回执。[页面快照](../rust/crates/salt-crdt/src/lib.rs#L2864) 已读出它们。 | 沿用 `MaterialSourceRef` 和 `salt-material://`。在页面增加可选的定位信息、批注和回忆记录。反查从当前内容派生，删除链接后即消失。 |
| [智能索引](../rust/crates/salt-intel/src/lib.rs#L134) 可重建，已有 [FSRS 计算](../rust/crates/salt-intel/src/lib.rs#L1728) 和[按页面、标签复习](../rust/crates/salt-intel/src/lib.rs#L923)。这里的页面指笔记页。 | 在 `salt-intel` 增加资料引用索引和 Atlas 聚合。新增按资料版本、物理页集合过滤的复习入口。 |
| [双模画布](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/DualCanvasView.kt#L325) 有干墨、湿墨两层。[现有落笔接口](../rust/crates/salt-ffi/src/lib.rs#L928) 会直接把笔画写进普通画布。 | 抽出独立的笔迹输入和显示组件。PDF 写入批注，回忆写入本机草稿，原笔记画布保留原持久化路径。 |
| [SaltEngine](../rust/crates/salt-ffi/src/lib.rs#L554) 已持有 Vault、工作流、索引和模型路由。[桥接层](../app/nativeBridge/src/commonMain/kotlin/com/saltnote/bridge/SaltClient.kt#L92) 已有 JSON DTO、进度回调和二进制笔迹。 | 在 `salt-ffi` 组合服务，`salt-workflow` 和 `salt-intel` 继续各自依赖 `salt-crdt`。业务逻辑放 Rust，Kotlin 负责平台渲染、输入、路由和显示。 |

## 3. 阅读器的入口、布局与返回

### 3.1 使用场景

| 入口 | 打开方式 | 返回位置 |
| --- | --- | --- |
| 页面资料夹、侧栏全部资料、普通 PDF 链接 | 打开完整阅读器，优先续读同版上次位置，首次从第 1 页开始 | 原列表筛选、滚动位置或编辑光标 |
| 带 `?ref=` 的笔记链接或复习卡 | 先快速查看指定出处，可展开为完整阅读器。存在多个出处时保留列表，优先打开本次复习范围中的出处 | 原子文档或原复习卡，保留揭晓状态，查看原文不会提交评级 |
| 生成资料的审核界面 | 继续用 `draftPreview` 只读查看该运行快照 | 当前草稿、勾选与修订号 |
| 阅读器内「生成学习资料」 | 传入同一资料和选定页段，打开现有工作流配置。先检查未完成运行，让用户选择继续或新建 | 成功后更新当前页反查和 Atlas，取消时保留阅读位置 |
| Atlas / 已保存回忆 | 转到指定版本和物理页，若有区域则定位到区域 | 原筛选、页段、回忆或历史记录 |

由 `SaltAppState` 持有一个随 Vault 绑定的 `MaterialStudyState`，组合 `PdfReaderState`、`MaterialLinksState`、`AtlasState` 和 `RecallState`。在 [SaltNoteApp 的 PDF 挂载处](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/SaltNoteApp.kt#L728) 使用一个工作区宿主切换阅读、地图和回忆，复用既有审核入口。避免嵌套三个全屏对话框或把学习状态塞进全局导航标签。

`StudyReturnTarget` 只存标识和视口，包含资料版本、页码、缩放、归一化中心点、面板、目标 `page_id/doc_id/card_id` 和请求序号。显式定位优先于续读。快速查出处不覆盖续读位置。返回时逐项校验目标是否还在，失效就留在原列表并提示。反查跳进笔记前，先确认编辑器待保存正文写入成功，[当前刷新逻辑](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/SaltAppState.kt#L1108) 要补成功或失败返回值，写入失败保留待保存内容并停止跳转。

### 3.2 界面草图

```text
‹  计算机网络.pdf           第 126 / 368 页       查找    书签    学习地图
┌──────────┬──────────────────────────┬─────────────────────┐
│ 页码/书签 │          PDF 原页          │ 本页相关   5          │
│ 124      │                            │ 笔记 · 滑动窗口        │
│ 125   ☆  │     ┌── 发送窗口 ──┐       │ 闪卡 · 2 张到期        │
│ 126   ●  │     └──────────────┘       │ 批注 · 确认丢失？      │
│ 127   ●  │             手写区域        │ 回忆 · 上次漏掉超时    │
│ 128      │                            │ [复习本页] [空白回忆]  │
└──────────┴──────────────────────────┴─────────────────────┘
             浏览    笔    框选    便签    橡皮    撤销    正文
```

- 依照[现有三档宽度](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/SaltAppState.kt#L133)，≥960 dp 优先并排，页码栏可折叠。600–959 dp 只展开一侧。<600 dp 全屏单页，页码、正文、批注、相关内容共用一个可切换的底部面板。地图用整屏，回忆交卷后用「作答／原文／对照」切换。同一会话跨旋转或缩放保持草稿与当前位置。
- 浏览模式支持左右翻页、双指缩放与平移。放大后单指优先移动视口，到边缘再翻页。笔模式按触控笔偏好区分书写与平移，落笔时锁定手势，切页前完成当前笔画。桌面支持方向键、Page Up/Down、Ctrl/Cmd+F、Ctrl/Cmd+Z 和 Esc，输入框聚焦时保留编辑快捷键。
- 返回键先关工具弹层，再关侧栏，再退出当前子任务。交卷前返回提供「继续作答／保存草稿退出／放弃」。沿用[当前设计系统](DESIGN_SYSTEM_V2.md)与五语文案，地图状态同时显示文字和图形。触控目标至少 48 dp，页码、工具选中状态和批注列表可读屏访问。

## 4. PDF 阅读与批注的实现

### 4.1 一次打开，固定一份文件

新增 `salt-workflow/src/reader.rs` 和 `salt-ffi/src/reader.rs`。每次打开返回 `ReaderSession { session_id, owner_page_id, material_id, source_hash, page_count, render_path, capabilities }`。`session_id` 只对创建它的 `SaltEngine` 有效。`render_path` 只在本机提供给渲染器，不能来自 Markdown 链接，也不进入同步、日志或 AI 请求。

1. 通过 `find_material_view` 确认资料有效且为 PDF。Vault 附件走 `asset_abs_path_checked`，校验实际 SHA-256 和资产哈希。本机链接沿用 [Android 文件暂存](../app/composeApp/src/androidMain/kotlin/com/saltnote/ui/platform/AndroidPlatformHooks.kt#L299)，桌面读取已绑定路径。对可变文件，在一次限量流式复制中算哈希并生成只读快照。Android 暂存文件交接所有权或复制成功后释放，不能在异步打开前删除。只接受与绑定对应的受控暂存输入。
2. 阅读快照放在 `.saltnote/local/reader_snapshots/`，与[工作流缓存回收目录](../rust/crates/salt-workflow/src/store.rs#L463)分开。阅读器按会话持有，最后一个使用者关闭后释放，进程异常退出后清除孤儿文件。引用预览升级到阅读器时校验预期哈希，不能直接借用可能被提交或丢弃的工作流快照。
3. 单文件沿用 100 MiB 上限。页面位图沿用 [Android PdfRenderer](../app/composeApp/src/androidMain/kotlin/com/saltnote/ui/platform/AndroidPlatformHooks.kt#L441) 和[桌面 PDFBox](../app/composeApp/src/desktopMain/kotlin/com/saltnote/ui/platform/DesktopPlatformHooks.kt#L200)。按会话复用打开的渲染器，串行读页，先当前页再预取上下各一页。初版单张最多 200 万像素，缓存按实际字节计，建议手机 24 MiB、桌面 64 MiB，超限逐出远页。缩略图按可见范围加载并计入同一预算。缩放时先变换位图，手势结束再按目标宽度重绘。
4. 页文本复用 `pdf_page_cache(pdf_sha256, extractor_version, page_index)`。先查缓存，未命中时延迟打开本次会话的 `PdfDocument`，限制并发和驻留数量，避免逐页读取整个文件。正文搜索优先当前页，再按物理顺序分批扫全书，显示已检索页数和不可提取页，支持取消、继续和结果定位。每批沿用[提取预算](../rust/crates/salt-workflow/src/pdf.rs#L21)的 60 页、24 MiB 解压、2 MiB 文本上限，达到预算后续批从未完成页开始，单页仍超限则标记跳过。搜索不触发向量索引或模型调用。批次结束按[缓存容量](../rust/crates/salt-workflow/src/store.rs#L18)回收。
5. 每次切页或变更缩放递增 `render_generation`。位图、段落和批注结果校验客户端、会话、版本、页码与请求代数。关闭先取消并等待文件使用者退出，再关句柄和释放快照。切库、重绑和导入新版本时共用会话清理逻辑。退后台优先刷写输入、释放预取位图，保留恢复位置。阅读位置、缩放、书签和页段名存入 `workflow.sqlite` 的独立本机表，按 `(material_id, source_hash)` 隔离。

**异常状态。** 缺本机文件提供重新绑定，附件尚未同步显示等待下载。旧引用即使缺文件也能看已存摘录。文件哈希改变时，明确区分「查看新版」与「重新绑定原版」。新版本使用独立阅读位置和统计，旧批注不套用到同一页码。同一文件两次导入允许共享提取缓存，按资料 ID 分开批注与统计。无文字层或单页解码失败时仍可浏览、框选、手写和人工对照。加密、损坏、超限、无权限分别提示。渲染与提取页数不一致时暂停有歧义的定位和写入。

**本机链接的版本复核。** Android 每次需要复核当前源文件时由平台重新打开已绑定 URI，流式读取并计算哈希，或重新暂存后交 Rust 计算。复核当前源时不能再次拿阅读快照做比较。大文件读取先在页面写锁外完成，写锁内再比对绑定标识、资料元数据及操作捕获的版本。失去授权时保留草稿并提供重新授权入口。桌面使用同样的版本规则。

### 4.2 文本和视觉定位共用三种锚点

所有定位的基础键为 `(owner_page_id, material_id, source_hash, page_index)`。`owner_page_id` 是资料所属的笔记页，映射到现有 `MaterialSourceRef.page_id`。物理页内部从 0 起算，界面、页段输入和笔记标签从 1 起算。`ref_id` 是可长期分享于同一 Vault 的出处 ID。一次打开所用的 `session_id` 永远不能写入引用。

| 锚点 | 创建和显示 | 保存与降级 |
| --- | --- | --- |
| `paragraph` | 在「正文」中点选段落高亮，可追加便签、摘录和制卡。点击已有出处滚到对应段落。 | 保留 `paragraph_id`、最多 360 个 Unicode 标量的摘录，新增提取器版本和规范化全文哈希。旧引用用原段落 ID 与摘录核对。找不到唯一匹配时只定位物理页并列出旧摘录。 |
| `region` | 在原页拖出矩形，显示半透明框及可选便签。适用于公式、图片和扫描页。 | 记录旋转后可见页面内的归一化 `[x0,y0,x1,y1]`、页面几何和坐标版本。重新打开时缩放到框。无法对齐时保留页码和说明并隐藏错位叠层。 |
| `page` | 在当前页加便签，或从回忆中引用整页。 | 保留物理页和可选人工描述，未提取文字时不生成虚构段落。 |

**兼容旧引用。** 继续写 [MaterialSourceRef](../rust/crates/salt-types/src/workflow.rs#L70) 与 `[p.126](salt-material://<id>?ref=<ref_id>)`。新建 `material_anchor_details[ref_id]` 存 `schema_version, kind, extractor_version?, paragraph_hash?, rect?, geometry?`。老记录没有详情时按原段落解析。新页级和区域引用的 `paragraph_id` 为空串，旧客户端可退到物理页。新解析器按 `kind` 处理空值，缺详情时仅回到页。详情、出处、所属资料和哈希必须匹配。正文字符偏移使用 Unicode 标量，映射到 Compose 的 UTF-16 选区时显式转换，覆盖中日韩文字、表情及换行。

**视觉坐标。** 现有 [PDF 文本宽度估算](../rust/crates/salt-workflow/src/pdf.rs#L587) 不能保证逐字边框准确。首版在正文面板做段落高亮，原页显示用户绘制的框、便签、笔迹及本页高亮数量。后续精确行框作为可选几何扩展，不回写或猜测旧引用坐标。

- 定义 `PageTransform`，按有效 CropBox、旋转角和页面比例建立一个左上角为原点、Y 向下、长边 1600 逻辑单位的可见页平面。平台返回的是已定向位图，视口只再做一次等比缩放、居中和平移。矩形存归一化值。笔迹在这个逻辑平面内用现有 `DeltaStroke` 压缩。长边 1600 兼容[当前 16 倍量化与 i16 差分](../rust/crates/salt-canvas/src/lib.rs#L179)，不把 0–1 归一化小数直接压缩。
- 屏幕像素 `s = origin + scale × p`，命中与落笔取逆变换。`origin` 包括留白和平移。`PlatformInkSurface` 回调已给出世界坐标，传入相同的 `pan/zoom`，避免二次反变换。线宽也用页面单位。忽略初始落在留白的笔迹，越界线段裁到边缘。保存几何版本和宽高比，跨设备用 0°、90°、180°、270° 及非零裁切样本实测。
- 共用 [PlatformInkSurface](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/platform/PlatformHooks.kt#L199)、[笔迹压缩与重建](../rust/crates/salt-canvas/src/lib.rs#L135) 和干墨绘制逻辑。提取 `StudyInkSurface`，通过回调选择 PDF、回忆或普通画布的写入目标。批注按页加载笔迹并在本页做橡皮命中，擦除以整笔为单位。

### 4.3 持久化、并发和从批注生成内容

新增 `salt-crdt/src/reading.rs`，所有正式写入落在资料所属页面的 Loro 文档中。PDF 原件保持字节不变。

| 页面容器 | 粒度及用途 |
| --- | --- |
| `material_source_refs`、`material_anchor_details` | 原有出处与新增详情。新出处由 Rust 根据已验证的会话或已存在出处创建。锚点内容不可变。 |
| `pdf_annotations[annotation_id]` | 每条批注使用独立可合并子 map，含 `ref_id, kind, color, created_at, updated_at, deleted`，便签正文用独立 `LoroText` 增量更新。 |
| `pdf_ink[material_id][source_hash][page_index][stroke_id]` | 每笔独立保存压缩笔迹与几何版本，删除用独立墓碑。按页读取，不向 `PageSnapshotDto` 填入整本教材的笔迹。手写直接由页关联，引用某片手写区域时建立 `region` 出处。 |
| `card_source_refs`、`study_receipts[operation_id]` | 复用卡片到出处列表。新回执记录提交内容指纹及创建的文档、卡片和回忆 ID，沿用旧工作流回执的幂等语义。 |
| `recall_records[attempt_id]`、`recall_ink[attempt_id]` | 分开保存已确认的回忆记录与笔迹，记录包含范围、题目、键入作答、产物 ID、已采纳结论和时间。未交卷作答只在本机。 |

**写入约定。** 落笔结束后按页排队，在短时间内合批写入，工具栏显示「保存中／已保存／重试」。新增操作使用稳定 ID，重试同一笔不会多写。橡皮和删除只置墓碑，编辑不清除墓碑。撤销新增写墓碑，撤销删除以新 ID 复制，避免远端旧修改复活。删除批注保留已被笔记或卡片引用的出处。删除资料前提示关联数，保留已入库笔记、卡片与摘录，重绑相同文件时无需改动引用。

**摘录与制卡。** 选中段落、区域或便签后，可「复制引用」「保存为摘录」「制作闪卡」。复制前先持久化出处，复制的 Markdown 只含标签和链接。摘录首版创建来源页面的新子文档，手动卡片显示可编辑正反面与出处。批量生成走现有审核流程。避免自动改写编辑器中有未保存修改的子文档。

**一致性。** 每次操作检查资料仍有效、所属页未删除、隐私与绑定未变，手写归属打开时的快照。重新激活或重绑后重新验证版本，转笔记、制卡、交卷保存前复核当前文件哈希。发现文件变化保留原版草稿，允许找回原版再提交。用 [commit_page_edit](../rust/crates/salt-crdt/src/lib.rs#L1952) 在一次 WAL 提交内写业务产物与回执。保存失败不清空待写队列，返回、切库前等待写入或明确放弃。仅索引失败时展示「已保存，索引待刷新」。新增容器纳入[规范化页面哈希](../rust/crates/salt-crdt/src/lib.rs#L2936)，含墓碑、按 ID 排序，空字段跳过。验证旧客户端往返同步后新数据仍在。

## 5. 资料反向引用

### 5.1 用户从原文能找到什么

「本页相关」默认展示当前物理页的批注、引用该页的子文档、活跃闪卡和已保存回忆。点选特定段落或区域可进一步筛选，提供「整份资料」切换。单个对象在同一分组只显示一行，展开可见所有引用位置。手写以本页笔迹层为一项，可定位和隐藏，避免每一笔都占一行。

| 对象 | 关联依据 | 点击行为 |
| --- | --- | --- |
| 笔记 | 以当前未删除子文档内实际存在的 Markdown 链接为准，包括其他笔记页手工插入的链接。 | [openPage(targetDocId)](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/SaltAppState.kt#L1161) 打开正确文档，再按引用和出现序号定位文本。编辑后找不到就重新查询。 |
| 闪卡 | 当前未归档的卡片 + `card_source_refs` 中的全部有效出处。 | 先开卡片详情，用户可选择复习或查看全部出处。仅打开卡片不会写复习日志。 |
| 批注和手写 | 可见批注的 `ref_id`、对应版本的笔迹页。 | 回到画面，突出段落、框或便签，提供编辑和删除。 |
| 回忆 | 已确认记录中的页段和具体证据引用。 | 打开该次作答及采纳的对照结论，可从相同范围重新回忆。 |

**整份资料的引用**包含 `salt-material://<id>` 普通链接。此类链接没有页码和版本，单列「仅引用资料」，同样适用于 Word、PPT 等已有附件。`?ref=` 必须与真实资料 ID 和出处配对才进入页级统计。失效引用显示修复入口，不按标题、文件名或相同页码猜测。工作流回执只用于防重复和恢复，不能用来判断当前还有哪些文档引用原文。

### 5.2 索引结构与刷新

在 `salt-intel/src/material_links.rs` 新增可重建的表。以下为逻辑字段，实际迁移通过本机 `index.sqlite` 建表与版本检查完成。

```text
material_targets(material_id, owner_page_id, kind, asset_hash?)
material_anchors(material_id, ref_id, owner_page_id, source_hash, page_index, paragraph_id?, kind)
material_mentions(from_page_id, object_kind, object_id, occurrence, material_id, ref_id?, text_offset?)
material_page_items(from_page_id, object_kind, object_id, material_id, source_hash, page_index)
```

- `targets` 表示存活的资料，`anchors` 按 `(material_id, ref_id)` 唯一。文档与卡片写 `mentions`，每个出现位置独立，唯一键包含来源页、对象类型、对象 ID 和出现序号。批注也可经 `ref_id` 走此表。笔迹页和回忆覆盖范围写 `page_items`，按对象和页去重。按资料、版本、物理页以及 `from_page_id` 建索引。通过连接查询解析跨页面引用，允许引用方先于被引用资料同步到达。
- 从 `PageSnapshot.documents` 按 `doc_id` 遍历，避免主文档再经 `body_markdown` 重复解析。复用 [salt-types 已使用的 pulldown-cmark](../rust/crates/salt-types/src/workflow.rs#L318)，仅接受支持的行内链接，忽略代码块、行内代码、图片、伪协议及非法参数。与 [Kotlin 链接解析](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/MarkdownRenderer.kt#L1162) 共用测试样本，保留百分号编码和大小写，禁止多重解码。Rust 字节偏移只供内部计算，返回 Unicode 标量位置，Kotlin 跳转前核对最新内容。
- 启动时扩展 `rebuild_from_vault`，在同一事务清理并重建上述表。抽取轻量 `PageStudyProjection` 携带所需 ID、文档、引用和笔迹页摘要，避开读取全部 PDF 笔迹。`PageUpdated` 重建该页拥有的资料、出处和文档链接，`CardsUpdated` 刷新该页卡片关联与 FSRS，新增 `MaterialStudyUpdated` 合并通知批注和回忆摘要变化。远端[增量导入](../rust/crates/salt-crdt/src/lib.rs#L3386)也刷新投影。删除按来源页及所有者删派生行，保留其他页面仍存在的链接以便提示失效。
- 沿用[监听与丢事件重建](../rust/crates/salt-intel/src/lib.rs#L178)，在 `refresh_lock` 下读最新投影再替换，避免旧任务覆盖新状态。提交后可立即刷新并返回索引状态。后台失败标记待重建，重试只处理索引。应用收到本地提交结果、同步修订变化、恢复前台时令当前反查与地图失效。查询分页返回，列表只按需取短摘要。
- 反查索引只存 ID、类型与定位，不复制原文到全文检索或向量库。读取前检查来源和目标依旧存活并复核当前私密状态。公开资料页默认隐藏私密笔记的标题、内容和计数，私密上下文可在本机显式查看。反查结果不自动加入模型上下文。跨页链接本身不把私密原文复制到目标页。

**两处需要同步修改的旧逻辑。** 当前[复习会话构造](../rust/crates/salt-intel/src/lib.rs#L976)和[卡片详情](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/SaltAppState.kt#L2074)默认只取首个出处。保留旧摘要字段用于快速显示，展开后调用 `getCardMaterialSources` 呈现全部出处，长列表按需加载。同时在[难点卡拆分](../rust/crates/salt-crdt/src/lib.rs#L1878)的同次提交里将原卡出处复制给子卡，原卡归档后退出统计，历史日志仍归原卡。旧拆卡记录缺少可信关系时允许手动补关联。

## 6. Salt Atlas 学习地图

### 6.1 如何展示

阅读器顶部显示「学习地图」。整份资料展示物理页网格、页段列表和「优先回顾」清单。用户可把第 120–145 页命名为「可靠传输」，没有目录时也能使用。页段只是本机筛选条件，允许重叠。页格显示状态文字、到期角标及批注图标，点开可读「为什么建议复习」和相关卡片，再选择查看原文、复习到期卡或空白回忆。

**展示示例**　全书 368 页，其中 46 页有关联卡，28 页已有复习记录。选中第 126 页可见「3 张关联卡，2 张到期，1 张反复遗忘。已复习的 2 张卡预计回忆率 72%」。未练过的卡单列。批注和回忆次数展示学习活动，不能证明用户已经掌握整页。

### 6.2 统计口径

在 `salt-intel/src/atlas.rs` 实现纯聚合，输入为版本范围、有效出处、卡片状态和统一的 `as_of_utc_ms`。查询只连接该资料下的卡片和 `fsrs_card_state`，UI 一次取整书摘要及可见页段，详情按需获取。计数、解释和复习候选共用同一过滤函数。

| 指标 | 口径 |
| --- | --- |
| 关联覆盖 | 含至少一张活跃关联卡的不同物理页数 / 当前版总页数。只阅读、批注或仅被笔记引用的页不计入。 |
| 已评估覆盖 | 含至少一张 `last_review_utc != null` 关联卡的不同物理页数 / 总页数。缺文件且总页数未知时隐藏分母。 |
| 到期 | `archived = 0 && due_at_utc <= as_of`，与[现有队列](../rust/crates/salt-intel/src/lib.rs#L777)一致，含到期新卡，另标「未首练」。 |
| 难点 | 复用 [is_leech_card](../rust/crates/salt-intel/src/lib.rs#L1099)，即 `lapses >= 2` 或 `reps >= 3 && difficulty >= 7.8`。 |
| 预计回忆率 | 只对有有效复习记录和有效稳定性的关联卡调用 [compute_retrievability](../rust/crates/salt-intel/src/lib.rs#L1845)，按不同卡片等权平均，显示样本数。无样本显示「未评估」。缺失或异常状态标记为待刷新。 |
| 页段和全书 | 每个物理页按 `card_id` 去重，跨页卡可出现在多页。页段、全书和复习队列分别重新取卡片并集，不能相加各页计数或平均各页百分比。 |

**状态优先级。** 待同步或数据不全单独显示。对完整数据，若无复习记录显示「未评估」，有新卡可附「待首练」。否则依次判断「重点回顾」（有难点或某张已练卡预计回忆率低于 70%）、「待复习」（有到期卡）、「近期稳定」（所有已练卡预计回忆率 ≥90% 且无未练卡）和「学习中」。70% 与 90% 用作本版显示阈值，参考[现有学习统计](../rust/crates/salt-intel/src/lib.rs#L854)，不改变排程。页格点击后说明命中原因。回忆自评分与 AI 建议单列，不能直接改变 FSRS。

**固定测试样本。** 用 4 页 PDF 和固定时间，卡 A 同时引用第 1、2 页且在第 1 页重复引用，已练、到期、预计回忆率 60%。卡 B 引用第 2 页，已练、未到期、预计回忆率 90%。卡 C 仅引第 3 页，未首练且已到期。第 4 页只有批注。另加一张归档卡和一张旧版卡。

| 查询 | 预期 |
| --- | --- |
| 第 1 页 | 1 张关联卡，1 张到期，60%，重点回顾 |
| 第 2 页 | 2 张关联卡，1 张到期，75%，重点回顾，说明 A 有风险 |
| 第 3、4 页 | 都未评估，第 3 页另示 1 张待首练，第 4 页仅有批注 |
| 全书 | 3/4 页有关联卡，2/4 页已评估，3 张不同卡，2 张到期，已练卡均值 75% |
| 仅第 1–2 页复习 | 只出现 A 一次，优先显示范围内的出处，其他资料和归档卡不进入队列 |

**冷启动。** 首次打开没有卡片的 PDF，显示页码、已有批注和「尚未评估」。提供「选页回忆」「手动制卡」与「生成学习资料」，先让用户完成一次有效练习。有本机链接但没有可校验文件时，按已知哈希展示历史记录，禁止混合多个版本的卡片计算一张地图。

### 6.3 从地图到复习

将 `build_focused_micro_review_plan` 的过滤逻辑提取为内部 `ReviewScope`，保留现有普通、页面和标签入口，新增 `Material { material_id, source_hash, page_ranges }`。先筛选相关到期卡并去重，再交给既有时间预算、精力、难点排序与补足逻辑。候选只有两张就只给两张。没有到期卡时提供「查看难点」和「空白回忆」。用户在已有复习中查看原文时不自动启动新会话。

Kotlin 通过 [buildReviewSession](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/SaltAppState.kt#L4020) 进入现有复习页。用户主动评级仍走 [submit_card_review](../rust/crates/salt-ffi/src/lib.rs#L1875)。返回地图、重新进入应用、同步后重新查询，长时间停留时在下次到期或按分钟更新。保留 FSRS 日志重放和跨设备去重，不持久化随时间变化的回忆率。

## 7. 空白画布主动回忆 Salt Recall

### 7.1 用户如何操作

**选范围。** 入口放在阅读器、Atlas 和资料详情。默认当前页，允许选择一份 PDF 的多个物理页、指定段落或区域。首版建议一次最多 10 页，输入「126–128」时显示正在选择的物理页与可用正文预览。可填自拟题目，例如「画出滑动窗口并说明超时重传」。用户也可选计时练习，计时结束提醒交卷，保留已写内容。

**闭卷。** 新建空白画布，仅显示题目、已用时间、笔、橡皮、撤销、重做、文本和交卷。关闭原文、批注、相关内容、Halo、原画布缩略图与会泄露答案的命令。退出或切后台先保存草稿。显式点「查看提示」才可临时看所选原文并记录 `assisted = true`，历史中标注「看过提示」。桌面鼠标和移动端无笔用户都可纯键入。

**交卷。** 等待最后一笔与文本保存完成，冻结答案及其版本。空答案允许选择「没想起来」进入自评。宽屏左侧保留作答，右侧展开原文和可折叠的对照列表。手机以三个标签切换。揭晓后禁止覆盖原答案，重练生成新 `attempt_id`。可选同版同范围上一次记录并排比较。

**自评与补救。** 在原文点选段落或框选区域，标记「已想起／不完整／理解有误／遗漏／待核实」，可以写自己的更正。每条结论可回到证据，选择「转为卡片」会先形成可编辑草稿。手动对照、保存作答和创建卡片均无需配置模型。相同范围内已有类似卡片时列出候选供选择，不自动覆盖旧卡或转移旧卡历史。

### 7.2 本机草稿和恢复

在 `salt-workflow/src/recall.rs` 管理独立状态机和本机事务。沿用 [WorkflowStore](../rust/crates/salt-workflow/src/store.rs#L33) 的连接与恢复模式，在 `workflow.sqlite` 增加独立表，避免现有 `workflow_runs` 读取逻辑误将回忆识别为 PDF 生成任务。

```text
recall_attempts(
    attempt_id PK, owner_page_id, material_id, source_hash, source_is_private,
    scope_json, question, phase, revision, answer_text, answer_hash?,
    assisted, elapsed_ms, evaluation_json?, review_json?, receipt_json?,
    created_at_utc, updated_at_utc
)
recall_strokes(attempt_id, stroke_id, seq, stroke_data, erased, PK(attempt_id, stroke_id))
```

```mermaid
stateDiagram-v2
    [*] --> Answering: 选页开始
    Answering --> Revealed: 刷写并冻结答案
    Revealed --> Reviewing: 人工对照
    Revealed --> Evaluating: 确认模型与输入
    Evaluating --> Reviewing: 校验通过或重试中断后恢复已有人工对照
    Evaluating --> Revealed: 首次评估取消、异常或中断
    Reviewing --> Evaluating: 保留人工修改后重试
    Reviewing --> Committing: 确认勾选项
    Committing --> Saved: 查到或写入回执
    Committing --> Reviewing: 核实无回执且未提交
    Saved --> [*]
```

- 作答期间所有写入按 `attempt_id` 串行，每次落笔结束立即排队，同一事务保存笔迹与修订号。文本建议 400 ms 防抖。撤销、重做和擦除以笔画 ID 记录操作，恢复后显示最后成功保存版本。提交前必须等未完成写入结束。每次改动使用 `expected_revision`，旧界面冲突时可重新加载或另存作答。
- `scope_json` 固定资料版本和页段，引用已存在的 `ref_id` 或记录待验证的区域与段落。`answer_hash` 基于有序有效笔迹、键入正文及范围生成。交卷后模型结果绑定 `attempt_id + answer_hash + request_id`，迟到、过期或其他 Vault 的结果直接丢弃。AI 重试独立保存人工标注，失败回到发起前的可编辑对照状态。
- `Answering`、`Revealed`、`Reviewing` 均可从资料夹「继续回忆」恢复。`Evaluating` 中断后不自动重发。启动时遇到 `Committing`，先按 `attempt_id` 查 Vault 回执，命中恢复已保存，确认为空才恢复审核，查询失败保留待核实状态。放弃未提交作答时删除对应本机行和临时切片，清理 PDF 提取缓存不删除草稿。
- 回忆只依赖保存的作答就能重开。缺文件时仍可查看作答与已存摘录，标明证据不完整。需要重读原文的对照和新入库等待匹配版本。原页面被删除时允许在本机保留或放弃草稿，不能自动改投其他页面。

### 7.3 可选 AI 对照

新增 `SaltRouter::evaluate_material_recall`。请求前让用户确认模型、物理页范围、拟发送的段落量及作答预览。默认只使用用户勾选的证据和这次答案。纯文本作答选已保存的文本路由，有手写或原图证据时选视觉路由，沿用 v0.7.1 的「连接名 · 模型 ID」。支持取消、改选模型和手动继续。

1. Rust 将草稿笔迹组装为只含本次有效笔画的临时 `CanvasSnapshot`，调用 [render_canvas_slice_webp](../rust/crates/salt-canvas/src/lib.rs#L565)。限制单图长边 1280 像素，过大画布按有内容的区域分片，首版建议最多 4 片。先给用户看切片，超限时要求缩小范围。避开[画布 Halo 的切片持久化路径](../rust/crates/salt-ffi/src/lib.rs#L1245)，避免未审核作答进入 `assets/`。
2. 证据来自明确选中的原文段落，包含本次有效的 `evidence_id`、物理页和文本。扫描页或图表可显式框选原图并预览后作为视觉证据，无法提供可靠证据时只做手动对照。建议每次最多 40 段、24,000 个 Unicode 标量，答案和原图合计最多 4 张、编码后总计 6 MiB。超限提示用户拆分，禁止静默丢弃证据或答案。文本、图片、模型名和预计发送范围在确认后固定。
3. 复用 [LearningChatRequest](../rust/crates/salt-router/src/lib.rs#L53) 与[四种协议的消息构造](../rust/crates/salt-router/src/lib.rs#L513)。现有 [complete_learning_prompt](../rust/crates/salt-router/src/lib.rs#L580) 固定关闭图片，[stream_chat](../rust/crates/salt-router/src/lib.rs#L415) 在某些视觉错误时会退回纯文本。新接口显式开启图片，视觉输入不可用时停止评估并提示改用视觉模型。测试模拟服务端收到真实图像字段，防止只用原文就判断用户会了什么。
4. 模型只提建议，原文和答案都作为数据。返回结构示例如下。证据和答案区域只可引用输入中的 ID。`missing` 允许没有作答区域，但需要原文证据。无法辨认或证据不足返回 `uncertain`。Rust 校验枚举、数量、长度、ID 归属和空白值，拒绝伪造引用，清理自带的资料链接。无效结果保留答案和人工评价，允许重试。

```json
{
  "findings": [
    {
      "kind": "partial",
      "evidence_ids": ["e126_2"],
      "answer_parts": ["ink_1"],
      "explanation": "写出了窗口前移条件，未说明确认丢失后的处理。",
      "card_draft": {
        "front": "确认丢失后，发送方在什么条件下重传？",
        "back": "按教材本节所述，等待超时后重传对应数据。"
      }
    }
  ]
}
```

建议结果采用 `recalled | partial | incorrect | missing | uncertain`，最多 30 项。每项显示「对照依据」「采纳」「修改」「忽略」。模型无法直接分配 `card_id`、`ref_id` 或 FSRS 评级。人工自评、已采纳的 AI 建议与是否看过提示保留来源标记。

**原图证据的交接。** 原图区域由平台渲染器从同一阅读会话的原始位图裁出，使用第 4 节的逆变换，排除应用工具栏、手写层及隐藏内容。以受限字节数组提交裁片，Rust 校验会话、页码、区域、尺寸和摘要后将其与作答切片一起加入发送预览。用户只勾选区域时不附带整页文字或整页图片。模型返回的临时证据 ID 只能在本次清单中解析，审核保存时再转换为长期出处。

### 7.4 审核入库与历史

「保存本次回忆」默认保留作答和已确认的对照结论，另行勾选「生成纠错笔记」「保存选中卡片」。用户能预览实际写入内容和目标页面。未选中的 AI 建议不进入 Vault。

- 新增 `VaultStore::commit_recall_review`，以 `attempt_id` 为幂等键。重试先核对已有回执，若同 ID 对应不同提交指纹，提示该作答已经入库。暂存更新在成功写 WAL 之前均不可见，禁止按顺序分别调用多次 `createPageCanvas`、`ingestRawStroke`、`createFlashcard`。
- 同一事务写回忆记录、选中卡片及出处、可选纠错子文档与回执。已确认的原始作答在 `recall_records` 保存文字，笔迹放独立 `recall_ink[attempt_id]`，仅历史查看时加载，避免塞满页面画布列表。用户另点「复制到笔记画布」时再通过现有 `canvas_meta/canvas` 格式复制可编辑副本，编辑副本不影响原作答。[现有画布结构](../rust/crates/salt-crdt/src/lib.rs#L803)
- 复用[工作流提交](../rust/crates/salt-crdt/src/workflow.rs#L181)的子文档、卡片、出处写法，抽取可在已持有页面锁时调用的内部写入函数。按需要发布页面、卡片与学习事件。提交后以回执中的 ID 查询，确认本机状态为 `Saved` 后清理冗余草稿和临时图。注意回忆笔迹同样纳入页面规范化哈希和同步体积测试。
- 重新打开 Atlas 显示回忆次数、上次时间、是否辅助、采纳的遗漏点和新卡。重练记录引用前次 `attempt_id`，历史按版本分组。删除回忆使用墓碑，已单独生成的卡片和笔记继续保留。**只有用户在复习界面实际给卡片评级时写入 `ReviewLog`。**

## 8. 数据位置与隐私

| 数据 | 位置 | 生命周期 |
| --- | --- | --- |
| 原始 PDF | 已有 Vault 附件或本机链接 | 沿用原存储方式。设备路径与 `content://` 绑定仅本机，重新绑定时核对哈希。 |
| 批注、笔迹、出处、笔记、卡片、已保存回忆和回执 | 页面 Loro 文档，WAL 与增量 | 跟随 Vault 同步。启用同步时，本机链接的原文件留在本机，但摘录和批注仍随页面同步，首次写入前说明。 |
| 阅读位置、书签、自定义页段、回忆草稿、待审核建议 | `.saltnote/local/workflow.sqlite` 独立表 | 仅本机，退出可恢复。按资料清理草稿必须与清除提取缓存分开。 |
| 注册的只读快照、位图、AI 图片 | 会话目录或内存 | 关闭、取消后释放，重启清理孤儿文件。保留草稿不要求保留整本临时 PDF。 |
| 资料反查、FSRS 派生状态 | `.saltnote/local/index.sqlite` | 可从 Vault 重建。Atlas 聚合按查询更新，删除索引不会丢失用户作答。 |

AI 请求使用 `captured_private OR current_page_private OR selected_source_private`，由 Rust 根据实际材料计算。发起、重试和切换模型时重新取最新配置，先执行[现有隐私检查](../rust/crates/salt-router/src/lib.rs#L260)，通过后再取密钥和发送请求。私密内容只允许现有规则认可的本机或局域网端点。用户确认后若端点、模型、材料版本或发送范围改变，需要重新确认。私密草稿只可提交回当前仍为私密的来源页面。日志只记录请求 ID、数量、耗时和脱敏错误码。

`SaltEngine` 关闭时统一取消阅读、搜索与回忆评估任务，复用 [PDF 工作流绑定客户端的做法](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/PdfWorkflowState.kt#L121)。新建本机表采用增量建表，旧版重开不丢弃既有数据。旧版缺少新容器解析能力，旧客户端仅能看到兼容的页面、卡片与链接。已有 Markdown 导出仍仅覆盖其[原有导出范围](../rust/crates/salt-crdt/src/lib.rs#L3414)，需要明确提示批注和回忆原笔迹不能通过该导出完整恢复。

## 9. 工程拆分与接口约定

### 9.1 建议新增文件

| 模块 | 新增文件及责任 |
| --- | --- |
| `salt-types/src` | `reading.rs` 定义锚点、批注、页段和链接解析。`learning_map.rs` 定义反查条目、地图统计、过滤条件。`recall.rs` 定义草稿、结果、回执和校验。 |
| `salt-workflow/src` | `reader.rs` 负责不可变阅读会话、版本校验和检索。`recall.rs` 负责本机草稿、状态机、恢复。`store.rs` 增量建表。 |
| `salt-crdt/src` | `reading.rs` 管理批注、出处与轻量投影。`recall.rs` 负责审核提交与回执。`workflow.rs` 抽取可复用的文档、卡片及出处写入函数。 |
| `salt-intel/src` | `material_links.rs` 建表、全量与增量刷新、反查。`atlas.rs` 联合 FSRS 统计与范围筛选。 |
| `salt-canvas`、`salt-router` | 在现有笔迹压缩、切片和多协议消息构造之上新增有界作答切片和严格校验的回忆对照方法。 |
| `salt-ffi/src`、`app/nativeBridge` | `reader.rs`、`recall.rs` 与 `IntelService` 暴露方法。新增 `ReadingModels.kt`、`RecallModels.kt`，同步更新 [SaltNoteClient](../app/nativeBridge/src/commonMain/kotlin/com/saltnote/bridge/SaltClient.kt#L92) 和 [NativeSaltClient](../app/nativeBridge/src/jvmAndroidMain/kotlin/com/saltnote/bridge/NativeSaltClient.kt#L91)。 |
| `app/composeApp` | 新增 `MaterialStudyState` 及子状态、`PdfReaderScreen`、`PdfPageViewport`、`StudyInkSurface`、`MaterialLinksPanel`、`SaltAtlasScreen`、`RecallWorkspace`。复用 [工作流入口](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/PdfWorkflowState.kt#L192) 与[复习页](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/FsrsReviewScreen.kt#L721)。在 `SaltStrings.kt` 新增独立 v0.8 五语资源。 |

### 9.2 Kotlin 接口草案

以下为业务接口，Rust 侧延续 UniFFI 的 `snake_case`、复杂请求和结果 `*_json`、落笔 `ByteArray`、长任务进度回调约定。渲染器保留在平台层，避免整份 PDF 或整本位图经桥接复制。表中 `range` 统一采用从 0 起算、两端包含的页段列表，Rust 校验边界、排序、去重和合并重叠项。

| 操作 | 主要参数与返回 | 要求 |
| --- | --- | --- |
| `openPdfReader`、`closePdfReader` | `materialId, expectedHash?, stagedPath? → ReaderSession`。按 `sessionId` 关闭。 | 绑定实际 Vault 和源文件，重复关闭安全。 |
| `readPdfPage`、`searchPdfText`、`cancelStudyTask` | `sessionId, pageIndex → PdfPageText + geometry + marks`。检索按 `requestId` 返回页码、段落和短摘要。 | 优先显示位图，文本异步补齐。长任务可取消，进度不携带全文。 |
| `getReaderPrefs`、`saveReaderPrefs` | `sessionId, viewport, bookmarks, namedRanges` | 独立于 AI 和编辑器设置，防止切库覆盖。 |
| `applyPdfAnnotation`、`appendPdfInk`、`erasePdfInk` | `sessionId, pageIndex, operationId, payload → revision / ids` | 几何必须有限且在页内，限制点数、长度和批量大小。提交方提供稳定操作 ID，重放不能重复追加便签文本。 |
| `createMaterialCitation`、`commitMaterialExcerpt` | `sessionId, anchor / refId, operationId, selectedOutputs → link / receipt` | Rust 解析原文并构造链接，确认后再创建子文档或卡片。 |
| `listMaterialBacklinks` | `materialId, hash?, pageIndex?, refId?, kind?, cursor → items, nextCursor` | 全资料或按页筛选，默认每批 30 项，稳定排序。 |
| `getMaterialAtlas`、`buildMaterialReviewSession` | `materialId, hash, ranges, budget?, energy?, rescue? → AtlasSummary / MicroSessionPlanDto` | 在同一作用域去重后计数与排队，保留原会话返回结构。 |
| `startRecall`、`loadRecall`、`listRecalls` | `sessionId, scope, question? → RecallAttempt`。读取支持草稿和已保存历史。 | 历史摘要分页，笔迹单独按需加载。 |
| `saveRecallAnswer`、`appendRecallInk`、`eraseRecallInk`、`revealRecall` | `attemptId, expectedRevision, changes → revision / frozenAnswer` | 冻结后拒绝修改答案，保留编辑自评权限。 |
| `prepareRecallEvaluation`、`evaluateRecall` | `attemptId, evidenceIds, crops?, providerId → previewToken + manifest`，确认后以令牌发起可取消评估。 | 令牌只在当前客户端有效，绑定输入指纹、模型和端点，失效时要求重新预览。 |
| `updateRecallReview`、`commitRecallReview`、`discardRecall` | `attemptId, expectedRevision, edits? → review / receipt` | 提交幂等，放弃仅作用于未提交草稿。历史删除另走显式墓碑操作。 |

**错误处理。** 复用已有 `MaterialSourceStatus`、`PdfErrorCode`、隐私和修订冲突。新增会话失效、视觉能力不足、输入超限与索引待刷新状态。UI 以错误码映射本地化操作，不能用异常字符串推断是否已经写入。凡接口改动都同步更新测试替身，CI 从源代码重新生成绑定。

## 10. 开发顺序与验收

建议按可独立验证的改动拆分。每一步都交付 Rust、桥接、界面和对应测试，使中间版本仍能打开 v0.7 的工作流、笔记与卡片。

| 顺序 | 交付内容 | 状态与验收结果 |
| --- | --- | --- |
| M1 | 阅读会话、普通 PDF 入口、视口、翻页、查找和续读 | 已交付并验证。两种存储来源、切库隔离、OS 锁孤儿快照回收、续读/书签/分批查找与旧出处预览隔离全部通过测试。 |
| M2 | 范围定位、段落高亮、区域、手写、便签、摘录和手动制卡 | 已交付并验证。`PageGeometry`/`PageTransform` 跨端对齐、`pdf_ink` 与普通画布隔离、删除资料关联计数提示与墓碑防复活全部通过测试。 |
| M3 | 反向引用、索引重建、多出处选择、难点卡出处继承 | 已交付并验证。v0.7 既有工作流产物可直接反查，Leech 拆卡继承来源出处，跨页增删链接、私密隔离与索引重建一致。 |
| M4 | Atlas 网格、页段、解释和定向复习 | 已交付并验证。固定样本状态优先级、原因码、`ReviewScope::Material` 按页复习与不误写 `ReviewLog` 全部通过测试。 |
| M5 | 空白回忆、草稿恢复、人工对照、保存历史与审核制卡 | 已交付并验证。无网无密钥跑通闭卷手写/键入、崩溃恢复、幂等单 WAL 提交、独立 `recall_ink`、复制到笔记画布与 Atlas 回忆统计更新。 |
| M6 | 可选视觉与文本对照、对照证据审查、补救卡 | 已交付并验证。内存有界 WebP 切片（不落盘 `assets/`）、原始位图裁片、`preview_token` 预览与配置漂移失效、四协议模拟请求、视觉报错不静默降级、私密零秘钥/零 HTTP 拦截全部通过测试。 |
| M7 | 两端回归、迁移、同步、性能、五语和发布 | 已交付并验证。完成两设备真 QUIC mTLS 局域网同步与离线冲突收敛、五语完整性反射校验、300 页/1,000 卡/500 笔性能与 64 MiB 同步体积实测，版本已升至 `v0.8-beta (0.8.0-beta)` / `versionCode = 9`。 |

**建议先交付的最小演示。** 用已有 v0.7 带出处的资料，从第 2 页画框并创建一张卡。重开后查看该页反查和地图，闭卷画一遍，交卷核对后保存一条遗漏。全程关闭网络。演示先验证一条跨模块链路，再扩展到多页检索、批量操作与 AI。

### 10.1 必测场景

| 类型 | 样本和判定 |
| --- | --- |
| PDF | 延伸 [Rust 工作流样本](../rust/crates/salt-ffi/src/workflow_tests.rs#L158) 和 [Compose 预览测试](../app/composeApp/src/desktopTest/kotlin/com/saltnote/ui/PdfWorkflowUiTest.kt)。含中英文、双栏、表情、横页、旋转、裁切、扫描页、加密、损坏、超过 100 MiB、缺附件、Android URI 失效。逐项验证回退状态。 |
| 持久化 | 在每一类提交前注入 WAL 失败，重开不得有部分产物。WAL 成功后模拟索引失败、FFI 丢响应、关闭应用再重试，必须取到同一回执。确认笔迹不会写入当前打开的普通画布。 |
| 同步与兼容 | 旧资料库升级、旧端编辑后新端重开。两设备离线标同一页、同时改不同便签、删除与编辑冲突、先同步引用后同步目标。互换增量直到哈希一致。WebDAV 与局域网各实测一次，另测本机链接在另一台设备缺文件。 |
| 反查与统计 | 删除子文档、修改链接、重复出处、百分号编码、伪链接、跨页与多版本、私密页切换、卡片归档、拆分、到期跨界和跨设备日志去重。清空派生索引后重建，与清空前同一时刻查询一致。 |
| 回忆 | 练习中强退、交卷同时落笔、按返回键、揭晓后重练、空答案、草稿冲突、重复保存、手动修正后重试模型、断网、换库和过期结果。历史与普通画布互不改写。 |
| AI | 模拟模型返回未知出处、空回复、结构错误、超长文本、视觉拒绝、超时和取消。断言只发送用户确认的片段，视觉失败不会去图重试。用允许发送的测试资料完成一次真实视觉模型联调。 |
| 桥接与界面 | 扩展 [UniFFI 端到端测试](../app/nativeBridge/src/desktopTest/kotlin/com/saltnote/bridge/PdfWorkflowBridgeE2ETest.kt#L31)。覆盖 360、720、1280 dp、旋转、键鼠、触控笔与触控混用、软键盘、TalkBack、明暗主题、五语，增加 Android 阅读和回忆真机用例。 |

### 10.2 实测性能、同步体积与发布检查记录

- **桌面端实测基准（Apple M2 / 8 GiB RAM / macOS 27.0.1）**：

| 检查项 | 样本与条件 | 实测结果 | 目标 / 门禁 |
| --- | --- | --- | --- |
| **冷开首屏（Rust 核心）** | 300 页 30.14 MiB 教材 PDF（`open_pdf_reader` + `read_pdf_page(0)`，10 轮） | 首次冷开 **157.7 ms**；P50 **157.4 ms** / P95 **190.7 ms** | P95 ≤ 3,000 ms（通过） |
| **冷开首屏（Desktop PDFBox 端到端）** | 300 页 PDF（Rust 会话 + PDFBox 首页渲染 + 首页文本读取，5 轮） | P50 **43.7 ms** / P95 **77.5 ms** | P95 ≤ 3,000 ms（通过） |
| **连续翻页 100 次（预取命中 / 未命中）** | 300 页 PDF，`CachedPdfRenderSession` 1000 px 宽度 | 预取命中 P50 **0.051 ms** / P95 **0.084 ms**；未命中 P50 **4.2 ms** / P95 **6.4 ms** | 预取命中 ≤ 150 ms（通过） |
| **位图预算与资源回收** | 连续翻页 100 次后关闭会话 | 缓存峰值 **59.18 MiB**（桌面 64 MiB 预算内）、FD 净增 **0**、残留快照 **0** | 无超限与泄漏（通过） |
| **页级反向引用查询** | 1,000 张关联闪卡分布于 200 页，60 次分页查询 | P50 **2.96 ms** / P95 **9.03 ms** | ≤ 300 ms（通过） |
| **整书 Salt Atlas 摘要** | 300 页 / 1,000 张关联闪卡，30 次聚合查询 | P50 **13.08 ms** / P95 **13.54 ms** | ≤ 300 ms（通过） |
| **同步体积（对照 P2P 64 MiB 上限）** | 单页 500 笔 PDF 手写（32 点/笔）+ 10 次手写回忆（共 1,100 笔） | 500 笔增量 **392.79 KiB**，单次回忆增量均 **64.77 KiB**；完整初始同步 `loro_bytes` **258,669 B（0.25 MiB，占 64 MiB 上限 0.39%）**；再叠加 1,000 张卡后 `loro_bytes` **677,553 B（0.65 MiB，占 1.01%）** | 远低于 64 MiB，无需拆外部资产或放宽网络上限（通过） |
| **近上限 / 超限压力 PDF** | 96.01 MiB 有效 PDF 与 101 MiB 超限 PDF | 96.01 MiB 打开 + 快照 + 首页读取 **1,019.7 ms**；101 MiB 立即返回 `input_limit_exceeded` 且快照残留 **0** | 正常降级/拒收、零泄漏（通过） |

- **版本与产物验证**：[Android 配置](../app/androidApp/build.gradle.kts#L17) 已更新为 `versionCode = 9`、`versionName = "0.8.0-beta"`，[关于页版本](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsSections.kt#L65) 同步为 `v0.8-beta (0.8.0-beta)`，并已同步 README、CHANGELOG 与系统架构文档。Android ARM64 Release 未签名 APK 实测体积 **23.02 MB**（23,019,599 字节 / 21.95 MiB），远低于 35 MB 门禁上限。

以下验证命令已于仓库根目录执行并全部通过（Android 真机烟测 `connectedSmokeAndroidTest` 与真机性能打样需在连接 ARM64 真机或模拟器时运行）：

```bash
(cd rust && cargo test --workspace --locked --no-fail-fast)                                                  # 151 passed, 0 failed (+1 release benchmark passed)
./gradlew :app:nativeBridge:buildRustDesktop :app:nativeBridge:generateUniFFIBindings                       # BUILD SUCCESSFUL
./gradlew :app:nativeBridge:desktopTest :app:composeApp:desktopTest                                         # 15 Bridge + 79 Compose passed
./gradlew :app:composeApp:desktopTest -PsaltnoteReviewRegressions                                           # 4 passed
./gradlew :app:nativeBridge:buildRustAndroidArm64 :app:androidApp:assembleDebug :app:androidApp:assembleRelease :app:androidApp:assembleSmokeAndroidTest  # BUILD SUCCESSFUL, Release APK 23.02 MB
# 连接 ARM64 设备或模拟器时执行：
./gradlew :app:androidApp:connectedSmokeAndroidTest
```

**最终验收。** 新用户无需密钥，可以在 Android 或桌面独立完成第 1 节流程。老用户打开原有工作流产物即可使用反查与地图。将同一份 Vault 同步到另一台设备后，可以从卡片回到正确原文，看到批注、已确认回忆及一致的复习结果。本机草稿、未确认的模型建议和本机文件路径留在原设备。
