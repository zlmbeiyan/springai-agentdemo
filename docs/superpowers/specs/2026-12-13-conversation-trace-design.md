# 对话执行追踪（面向初学者的可视化链路）

日期：2026-12-13
状态：一期实施中（计划见 `docs/superpowers/plans/2026-12-13-conversation-trace.md`）

## 1. 目标

让初学者在桌面端**按单次对话**看清 agent 后台到底做了什么：

- 一条时间线，覆盖：对话输入 → 模型请求 → 首 token → 思考过程 → 工具调用 → 审批等待 →
  压缩/重试 → 回复收尾。
- 每个步骤标注**类名#方法名**、输入/输出摘要、耗时、状态，并配一句中文说明。
- 严格按发生顺序排列，能看出「谁在等谁」。

## 2. 非目标

- **不做字节码插桩**（ByteBuddy / java agent）。理由见 §4.3。
- ~~不展示完整的原始 payload（对话全文、文件内容）。默认只留摘要，且硬截断。~~
  （2026-12-14 用户要求记录模型请求/回复/工具内容，默认折叠、点击展开，见
  [`2026-12-14-trace-content-detail-design.md`](2026-12-14-trace-content-detail-design.md)）
- 不做火焰图 / 性能剖析；不做跨会话聚合分析。
- 不改会话 JSON 格式（沿用 `ReasoningLog` 的旁挂存档先例）。

## 3. 已核准的事实依据

- **监听器接缝已很完整**：`agent/seam/AgentListener.java` 有 24 个回调
  （`onTurnStarted` / `onUserMessage` / `onReasoningToken` / `onToolStarted` / `onToolFinished` /
  `onPermissionRequested` / `onQuestionAsked` / `onCompactionStarted|Finished|Failed` /
  `onRetryScheduled` / `onTurnComplete` / `onError` …），**但签名里没有任何时间参数**，
  也没有「模型请求/响应」事件。
- **模型调用可插拔**：`LlmProvider` 装饰链已有两个先例——`UsageRecordingProvider`
  （把 `chatModel()` 包成 `UsageRecordingChatModel`）与 `StreamIdleTimeoutProvider`，
  装配点 `CodeTuiApplication.wrap(...)`（`CodeTuiApplication.java:298-299`）。
  照抄这个模式即可拿到「请求消息数、模型、首 token 时刻、usage、异常」，**不需要动 `CodingAgent`**。
- **`ChatModel` 装饰器有现成模板**：`UsageRecordingChatModel` 已经示范了必须转发
  `getOptions()`（否则 provider 强转家族 options 会 `ClassCastException`）、
  以及流式必须用 `doOnTerminate`/`doOnCancel` 而非 `doFinally` 才能在下游完成前收口。
- **输出行没有时间戳**：`ConversationState.OutputLine(String text, Kind kind, String toolName, String raw)`
  ——时间只能由记录器在回调发生处打点，**不能**用 UI 采集时刻（桌面 tick 是 16ms 帧粒度）。
- **旁挂存档有先例**：`ReasoningLog` 把每回合思考写到
  `~/.codetui/desktop/reasoning/<sessionId>/<turn>.txt`，重放时按用户轮次注入；
  追踪文件照同一形状放 `~/.codetui/desktop/trace/<sessionId>/<turn>.jsonl`。
- **桌面端布局留了口子**：`DesktopLauncher` 是 `BorderPane`（左 sidebar / 中对话 / 下状态+输入），
  右侧加一个可折叠面板不需要动现有结构。

## 4. 设计

### 4.1 事件模型（core：`agent/trace/`）

```java
enum TraceStage { INPUT, MODEL_REQUEST, FIRST_TOKEN, REASONING, TOOL, APPROVAL, COMPACT, RETRY, RESPONSE, ERROR }

record TraceEvent(long seq, TraceStage stage, String classMethod, String summary,
                  String input, String output, long startMillis, long durationNanos, String status)
```

- `classMethod` 用 `类#方法` 形式（如 `TracingChatModel#stream`），这是「程序内部调用了谁」的答案。
- `summary` 是给初学者看的一句话（硬截断 2048 字符）；`input`/`output` 是**详情**
  （硬截断 32768 字符，详见 [`2026-12-14-trace-content-detail-design.md`](2026-12-14-trace-content-detail-design.md)）。
- `startMillis` 用于时间线排序与墙钟显示，`durationNanos` 是真实跨度（`System.nanoTime`）。

`TraceRecorder`：线程安全（reactor 线程与 agent 线程都会写），按回合收集，`snapshot()` 产出
`TurnTrace(turnId, events)`；硬上限 2000 事件/回合，超了丢弃并补一条「已截断」提示。

### 4.2 采集点（一期 8 处，全部落在既有接缝上）

| 阶段 | 采集位置 | 拿到什么 |
| --- | --- | --- |
| 输入 | `TracingAgentListener#onUserMessage` | 用户原话（截断） |
| 模型请求 | `TracingChatModel#stream/call` | provider 模型、消息条数、工具数、总耗时 |
| 首 token | 同上（首个增量） | TTFT——初学者最直观的「模型多久开始说话」 |
| 思考 | `TracingAgentListener#onReasoningToken` 聚合 | 字数 + 起止（**不逐 token 记事件**） |
| 工具 | `onToolStarted` / `onToolFinished` | 工具名、入参摘要、输出摘要、成败、耗时 |
| 审批 | `onPermissionRequested` / `onQuestionAsked` | 等待用户的是什么（解释「为什么卡住」） |
| 压缩/重试 | `onCompactionStarted|Finished` / `onRetryScheduled` | 上下文压缩与重试的时机 |
| 收尾 | `onTurnComplete` / `onError` | 回合总耗时、错误原因 |

### 4.3 为什么不做字节码插桩

- 初学者要的是「这一步在干嘛」，不是 500 个真实方法调用。手工打点的 8 个语义步骤信息密度更高。
- 插桩会进热路径：流式 token 每秒上百次回调，插桩的开销与日志噪音都不可控。
- 引入 java agent 会把打包（jpackage）与启动脚本全部复杂化，收益不匹配。

### 4.4 性能与体积红线

- **逐 token 不落事件**：思考与正文只在聚合后各记一条（字数 + 起止）。
- 单回合 ≤ 2000 事件；`summary` ≤ 2048 字符、`input`/`output` ≤ 32768 字符
  （截断加 `…`，详情另标原文长度）。
- 写盘只在回合结束做一次（JSONL），不在热路径上做 IO。
- 追踪失败绝不影响对话：记录器内部吞异常，`TraceStore` 写失败只记 WARN。

### 4.5 存储

`~/.codetui/desktop/trace/<sessionId>/<turnId>.jsonl`，每行一个 `TraceEvent`。
与 `ReasoningLog` 同构：按会话分目录、按回合分文件，删除会话时一起清。
行格式手写 JSON（含最小转义），不引新依赖（桌面端目前没有 Jackson 使用先例）。

### 4.6 UI（桌面端）

> 2026-12-14 调整：入口改为输入区旁 ⏱ 按钮，面板去掉回合选择、只显示当前回合（见
> `2026-12-14-trace-current-turn-design.md`）。下列一期 UI 描述保留为历史记录。

- 顶栏加 `⏱ 追踪` 开关，右侧滑出 `TracePanel`（`BorderPane#setRight`）。
- 面板顶部：回合选择（`ComboBox`，默认最新）+ 汇总（总耗时 / 模型调用次数 / 工具次数）。
- 主体：时间线卡片，每张卡 = 时间戳 + 阶段徽章 + `类#方法` + 耗时 + 一句话摘要，
  点开看输入/输出摘要。
- 回合结束时自动刷新到最新回合；切换会话时从磁盘重载该会话的历史追踪。

## 5. 分期

| 期 | 内容 | 状态 |
| --- | --- | --- |
| 一期 | 事件模型 + 记录器 + 两个装饰器 + 8 个采集点 + JSONL + 右侧时间线面板 | 本次实施 |
| 二期 | 父子 span 树（瀑布图）、组装提示词阶段、子 agent/后台任务分支、点击步骤定位到对话、失败与重试的依赖连线 | 未开始 |
| 三期（可选） | 与插桩结合的「深度模式」 | 不做 |

## 6. 风险

- **隐私**：追踪文件含模型请求全文、回复与工具内容，只落本机 `~/.codetui/desktop/trace/`；
  字段上限与折叠展示见 [`2026-12-14-trace-content-detail-design.md`](2026-12-14-trace-content-detail-design.md)。
- **时序准确性**：所有时间戳必须来自回调发生处的 `nanoTime`，不能采 UI 帧时刻。
- **并发分支**：子 agent / 后台任务会并发产生事件，一期只保证主干顺序（单线程段），
  分支在二期用 `spanId/parentId` 表达。
- **初学者信息过载**：默认只显示 8 个主干阶段，细粒度内容折叠在卡片里。
