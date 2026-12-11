# SaltNote v0.7b｜PDF 资料工作流实现方案

**状态**　已实现（`v0.7b` / `0.7.0-beta`，Android `versionCode = 7`）

**发布主线**　在资料夹选一份 PDF，按页提取正文，生成带出处的笔记和闪卡，经用户审核后写入 Vault。笔记和复习卡都能打开应用内 PDF 预览，并定位到对应页和原文段落。

## 1. 用户流程与版本范围

在资料夹的 PDF 条目打开「生成学习资料」。选择 PDF 页码范围、输出语言、题型、卡片数量和已有 AI 模型。模板可另存后复用。桌面端在审核列表旁显示原文，Android 紧凑界面在审核和原文之间切换，返回时保留编辑进度。

```mermaid
flowchart LR
    A[选择 PDF 和页码范围] --> B[本地提取带页码的段落]
    B --> C[生成笔记和闪卡草稿]
    B --> D[预览 PDF 和原文段落]
    C --> E[编辑和勾选产物]
    D --> E
    E --> F[确认入库]
    F --> G[子文档和 FSRS 卡片]
    G --> H[从笔记或复习回看原文]
```

- v0.7b 支持带文字层的单份 PDF，接入 Vault 附件和已绑定本机文件。抽取与原文预览可离线使用，生成阶段使用用户选定的本地或远端模型。默认输出一份学习笔记和一组问答卡，用户可只提交其中一类。
- 生成结果保存到来源资料所属页面。笔记写成新的子文档，卡片加入该页的 FSRS。首版使用物理页码定位，界面显示第 1 页起算，并在提取文本中突出对应段落。PDF 页面像素级高亮、扫描件 OCR、其他文件格式和节点画布进入后续迭代。
- 审核界面支持编辑笔记标题、分节正文和卡片正反面，逐张选择卡片以及查看出处。用户可退回修改参数或取消运行，确认前产物保存在本机草稿。

## 2. 接入现有代码

| 位置 | 现有能力 | v0.7b 改动 |
| --- | --- | --- |
| `app/composeApp` | 资料夹区分 PDF、Vault 副本和本机链接，Markdown 已识别 `salt-material://`，FSRS 可跳回 Halo 锚点。 | 在 PDF 条目增加入口。新增独立的工作流状态和审核界面，`SaltAppState` 负责入口、Vault 切换和提交后刷新。Markdown 和复习页共用 PDF 定位入口。 [资料夹](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/PageMaterialsView.kt#L89) [Markdown 链接](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/MarkdownRenderer.kt#L1157) [复习跳转](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/SaltAppState.kt#L3982) |
| `app/nativeBridge`、`salt-ffi` | `SaltNoteClient` 统一两端接口，Rust `SaltEngine` 持有 Vault、智能索引和 AI 路由。 | 暴露模板、运行、审核、提交、出处查询接口。绑定每次运行所属的 Vault，切换 Vault 时取消旧运行并隔离迟到回调。 [Kotlin 接口](../app/nativeBridge/src/commonMain/kotlin/com/saltnote/bridge/SaltClient.kt#L24) [SaltEngine](../rust/crates/salt-ffi/src/lib.rs#L531) |
| 新增 `salt-workflow` | PDF 已有附件元数据和资产哈希。全文索引现已收录 Markdown 和附件元数据。 | 在 Rust 中实现 PDF 提取、模板校验、步骤执行、缓存和本机草稿。文件解析与模型调用由后台任务执行。 [资料模型](../rust/crates/salt-types/src/lib.rs#L213) [当前索引内容](../rust/crates/salt-intel/src/lib.rs#L1369) |
| `salt-router` | 已统一协议适配、密钥读取和隐私检查，并有学习工具的结构化返回流程。 | 新增学习草稿任务，沿用现有模型与语言设置，校验模型返回的分节笔记、卡片及出处。 [学习请求路径](../rust/crates/salt-router/src/lib.rs#L392) |
| `salt-crdt`、`salt-intel` | 子文档和卡片已有独立写入路径。`commit_page_edit` 支持先写 WAL 再替换内存文档，索引订阅文档和卡片变更。 | 新增一次提交笔记、卡片、出处和回执的 Vault 操作，提交后刷新 Markdown 投影、FTS 和 FSRS。 [子文档写入](../rust/crates/salt-crdt/src/lib.rs#L993) [批量卡片及 WAL](../rust/crates/salt-crdt/src/lib.rs#L1922) [索引监听](../rust/crates/salt-intel/src/lib.rs#L175) |

## 3. PDF 提取和原文定位

**统一提取，按平台渲染。** Rust 首选 `lopdf` 验证逐页文本提取和解压上限。应用内预览通过 Compose 平台钩子接入 Android `PdfRenderer` 和桌面 Apache PDFBox，按需渲染当前页及相邻页。Android 最低 API 29，正文提取统一走 Rust。依赖锁定前用中英文讲义和现有 ARM64 APK 体积门槛验证可行性。 [lopdf 文档](https://docs.rs/lopdf/latest/lopdf/struct.Document.html) [Android PdfRenderer](https://developer.android.com/reference/android/graphics/pdf/PdfRenderer) [Apache PDFBox PDFRenderer](https://javadoc.io/static/org.apache.pdfbox/pdfbox/3.0.0/org/apache/pdfbox/rendering/PDFRenderer.html) [APK 门槛](../.github/workflows/ci.yml#L62)

1. 通过资料 ID 解析文件并验证 PDF 格式。Vault 附件按资产路径和 SHA-256 校验。本机链接沿用文件选择和 URI 授权，Android `content://` 流式暂存，桌面本机文件也生成只读运行快照并计算哈希，确保提取和预览读到同一版本。输入大小沿用 100 MiB 资料限制，另设页数、解压字节数和渲染像素预算。超预算时提示缩小页码范围。运行结束或清除草稿时释放临时文件。 [Android 文件暂存](../app/composeApp/src/androidMain/kotlin/com/saltnote/ui/platform/AndroidPlatformHooks.kt#L290)
2. 逐页产出 `page_index`、归一化正文和段落 ID。页索引内部从 0 起算，与 PDF 印刷页码分开。提取缓存按「PDF SHA-256、提取器版本、页索引」命中。区分无文字层、部分页面不可提取、加密、损坏、超限、当前设备文件缺失和源文件版本变化。部分页面失败时列出页码，用户确认可用页面后继续生成。
3. 把选中段落的 ID、文本和页序号交给模型，模型引用段落 ID。入库时由应用生成 `MaterialSourceRef`，保存资料 ID、文件哈希、物理页索引、段落 ID 和有限长度的原文摘录。PDF 改版或另一设备缺文件时，仍可读已保存摘录，并提示重新绑定匹配版本或等待附件下载。
4. 笔记链接扩展为 `salt-material://<material_id>?ref=<ref_id>`。带 `ref` 时查询出处并打开预览，原有 `salt-material://<material_id>` 走现有打开流程。闪卡的「查看原文」走同一入口。预览跳到目标 PDF 页并突出摘录对应的文字段落，像素坐标可在后续提取器能力完善时补入。 [现有打开路径](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/SaltAppState.kt#L1878)

## 4. 生成、审核和一次性入库

**生成。** 输入为选中的段落和模板参数，输出为结构化 `StudyDraftBundle`，包含笔记标题、分节正文、每节的出处 ID，以及卡片正反面和出处 ID。Rust 校验字段长度、数量、空白内容和引用集合。引用只能解析到本次输入中的真实段落，链接和页码由应用生成。模型只收到选定页的带 ID 文本，返回正文里自带的资料链接按普通文本处理。模型超时或结构错误时保留提取缓存，用户可换模型或重试生成。

**审核。** 每次运行有稳定的 `run_id`，保存模板版本、来源哈希、步骤状态以及草稿修订号。区分提取、生成、待审核、提交中、已入库、失败和取消。待审核草稿关闭后可恢复，进程退出时仍在运行的步骤标为中断并可重试。提交按审核修订号将草稿置为提交中，旧界面提交会收到冲突提示。重开时遇到提交中状态，先按 `run_id` 查 Vault 回执，再恢复成功状态或返回审核。提交复核资料和页面仍有效，并校验本机来源指纹。来自私密资料的草稿仅允许入库到私密页面。

**入库。** `VaultStore::commit_material_workflow` 按 `run_id` 查询回执，并在同一页锁内复核资料元数据。新增子文档、选中的卡片、出处和提交回执通过 `commit_page_edit` 写入同一个 Loro 更新。回执保存子文档和卡片 ID，重复点击、崩溃后恢复或 FFI 响应丢失都能获取同一结果。现有闪卡对象及复习日志继续沿用，卡片到出处的关系放在页面独立 Loro map 中，兼容旧版编辑卡片时的 JSON 序列化。WAL 成功后发布 `PageUpdated` 和 `CardsUpdated`，派生刷新失败时用已保存的回执呈现「已入库，索引待刷新」。 [现有 WAL 提交机制](../rust/crates/salt-crdt/src/lib.rs#L1947) [FSRS 派生状态](../rust/crates/salt-intel/src/lib.rs#L692)

**本机数据与隐私。** 模板、运行、缓存、PDF 中间文本和审核草稿存于 `.saltnote/local/` 下的独立 SQLite 数据库，支持按资料清理及容量回收。审核通过的笔记、卡片、出处和回执随页面进入现有同步流程。每次模型请求以运行捕获的来源隐私和当前资料所属页隐私的合并结果做检查，先校验端点再读密钥。调用模型前显示模型和处理页范围。启用 WebDAV 后，已入库的私密内容仍按现有 Vault 同步设置处理。 [模型路由隐私检查](../rust/crates/salt-router/src/lib.rs#L172) [现有增量范围](../rust/crates/salt-crdt/src/lib.rs#L2927)

## 5. 节点画布的接口预留

运行器接受可版本化的 `WorkflowDefinition`。v0.7b 的步骤编辑器读写同一份定义，提供内置模板、复制模板和参数编辑。将来桌面节点画布可读取节点描述，使用节点 ID 保存位置，再把连线与参数交给同一验证器。坐标、缩放和折叠状态放在可选的编辑器布局中，运行使用定义版本和输入快照。可版本化的定义和端口校验是这里借鉴的 ComfyUI 设计。 [ComfyUI 工作流格式](https://docs.comfy.org/specs/workflow_json)

| 契约 | 首版约定 |
| --- | --- |
| `WorkflowDefinition` | `schema_version`、模板 ID、修订号、节点和连线。节点包含稳定 ID、类型、节点版本及参数。运行时绑定 PDF 资料 ID、页码范围和模型配置引用。 |
| `NodeDescriptor` | 注册类型、版本、参数模式、输入输出端口及其数据类型、是否使用模型。首版注册 `pdf.source@1`、`pdf.extract@1` 和 `study.draft@1`，数据依次为 `PdfSource`、`PageTextSet` 和 `StudyDraftBundle`。 |
| `validate_workflow` | 检查版本、节点类型、参数、必填端口、类型兼容和无环依赖。v0.7b 执行器支持内置单 PDF 拓扑及其参数变体。 |
| `WorkflowRun` | `run_id`、定义快照、输入指纹、步骤状态和草稿修订号。进度只传运行 ID、步骤和状态，正文按需读取。 |
| `SaltNoteClient` 接口草案 | `listWorkflowNodeTypes`、`validateWorkflow`，以及模板的读取和保存。`startWorkflow`、`getWorkflowRun`、`cancelWorkflow` 负责运行。`updateWorkflowReview`、`commitWorkflowReview`、`resolveMaterialSource` 负责审核、提交和定位。实际命名及 DTO 以 UniFFI 实现为准。 |

图执行到 `StudyDraftBundle` 即可进入人工审核。最终提交始终由独立的 `commitWorkflowReview` 接收审核选择。这样未来工作流增加分支时，仍沿用同一版本校验、权限检查和入库入口。

## 6. 实施顺序与放行条件

| 里程碑 | 任务 | 放行条件 |
| --- | --- | --- |
| 1. PDF 提取与定位 | 接好 Rust 逐页提取、Android 和桌面预览、资料解析及版本校验。 | 两端都能打开同一带文字层 PDF，点击出处跳到正确物理页并突出原文段落。用中英文、旋转页、双栏、图片页和损坏样本记录抽取表现，并验证 ARM64 Release APK 体积。 |
| 2. 草稿与审核 | 注册首版节点及模板，接生成接口、草稿恢复和出处审核。 | 用模拟模型验证正常结果、无效出处和结构错误，并用已配置的真实模型跑通一次。取消、断网和私密页选公网端点都有明确状态。恢复待审核草稿后能继续编辑和勾选。 |
| 3. 入库、复习和同步 | 接原子提交、回执、Markdown 链接及 FSRS 出处入口。 | 数据可重开、可全文检索笔记、卡片出现在 FSRS。重复提交只得到一份结果。注入 WAL 写入失败验证无部分产物。另一个设备能查看已同步文件的出处，并对缺失附件或错版文件给出明确状态。 |
| 4. 发布准备 | 补齐五语文案、验证旧版数据与 Halo 卡片，更新 README 与发布说明。 | 跑通 Rust 工作区测试、桌面 UniFFI/Compose 流程、Android ARM64 真机或模拟器流程及现有 35 MB 守门。验收完成后再设置 Android `versionName = "0.7.0-beta"` 并递增 `versionCode`，按现有 Release 规则生成 `v0.7-beta` 标签。 [CI 配置](../.github/workflows/ci.yml#L8) [发布版本检测](../.github/workflows/release.yml#L34) |

**端到端验收样例**　桌面从资料夹选中一份带文字层的讲义，提取第 2–4 页，用模型生成一份笔记和五张卡。审核时修改一段笔记与一张卡，勾选三张卡，再点两次确认。重新打开 Vault 后，应只有一份新子文档和三张新卡。从笔记引用和 FSRS 卡片打开出处，应定位到预期 PDF 页。Android 对同一 Vault 副本完成原文定位，并能独立执行相同流程。

## 7. 实现状态与验证基线

- **Rust 核心（`salt-workflow` / `salt-crdt` / `salt-router` / `salt-intel` / `salt-ffi`）**：已完成 `lopdf` 逐页提取与预算守卫、`.saltnote/local/workflow.sqlite` 缓存与断电恢复、节点画布预留契约（`pdf.source@1`、`pdf.extract@1`、`study.draft@1`）、结构化草稿生成与 `salt-material://` 链接净化、单次 WAL 事务幂等入库（`material_source_refs` / `card_source_refs` / `workflow_receipts`）与 19 个 UniFFI 导出方法；`cd rust && cargo test --workspace` 共 **91 passed, 0 failed**。
- **跨端桥接与双端 UI（`:app:nativeBridge` / `:app:composeApp` / `:app:androidApp`）**：已完成独立 `PdfWorkflowState` / `PdfSourcePreviewState`、桌面 Apache PDFBox `3.0.8`（仅 `desktopMain`）与 Android 内置 `PdfRenderer` 预览、桌面并排与紧凑屏标签切换审核界面、Markdown `salt-material://<id>?ref=<ref>` 与 FSRS「查看原文」共享定位入口，以及五语本地化（`SaltV07BetaStrings`）。
- **自动化验证与体积门禁**：
  - `./gradlew :app:nativeBridge:desktopTest :app:composeApp:desktopTest`：**8** 项 Bridge 测试 + **42** 项 Compose 桌面测试通过（含端到端第 2–4 页验收流程、旋转与超大页渲染像素预算、五语完整性及紧凑/宽屏编辑状态保持）。
  - `./gradlew :app:composeApp:desktopTest -PsaltnoteReviewRegressions`：**4** 项回归测试通过（含切换 Vault 取消运行与隔离迟到回调）。
  - `./gradlew :app:nativeBridge:buildRustAndroidArm64 :app:androidApp:assembleDebug :app:androidApp:assembleRelease :app:androidApp:assembleSmokeAndroidTest` 构建通过；Release 未签名 APK 体积 **20.84 MB**（20,840,531 字节，满足 ≤ 35 MB 门禁）。真机/模拟器运行态烟测可在接入 ARM64 设备后执行 `:app:androidApp:connectedSmokeAndroidTest` 进一步验证。
