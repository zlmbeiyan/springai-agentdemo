# code-tui 桌面 UI（JavaFX）设计

> 现状：TUI 走 TamboUI 行内差分渲染 + JLine3，在非 TTY 环境（IDE Run 控制台）完全不可用，
> 在真终端下也偶发重绘错位、回退与宽度计算偏差；用户要求评估桌面化。
> 本设计新增一个 JavaFX 桌面前端，**复用既有 `AgentListener` 接缝与 `ConversationState` 状态机**，
> TUI 与 headless 两条路径行为零变化。

## 目标与范围

### 目标

1. 新增 `springai-code-tui-desktop` 模块，JavaFX 21 LTS，Windows 下双击运行（jpackage 产 msi/exe）。
2. 复用现有全部能力，不重写业务：六家 provider、模型切换与记忆、权限审批、模型问询、
   计划审批、子 agent、后台任务、会话恢复、上下文压缩、MCP、Skills、图片输入、hooks、goal 循环。
3. 保留 TUI 与 headless 两条路径，三者共享同一套装配与状态机。
4. 纯 Java 技术栈，不引入 Node / Kotlin / Rust 工具链（与仓库「Java 17 + Maven」定位一致）。
5. 渲染质量达到「现代聊天客户端」基线：Markdown、代码高亮、表格、diff 着色、流式输出不卡顿。

### 非目标（v1 明确不做）

- 不做自动更新、托盘常驻、开机自启；
- 不做多窗口 / 多会话并排（单窗口、单活动会话）；
- 不做 IDE 插件形态；
- 不重写或删除 `ui/CodeTuiView`（TUI 保留，终端与远程场景仍需）；
- 不做 UI 插件化 / 主题商店；
- 不改变 `agent/` 包的任何行为语义。

## 前提事实（2026-12-10 逐一核查源码）

| # | 事实 | 证据 |
|---|---|---|
| 1 | `AgentListener` 是 CodingAgent → UI 的**唯一接缝**，全部方法只用纯 Java 类型，不泄漏 Spring AI 类型 | `springai-code-tui/src/main/java/io/github/javaside/springai/codetui/agent/seam/AgentListener.java:11-16` |
| 2 | 该接缝**已有两个实现**：TUI 的 `ConversationState` 与 headless 的 `HeadlessAgentListener`——「新增一个 UI = 新增一个 listener」是本项目既定扩展模式 | `ui/ConversationState.java:67`、`headless/HeadlessAgentListener.java:23` |
| 3 | 公共装配已抽成静态方法，返回 `Assembled(registry, usage, mcpRegistry, goalRunner, runtime, agent, wantContinue, latestPresent)`，任何 UI 可直接复用 | `CodeTuiApplication.java:171-180`、`:207-230` |
| 4 | headless 消费者仅用 4 行就拿到全套装配（listener 替换 + `submit` + 等待），证明第三套 UI 的接入成本很低 | `headless/HeadlessRunner.java:27-38`、整包仅 322 行 |
| 5 | `ConversationState` **不含终端渲染代码**，全类仅 1 处终端依赖：`dev.tamboui.text.TerminalWidth`（流式文本按终端宽度切行用） | `ui/ConversationState.java:17`；全类 import 清单已核，无 TamboUI/JLine 其它引用 |
| 6 | 事件产出的 `OutputLine` 是**纯文本 + 13 值 `Kind` 枚举**（USER/ASSISTANT/TOOL_START/TOOL_OK/TOOL_FAIL/TODO/ERROR/INFO/SUBAGENT_*/DIFF），不含 ANSI 转义序列——桌面端可直接映射成卡片 | `ui/ConversationState.java:81-89` |
| 7 | `publish()` 在**调用线程**（Agent/Reactor/工具线程）同步回调 listener，且吞掉 listener 抛出的 RuntimeException | `ui/ConversationState.java:238-250` |
| 8 | 模态是**队列**而非单字段（`ParallelTasks` 下多个子 agent 可同时判出 ASK），配一次性 `responder`；应答必须恰好一次 | `ui/ConversationState.java:262-265`、`agent/seam/AgentListener.java:105-160` |
| 9 | 覆写审批/问询/计划的**两条禁令**：不得调 `super`（默认实现会立即应答，一次性口被消费）、不得在回调内阻塞（`ConversationState` listener 方法 synchronized） | `agent/seam/AgentListener.java:121-132,150-152` |
| 10 | UI 层规模：`CodeTuiView` 5401 行、`ConversationState` 1395 行、其余 26 个文件约 4000 行；`headless` 仅 322 行 | 2026-12-10 `Get-Content | Measure-Object -Line` 实测 |
| 11 | `agent/` 202 个文件**几乎不依赖终端库**，全包仅 `RetryingStreamChatModel` import 了 `dev.tamboui.text.CharWidth`（宽字符宽度计算） | `agent/llm/RetryingStreamChatModel.java:3`；`grep tamboui|jline` 全包唯一命中 |
| 12 | 构建约束：语言级别锁 17；`springai-code-tui` compile 依赖同仓库 `springai-tamboui-inline-patch`，**任何构建都必须带 `-am`** | 根 `pom.xml:57-67`、`<maven.compiler.release>17</maven.compiler.release>`、`AGENTS.md` |
| 13 | 模型选择、会话持久化、权限引擎均与 UI 解耦：`ProviderRegistry.select(providerId, modelId)` + `ModelPreference` 落盘、`FileSessionRepository`/`SessionCatalog`、`PermissionEngine` | `agent/llm/ProviderRegistry.java:73-88`、`agent/llm/ModelPreference.java:112-113`、`CodeTuiApplication.java:232-249` |
| 14 | 输入缓冲区（`typeChar`/`takeInput`）与 `takeCompleteStreamingLines` 属终端概念，桌面端**不需要调用**，复用 `ConversationState` 不构成阻塞 | `ui/ConversationState.java` public 方法清单（2026-12-10 实测） |

## 用户已核准的口径（2026-12-10）

1. 采用 **方案 A：JavaFX 新模块**（否决本地 Web、Tauri/Electron、Compose Desktop）；
2. 保留 TUI 与 headless，不因桌面版下线终端形态；
3. 纯 Java，不引入 Node/Kotlin/Rust 构建链；
4. 先落 spec + plan 两份产物，再开工（本文件即其一）。

## 设计定案

### 1. 模块划分

```
springai-code-tui/                 现状，不动
  ├─ agent/          核心（202 文件）
  ├─ ui/             TUI 渲染（TamboUI/JLine）
  ├─ headless/       非交互消费者
  └─ CodeTuiApplication   装配入口（assemble 静态方法）

springai-code-tui-desktop/         新增（MVP 阶段以模块依赖引用上一个模块）
  ├─ DesktopLauncher.java           JavaFX Application 入口
  ├─ DesktopSessionBridge.java      纯逻辑适配层（可单测，不含 JavaFX 类型）
  ├─ DesktopUiListener.java         UiChangeListener 实现（只置脏位）
  ├─ view/                          窗口、对话区、输入区、状态栏、对话框
  └─ render/                        Markdown→HTML、diff→HTML、代码高亮
```

**为什么 MVP 阶段不抽 `springai-code-tui-core`**：抽模块要迁移 202 个文件的模块归属并重排
`assemble()` 所在类，风险与工期都不小，而 desktop 依赖 code-tui 只是多带一个 TUI 的 jar
（约 10 MB，jlink 后影响可忽略）。抽 core 列为阶段 4 的可选清理项，触发条件写进 plan。

### 2. 线程模型（本设计最容易出错的地方）

```
Agent / Reactor / 工具线程
    ↓  事件
ConversationState（synchronized，事实 #5/#6）
    ↓  publish() —— 在调用线程同步回调（事实 #7）
DesktopUiListener.onUiChanged(bits)
    ↓  只做 dirtyBits |= bits，立即返回（不得 runLater、不得阻塞，事实 #9）
JavaFX AnimationTimer（约 60fps 拉取，不是事件推送）
    ↓  dirtyBits 非零 → drainPending() / 读快照 → 更新 UI → 清位
JavaFX Application Thread
```

要点：

- **绝不能**在 `onUiChanged` 里 `Platform.runLater`：流式 token 每 token 一次回调，
  逐条投递会把 FX 事件队列打爆（现有 TUI 的 `ui/update/UiUpdateCoordinator` 就是同一个问题的终端版解法）。
- 用户动作（发送、停止、审批）在 FX 线程发起，但 `agent.submit(...)` 与 `responder.respond(...)`
  放到后台线程执行（`CompletableFuture.runAsync`），避免同步段阻塞界面。
- `AnimationTimer` 每帧只 drain 一次，帧内渲染量不设上限（`ConversationState.drainPending()` 一次取走）。

### 3. 事件 → UI 映射

| `OutputLine.Kind` | 桌面呈现 |
|---|---|
| `USER` | 右对齐用户气泡 |
| `ASSISTANT` | 左对齐富文本（Markdown） |
| `TOOL_START` / `TOOL_OK` / `TOOL_FAIL` | 可折叠工具卡片（标题行 + 入参/输出折叠区），失败卡片红色边框 |
| `TODO` | 右侧计划面板（复用 `todoSnapshot()`） |
| `SUBAGENT_START` / `SUBAGENT_TOOL` / `SUBAGENT_END` | 工具卡片内缩进一层，或子 agent 树节点 |
| `DIFF` | diff 卡片：`+` 行绿底、`-` 行红底（原计划复用 `GitSnapshot` 取原文；该类已于 2026-12-11 删除，`Kind.DIFF` 通道当前无生产者，将来接 `/diff` 需重写取快照逻辑） |
| `ERROR` | 红色提示条 |
| `INFO` | 灰色系统行 |

> **后续变更（2026-12-12，工具调用展示）**：`TOOL_START` 不再是「一张卡」——连续调用折进一个
> 默认收起的分组，一次调用一行「动作 + 具体目标 + 状态」，`TOOL_OK`/`TOOL_FAIL` 并入该行；
> 行内不显示原始 JSON 入参，点一行才摊开该次调用的具体入参。取舍与实测见
> [2026-12-12-desktop-tool-group-design.md](2026-12-12-desktop-tool-group-design.md)。

流式生成中：`streaming()` 返回当前累积文本，每帧推给 WebView 的「生成中」节点替换；
`onTurnComplete` 时固化为一条 `ASSISTANT` 消息。

状态栏：`status()`（IDLE/THINKING/RUNNING_TOOL/RETRYING）、`activeTool()`、`retryLabel()`、
`quotaWaitDeadline()`、`isCompacting()`、`backgroundRunningCount()` 直接绑定。

### 4. 模态（权限 / 问询 / 计划）

复用 `ConversationState` 的 `modals` 队列，不新建队列：

1. `AnimationTimer` 每帧 `peekModal()`，非空且当前无弹窗 → 弹 JavaFX `Dialog`；
2. 用户选择后：`request.responder().respond(...)` → `removeModal(request)`（**恰好一次**，
   顺序固定，避免重复应答或漏移除）；
3. 弹窗展示期间不阻塞任何回调线程（事实 #9）；
4. 同一帧有多条请求时逐条消费，保证 `ParallelTasks` 下每个工具线程都能被应答。

### 5. 富文本渲染

**v1 选 WebView + HTML**：`javafx-web` 加载本地 HTML 骨架，事件增量追加节点。

理由：Markdown（含表格）、代码高亮、diff 着色在前端是成熟能力；若用 RichTextFX 需重写
`MarkdownRenderer`(389) + `MarkdownTable`(477) + `SyntaxHighlighter`(297) 共约 1100 行终端逻辑。
WebView 的代价是安装包增大约 30 MB、以及 WebKit 启动略慢（首屏约 200-400 ms）。

约束：

- HTML 与 JS 资源**打进 jar**，离线可用，不引用任何 CDN；
- 所有文本经 HTML 转义后再插入，禁止拼接未转义内容（模型输出可含 `<script>`）；
- 增量追加用 `engine.executeScript`，不整页 reload（否则滚动位置丢失、流式闪烁）。

**回退方案**：若 WebView 体积或性能不可接受，改 RichTextFX（纯 JavaFX，体积小），
但必须补齐 Markdown/表格/高亮的自绘实现——这条列为 plan 的可选分支，不阻塞主线。

### 6. 输入区与图片

- 输入：JavaFX `TextArea`（多行），中文 IME 由 JavaFX 原生支持；
  > **后续变更（2026-12-12）**：发送键改为**回车发送默认开**（`Enter` 发送、`Shift+Enter` 换行），
  > 输入卡片底部有开关，关掉即回到 `Enter` 换行 / `Ctrl+Enter` 发送。不挂 `onInputMethodTextChanged`——
  > 那个属性会顶掉 `TextInputControl` 的输入法通路，中文输入法下输入框打不进字（实测见 `ComposerPane` 注释）。
- 忙时提交：调用 `ConversationState.enqueue(msg, skill)` 排队，回合结束自动出队（复用 TUI 语义）；
- 图片：拖拽 / 剪贴板粘贴 → `ImageAttachmentDetector`（已有 230 行）识别 → 复用现有视觉输入链路；
- 斜杠命令：输入框前缀 `/` 触发补全列表，命令集合从现有 `CodeTuiView` 的解析逻辑中抽出常量表复用。

### 7. 打包

- `jpackage`（JDK 17 自带）+ `jlink` 裁剪运行时，产物 `msi`（另可选 `exe`）；
- JavaFX 需 `javafx-jmods` 参与 `--module-path`；`javafx-web` 一并打入；
- 安装包预估 90-120 MB（含 WebView）；
- 日志目录沿用 `~/.codetui/logs/`，与 TUI/headless 一致，便于统一排查；
- 图标、版本号、厂商信息走 jpackage 参数，版本取 `project.version`。

### 8. 淘汰的备选及理由

| 备选 | 否决理由 |
|---|---|
| **B. 本地 Web（Boot + WebSocket + 前端）** | UI 生态最好，但要在 Maven 仓库里引入 npm/TS 构建链，与仓库「纯 Java 教学」定位直接冲突；且「桌面应用」还要再套 Tauri/Electron 外壳，反而变成方案 C |
| **C. Tauri/Electron + Java sidecar** | 三语言栈（Java + Rust/Node + TS），打包与调试链路最长，单人维护成本不可接受 |
| **D. Compose Multiplatform Desktop** | 引入 Kotlin 工具链；与 `maven.compiler.release=17` 的纯 Java 约束冲突 |
| **E. 只修 TUI / 换 Lanterna / 优化 Windows Terminal** | 治标：行内差分渲染的固有问题（非 TTY 不可用、重绘错位）换库也难根治，且用户已明确「体验极差」 |
| **F. RichTextFX 替代 WebView** | 体积小，但需重写约 1100 行 Markdown/表格/高亮逻辑；保留为 WebView 不可行时的回退分支 |

## 分阶段范围

| 阶段 | 内容 | 预估 |
|---|---|---|
| 0 | 模块骨架、root pom 注册、JavaFX 空窗口、复用 `assemble()` 跑通一次 submit | 3-5 天 |
| 1（MVP） | 对话流、工具卡片、输入/停止、权限弹窗、模型下拉、状态栏 | 2-3 周 |
| 2 | Markdown/代码高亮/diff、todo 面板、子 agent 视图、后台任务面板、会话列表与恢复 | 2-3 周 |
| 3 | 图片拖拽粘贴、斜杠命令补全、思考设置面板、快捷键、hooks 提示 | 1-2 周 |
| 4 | jpackage 打包、图标、首次启动引导、抽 `-core` 模块（可选） | 3-5 天 |

## 测试策略

| 层 | 用例要点 |
|---|---|
| `DesktopSessionBridgeTest`（纯 JVM） | 脏位累积与清位；`OutputLine` 按 Kind 分组；模态「peek → respond → remove」恰好一次；忙时提交走 `enqueue` 而非直接 `submit` |
| `MarkdownHtmlRendererTest`（纯 JVM） | HTML 转义（`<script>`、`&`、引号）；代码块围栏；表格；diff 行着色标记；空输入 |
| `DesktopUiListenerTest` | 回调内不产生任何 JavaFX 调用（用桩验证只置位）；异常不向外抛 |
| 装配冒烟 | 复用 `assemble()` 后能拿到非 null `agent`；无 key 时返回 null 且不启动窗口 |
| 真机冒烟（`@EnabledIfEnvironmentVariable(DEEPSEEK_API_KEY)`） | 启动 → 发一句 → 收到 token → `onTurnComplete` → 正常退出；不硬编码 key |
| UI 层 | 不做 TestFX 自动化（成本高于收益），改用人工冒烟清单（见 plan 附录） |

## 影响面与风险

**影响面**

- 根 `pom.xml` 新增一个 `<module>`；`springai-code-tui` 的 pom 不变（被 desktop 依赖）；
- TUI / headless 代码零改动，既有全量测试应保持全绿（这是本设计的验收硬线）；
- 新增构建产物与依赖（JavaFX、WebView），CI 若跑全量测试需容忍新增模块的编译时间。

**风险**

| 风险 | 处置 |
|---|---|
| `ConversationState` 的 `TerminalWidth` 在桌面端被间接调用（`takeCompleteStreamingLines`） | 桌面端只调 `streaming()` 与 `drainPending()`，不调切行方法；后续抽 core 时把它换成通用宽度工具 |
| 流式 token 高频导致界面卡顿 | AnimationTimer 拉取 + 单帧批量 drain，禁止逐事件 runLater |
| 模态应答重复或漏应答 → 工具线程永久 park | bridge 层封装「respond + remove」原子步骤，并有单测钉死恰好一次 |
| WebView 体积与首屏延迟 | 列为可接受代价；回退分支 RichTextFX 已在 spec 记录 |
| 中文 IME 在 JavaFX 的兼容性 | 阶段 3 专项验证（Windows 微软拼音 + 搜狗） |
| JavaFX 版本与 JDK 17 的匹配 | 锁 JavaFX 21 LTS（支持 JDK 17+）；不用 23+（要求 JDK 21+） |
| 打包后 `~/.codetui` 路径与工作目录语义变化 | 启动器显式设置工作目录为用户选择的项目目录，与 TUI 的 `user.dir` 语义对齐 |

## 后续文档

- 实施计划：`docs/superpowers/plans/2026-12-10-code-tui-desktop-ui.md`
- 既有 TUI 架构索引：`springai-code-tui/docs/implementation-map.md`
