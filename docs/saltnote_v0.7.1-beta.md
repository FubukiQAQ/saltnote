# SaltNote v0.7.1-beta｜设置页交互改进方案

**状态**　已实现（`v0.7.1-beta` / `0.7.1-beta`，Android `versionCode = 8`）

**发布目标**　用户能按供应商管理 AI 连接和可用模型，并判断设置何时生效。v0.7.1-beta 交付供应商模型目录、窄屏分类导航、统一的单选菜单，以及设置的保存和测试行为修正。

## 1. 当前分类与交互

| 分类 | 内容 | 当前生效方式 |
| --- | --- | --- |
| 常规 | 深色主题、桌面快捷键、界面语言、AI 输出语言 | 主题即时变更，只保存在运行时状态。语言即时切换并异步保存到路由配置。 [常规界面](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsScreen.kt#L602) [语言保存](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/SaltAppState.kt#L2831) |
| AI 服务 | 文本、视觉、语音的默认路由，服务端点、模型、密钥和连接测试 | 默认路由和服务表单依赖手动保存。保存全部、单独保存密钥和测试连接各有入口。 [默认路由与服务卡](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsScreen.kt#L252) |
| 智能学习 | Vault 检索、Embedding 服务与模型、向量索引、Salt Relay 和 Whisper 地址 | 检索和 Relay 开关即时保存，Embedding 和 Whisper 有各自的保存按钮，更新索引也能先保存配置。 [智能学习](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsScreen.kt#L307) |
| 存储与编辑器 | Vault 路径、切换、Markdown 备份，附件默认存储、PDF 工作流缓存清理，括号配对、仅触笔、默认文档布局 | 默认项即时更新并写入本机 UI 偏好。切换 Vault、导出和清理属于单独操作。 [存储与编辑器](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsScreen.kt#L654) [本机偏好保存](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/SaltAppState.kt#L1285) |
| 关于 | 版本、许可证、设备信息和资料库统计 | 只读，支持复制设备 ID。同步有独立入口。 [关于](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsScreen.kt#L769) [主界面入口](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/SaltNoteApp.kt#L732) |

- **分类导航。** `SettingsScreen` 以本地 `remember` 记录选中的分类。宽屏用固定 232 dp 分类侧栏和右侧滚动详情。小于 600 dp 的主窗口以全屏弹层打开设置，分类是横向 `SaltFilterChip`。切换分类时重建详情滚动状态。AI 草稿在同一个设置页实例内跨分类保留，关闭弹层或导航离开导致页面卸载后会丢失。 [设置页状态](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsScreen.kt#L126) [双端布局](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsScreen.kt#L450) [紧凑弹层](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/SaltNoteApp.kt#L741)
- **单选控件。** 设置页的「选择菜单」主要是横向滚动 `SettingsChipRow` 加 Material 3 `FilterChip`。界面语言和 AI 输出语言各有六项，默认文字、视觉、语音的三行会各自平铺同一批服务，Embedding 和文档布局也沿用横滑。服务卡的三个角色按钮可再次改动同一默认路由。附件存储则用两张带描述的互斥卡片。 [语言选项](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/i18n/SaltStrings.kt#L5) [横滑组件与路由](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsScreen.kt#L855) [服务卡角色](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsScreen.kt#L1097) [存储单选](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsScreen.kt#L746)

## 2. 优先修复的问题

1. **测试和索引操作会保存超出按钮含义的改动。** 「测试连接」把整个路由草稿和密钥草稿交给 `saveAndTestProvider`，后者先写入再发请求，任一步失败后仍把草稿赋给内存配置。「更新向量索引」也会先写全部路由草稿。Embedding 的单独「保存」会带上其他服务的密钥草稿。用户只想验证一个端点或更新索引时，可能顺带启用未完成的设置。 [测试入口](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsScreen.kt#L293) [保存并测试实现](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/SaltAppState.kt#L2900) [Embedding 操作](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsScreen.kt#L369)
2. **保存反馈早于写入结果。** 页面发起异步保存后立即清理密钥输入。写入失败时，用户可能需要重新输入。未保存提示又只出现在「AI 服务」，即便脏字段是「智能学习」里的向量模型或 Whisper 地址。多个异步入口各自提交整份 `RouterConfig`，快速跨分类操作存在用较旧配置覆盖其他字段的风险。 [草稿、保存和提示](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsScreen.kt#L157) [异步保存](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/SaltAppState.kt#L2864)
3. **窄屏需要先横滑找选项，开关行也只有开关本身可点击。** 不同语言的长标签，以及服务名或模型名较长的资料库，会放大这些操作成本。附件存储的两项都有影响说明，逐项展示更适合阅读。 [设置开关行](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsScreen.kt#L823) [窄屏分类](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/screens/SettingsScreen.kt#L450)
4. **命令面板在窄屏的设置入口走错路由。** 「设置」命令只选择 `NavTab.Settings`，窄屏会按该标签显示首页。真正打开全屏设置的是另一处弹层状态。窗口缩到窄屏时，主界面也会将设置标签切回首页。 [设置命令](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/SaltCommandPalette.kt#L255) [窄屏路由](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/SaltNoteApp.kt#L407) [窗口切换](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/SaltNoteApp.kt#L247)
5. **供应商连接和模型绑定在同一条记录。** 一个 `ProviderConfig` 同时保存协议、地址、凭据引用和一个模型。复用一份连接配置多个模型时会产生多条重复配置。文本、视觉、语音、Embedding 和 PDF 工作流又通过配置项 ID 查找模型，所以这次改造需要保留现有 ID。 [配置结构](../rust/crates/salt-types/src/lib.rs#L928) [默认路由](../rust/crates/salt-types/src/lib.rs#L965) [PDF 工作流引用](../rust/crates/salt-workflow/src/lib.rs#L608)

## 3. 分类与交互改进

| 分类 | v0.7.1-beta 的内容安排 |
| --- | --- |
| 常规 | 「外观」和「语言」。界面语言与 AI 输出语言各显示当前值，用一行说明其作用。桌面快捷键留在外观后的入口。 |
| AI 服务 | 先展示文本、视觉、语音的当前默认模型，再列出供应商连接和已添加模型。默认菜单按供应商分组，显示模型和供应商名称。Salt Relay 和 Whisper 地址归入「本地与局域网」。 |
| 智能学习 | 先展示「从资料库检索相关内容」与私密内容说明，再展示 Embedding 模型和索引状态。选中「不使用向量检索」时显示当前模式，按已保存配置决定是否允许更新索引。 |
| 存储与编辑器 | 从上到下分为「资料库与备份」「附件与 PDF 缓存」「编辑器默认项」。说明默认存储模式用于「添加资料」命令，资料夹的两种添加操作各自指定模式。将清理按钮命名为「清理 PDF 提取缓存」，就近说明后续可重新提取。 [添加资料命令](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/SaltCommandPalette.kt#L202) [资料夹操作](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/PageMaterialsView.kt#L149) [PDF 缓存清理](../rust/crates/salt-workflow/src/store.rs#L463) |
| 关于 | 版本、设备、许可证和统计。发版时同步分类摘要、关于正文和 Android 版本字串。 |

**导航。** 统一首页、桌面侧栏和命令面板的设置入口。紧凑界面打开后先展示五个纵向分类，每行显示简短摘要。进入详情后，返回键和顶部返回按钮回到分类，分类页再退出设置。桌面继续用分类和详情并排，按设置容器的实际可用宽度决定何时切为单栏，窗口缩放时保留分类和未保存字段。

**选择菜单。** 在设置内先统一一个 `SettingsSelectRow`。适用于界面语言、AI 输出语言、三类默认模型、Embedding 模型和默认文档布局。整行点击打开 Material 3 `DropdownMenu`，收起时显示已选值，打开时标记已选项。长菜单纵向滚动，条目支持副标题和不可用原因。默认路由引用不存在的 ID 时显示「当前模型不可用」，由用户显式选择替代项。两项资料存储模式用带说明的纵向单选，开关设置用整行 `toggleable`，让触控与读屏共用一个语义节点。项目已有较简单的下拉菜单，可复用它的开关和锚定模式。 [现有工作流下拉菜单](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/components/PdfWorkflowView.kt#L434) [Compose 菜单](https://developer.android.com/develop/ui/compose/components/menu)

**键盘和触控。** 菜单打开时焦点落在当前选项或首个可用项，桌面支持 Tab、方向键、Enter 和 Esc，关闭后返回触发行。Android 返回键先收起菜单，再返回分类。交互区域至少 48 dp；选中、未保存和错误有文字或语义反馈。服务资料缺少独立的视觉或语音能力字段，首版按已知配置展示可用状态，避免按服务名称推断能力。 [Compose 焦点指南](https://developer.android.com/develop/ui/compose/touch-input/focus/change-focus-behavior) [Compose 无障碍默认行为](https://developer.android.com/develop/ui/compose/accessibility/api-defaults) [服务数据模型](../rust/crates/salt-types/src/lib.rs#L929)

## 4. 供应商连接与模型发现

**配置流程。** 在「AI 服务」选择「添加供应商」，填写连接名称、Base URL、协议类型和密钥。一个供应商品牌可以对应多条连接，例如个人账号和工作账号。每条连接共享一套地址、协议和密钥，可添加多个模型。点「获取模型列表」后搜索、勾选并添加，也可手动填入模型 ID。路由菜单和 PDF 工作流仅显示用户已添加的模型。

```mermaid
flowchart LR
    A["AI 服务 -> 添加供应商 / 展开连接"] --> B["填写协议、Base URL 与内存密钥草稿"]
    B --> C["只读获取模型列表\n(OpenAI / Anthropic / Gemini / Ollama)"]
    C -->|"勾选候选模型或手动填入 ID"| D["连接内去重并加入草稿"]
    D --> E["点击分类保存\n(串行合并写入 router.json & SecretVault)"]
    E --> F["默认路由菜单 & PDF 工作流\n按原 ID 解析已添加模型"]
    E --> G["只读测试连接 / 更新向量索引\n(变更后标记旧测试结果过期)"]
```

| 协议类型 | 模型列表请求 |
| --- | --- |
| OpenAI 兼容 | 以 API Base URL 追加 `/models`，官方地址为 `GET /v1/models`。保留网关路径前缀。 [OpenAI 模型列表](https://developers.openai.com/api/reference/resources/models/methods/list) |
| Anthropic | `GET /v1/models`，复用当前适配器的鉴权和版本头，支持游标分页。 [Anthropic 模型列表](https://platform.claude.com/docs/en/api/models/list) |
| Gemini | `GET /v1beta/models`，处理翻页与 `models/` 资源名前缀，使用返回的生成方法辅助标注。 [Gemini 模型列表](https://aistudio.google.com/api-reference/models/list-models) |
| Ollama | `GET /api/tags`，列出当前连接的 Ollama 已安装模型。现有配置的 `/v1` 后缀用于兼容推理，发现接口按 Ollama 根地址拼接。 [Ollama 模型列表](https://docs.ollama.com/api/tags) [现有默认地址](../rust/crates/salt-types/src/lib.rs#L1002) |

- 在 `salt-router` 增加统一的只读模型发现接口，按协议拼接路径、鉴权和解析响应；通过 `salt-ffi` 与 `SaltNoteClient` 暴露候选列表。允许用户显式使用当前连接草稿获取列表，密钥草稿只在内存中参与本次请求。刷新返回候选，用户勾选并保存后才写入已添加模型。列表接口缺失、权限受限、超时或返回空列表时，仍可手动添加并继续使用已有模型。 [现有连接检测](../rust/crates/salt-router/src/lib.rs#L1151) [Base URL 处理](../rust/crates/salt-router/src/lib.rs#L84)
- 模型列表能证明服务返回了该 ID。功能标签取自协议明确返回的能力，缺少信息时显示「能力未验证」，允许用户显式选择。出现在目录中和通过具体用途测试分别显示。Embedding 选项遵照 SaltNote 当前实际支持的协议，并保留旧配置中单独指定的模型值，直到用户改选。 [现有 Embedding 支持](../rust/crates/salt-router/src/lib.rs#L586) [旧 Embedding 覆盖项](../rust/crates/salt-ffi/src/lib.rs#L2821)
- **兼容策略。** 首版在设置层按协议、规范化 Base URL 和密钥引用聚合同一连接，保留各已添加模型原有的本地 ID。输入同名模型时，按连接和远端模型 ID 判断重复。保存共享地址、协议或密钥引用时，以一次配置写入更新该组记录。新连接先在表单中配置、发现模型，添加至少一个模型后即可保存。已保存配置沿用 `router.json` 的平铺形状，让默认路由、旧版读取和已有 PDF 运行继续解析原来的 ID。后续需要长期保存空连接或独立供应商元数据时，再评估版本化的持久化结构。 [现有配置读写](../rust/crates/salt-crdt/src/lib.rs#L324)

## 5. 保存契约和最小代码改动

| 用户动作 | v0.7.1-beta 行为 |
| --- | --- |
| 更改语言或本机编辑偏好 | 维持即时反馈并异步写入。最新一次写入失败时提示该项未保存，允许重试。 |
| 编辑 AI 服务或智能学习 | 各分类独立显示未保存状态和一处「保存／放弃」。在会话内切分类、收起设置或切换布局后保留草稿。切换 Vault 前由用户决定保存或放弃当前 Vault 的草稿。 |
| 保存密钥 | 在供应商连接卡内保存当前连接的密钥并复用系统密钥库。成功后才清空对应输入，失败时保留以便重试。密钥草稿只在当前 Vault 会话内存中使用。 |
| 获取模型列表 | 可用连接草稿请求模型目录，候选列表留在设置会话。添加模型需显式确认并保存。 |
| 测试连接 | 测试已保存的模型配置，复用 `testProviderConnectivity`。该连接存在端点、模型或密钥草稿时提示先保存对应改动。地址、模型或密钥变更后标记旧结果。 |
| 更新向量索引 | 根据已保存的 Embedding 模型运行。存在影响索引的待保存字段时显示「先保存设置」。任务的进度、成功和失败独立展示。 |

- 在 Compose 侧把分类导航、非密钥草稿和保存反馈移到可跨页面重组的设置状态，按 Vault 持有。在 `SettingsScreen.kt` 拆出分类内容和设置专用单选行，沿用当前主题组件和五语资源。宽度变化时按同一个设置路由渲染。 [现有宽度切换](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/SaltNoteApp.kt#L239)
- 在 `SaltAppState` 串行化设置发起的路由配置写入。异步操作开始时捕获客户端并将分类字段合并到该 Vault 最新已保存配置，成功后更新基线。写入失败保留草稿，旧 Vault 的回调仅更新旧操作的结果。语言、AI 服务和智能学习共用这一写入路径。 [当前保存实现](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/SaltAppState.kt#L2831)
- 现有连接测试接口已经按 ID 从 Vault 读取模型配置。把测试入口接到该路径，向量更新也使用现有的已保存配置路径。系统主题跟随、主题偏好持久化、设置搜索和全应用菜单统一作为后续议题。 [连接测试](../rust/crates/salt-ffi/src/lib.rs#L1744) [向量索引操作](../app/composeApp/src/commonMain/kotlin/com/saltnote/ui/state/SaltAppState.kt#L4078)

## 6. 实施顺序和验收

| 顺序 | 工作 | 通过条件 |
| --- | --- | --- |
| 1 | 修正保存、密钥和测试行为 | 模拟配置写入失败与密钥写入失败，保留可重试的草稿。修改 AI 配置后切到智能学习，保存本页或更新索引只使用各自应处理的字段。测试一个已保存服务时，磁盘配置和其他密钥保持原值。快速跨分类保存与切换 Vault 时，以实际目标 Vault 的结果为准。 |
| 2 | 接入分类导航和统一选择行 | 在约 360 dp 手机、介于手机和桌面之间的窗口、宽屏桌面验证。五个分类可直接发现，命令面板能打开对应布局，窗口缩放时保留当前设置。长服务名和五语标签不遮挡选择，关闭菜单后焦点回到触发行。移动端验证系统返回与 TalkBack。 |
| 3 | 供应商连接与模型发现 | 先跑通 OpenAI 兼容连接和 Ollama，再接 Anthropic 与 Gemini。用模拟服务器验证带路径前缀的地址、分页、空列表、权限失败和手动添加。同一连接添加两个模型后选作不同默认项。旧 Vault 打开后原默认项和 PDF 草稿仍能找到原模型。 |
| 4 | 完成分类文案、错误提示和发版 | 更新五语文案、关于页和 README/CHANGELOG。验收完成后设置 Android `versionName = "0.7.1-beta"`，从当前 `versionCode = 7` 递增，沿用现有 Release 工作流。 [Android 版本配置](../app/androidApp/build.gradle.kts#L13) [发布规则](../.github/workflows/release.yml#L34) |

现有 Compose 测试已覆盖宽窄布局下切分类、保留 AI 草稿、放弃更改以及本机编辑偏好重开恢复。新回归重点是整页退出和重进、菜单键盘与返回键、异步写入失败、测试连接无写入，以及智能学习操作不覆盖其他分类。 [现有设置页测试](../app/composeApp/src/desktopTest/kotlin/com/saltnote/ui/SaltNoteAppInteractionTest.kt#L42) [v0.7.1-beta 回归测试](../app/composeApp/src/desktopTest/kotlin/com/saltnote/ui/SettingsV071RegressionTest.kt)

### 验收结果（v0.7.1-beta）

- **Rust 工作区**：`cargo test --workspace --locked --no-fail-fast` 全部通过（**108 passed, 0 failed**），含 17 项新增四协议模型发现、网关前缀、分页/截断、鉴权/根地址 Ollama、错误处理、脱敏与 FFI 只读测试。
- **桌面端测试**：`:app:nativeBridge:desktopTest`（**10 passed**）、`:app:composeApp:desktopTest`（**52 passed**，零焦点告警，含 `SettingsV071RegressionTest` 10 组完整回归）与 `-PsaltnoteReviewRegressions`（**4 passed**）全部通过。
- **Android ARM64 构建**：`versionCode = 8`、`versionName = "0.7.1-beta"`，Debug / Release / SmokeAndroidTest 均构建通过，Release 未签名 APK 体积 **20.99 MB**（20,987,983 字节），远低于 35 MB 门禁上限。
