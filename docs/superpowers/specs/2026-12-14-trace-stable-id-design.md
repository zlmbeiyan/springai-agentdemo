# 追踪稳定 ID：跨重启唯一的 traceId

- 日期：2026-12-14
- 状态：已实施
- 用户诉求：「输入框每次发送消息时生成一个唯一 ID，执行追踪信息都关联到这个 ID」；修复「应用重启后历史对话的执行追踪丢失」

## 已核准的事实（含证据）

1. **丢因一（覆盖）**：`TraceStore.save` 用 `<turnId>.jsonl` 命名（`TraceStore.java:60`）；turnId 来自 `CodeTuiApplication.TURN_IDS`（静态 `AtomicLong`，`:80`），JVM 重启归零 → 新回合 `1.jsonl` 覆盖旧文件。`ReasoningLog.save` 用 `countTurns+1`（`:43-45`）所以不覆盖。
2. **丢因二（无入口）**：`HistoryReplay.toReplayLines` 的 USER 行用 2 参构造器，turnId=-1（`HistoryReplay.java:66-67`）；渲染器只在 turnId>=0 输出 `data-turn-id`，历史消息不挂按钮。
3. **框架落库不可指定 id**：`SessionMemoryAdvisor.before()` 自己生成 `SessionEvent.id`；`REQUEST_EVENT_ID_CONTEXT_KEY`（值 `chat_memory_request_event_id`）是**回写**给下游，不是让调用方指定（javap 反编译确认）。故「把 traceId 写进会话 USER 事件」不可行。
4. **可用现成信息**：`TraceEvent.INPUT` 的 `input` 字段存用户原文（`TraceEvent.point`，`TraceEvent.java:45-55`）；`TraceStore` 已按 `<sessionId>/` 分目录。
5. **回合唯一入口**：`DesktopController.submitNow`（`:540`）是唯一发起 `onTurnStarted` 的外部路径，排队出队（`:664`）也经它；插话/goal 不产生新回合。

## 设计

### traceId 生成

- 在 `DesktopController.submitNow()` 生成 `long traceId = TraceIds.next()`。
- `TraceIds`（桌面端新类）：`System.currentTimeMillis() * 1000 + 进程内序号 % 1000`，保证：
  - 跨重启唯一（时间戳基数只增不减，除非系统时钟回拨）；
  - 同毫秒内多回合不撞（后缀）；
  - 单调递增 → 目录按文件名排序即时间顺序。
- 不用 UUID：需保持 `long`，避免改 `TraceStore`/`Toggle` 的类型；且文件名要短。

### 存档命名

- `TraceStore.save(sessionId, trace, traceId)`：文件名 `<traceId>.jsonl`。
- `load/loadLatest/loadTurn` 不变（按文件名数值排序/过滤），读回的 `TurnTrace.turnId()` 即 traceId。
- `save` 保留旧重载委托（`traceId = trace.turnId()`）供既有测试，但生产路径显式传 traceId。

### 回放挂按钮

- `DesktopController.replayIfResumed` 读 `TraceStore.load(sessionId)`，转成 `ReplayTurn(traceId, 用户原话)`
  交给 `state.replayHistory(messages, header, restoredGoal, traces)`。
- `ConversationState.replayHistory` 用 `HistoryReplay.pairTraceIds` 算出「每个真实回合一个号」的表
  （未配对为 -1），再交给 `toReplayLines` **按位**取号；插话与 goal 合成消息不占位
  （判定与 `HistoryReplay.userTurns` 一致）。
- `OutputLine.withTurnId(long)`（record 不可变，返回副本）。

#### 配对规则：右对齐 + 原文相符（2026-12-14 修正）

实测反例（用户截图）：同一会话里 8 条用户消息、磁盘上 5 份存档（前 3 轮发生在追踪上线之前）。
原先「第 N 条消息 ↔ 第 N 份存档」的左对齐让整批配对右移，结果是 4 条一模一样的「你是谁」
每条都挂着按钮、点哪条都显示同一轮——按钮指向的是别人的存档。

- 右对齐：偏移 = `真实回合数 - 存档数`（负值取 0）。依据是存档只覆盖最近的回合。
- 原文校验：该轮存档的 `INPUT` 事件入参（`TraceStore.userText`）与历史消息剥掉 skill 前缀 /
  贴图引用块后的原文逐位比较，不等就留 -1。
- 不猜：存档没记原文、文本对不上、存档比消息多——一律不挂按钮。

### 旧存档迁移成 traceId 命名

早期版本按进程内 turnId 命名（`1.jsonl`、`2.jsonl`）：重启后新回合又从 1 开始会覆盖旧档，
而且这批号与 traceId 键空间重叠（气泡上无法区分实时号与存档号）。`TraceStore.load` 读取时
顺手迁移：新号 = 该回合首个事件 `startMillis × 1000`（同毫秒多轮则递增避让），文件内容原样
复制，随后删除旧名。读不出时间戳的老档保留原文件、不再展示（`TraceIds.isTraceId` 过滤）。

### 实时气泡也要换号

气泡的 `data-turn-id` 就是要读的存档文件名，所以**实时**用户行也得带 traceId；但核心只会
在 `onUserMessage` 里填自己的进程内 turnId。故桌面端在 drain 时换号
（`DesktopController.TraceRetag`）：

- 只换 `Kind.USER` 且 `turnId >= 0` 的行（其他行本来就不挂按钮）。
- 判据是「这个号不是 traceId」——迁移保证存档键全是 traceId，于是「大号 ⇒ 回放行、
  小号 ⇒ 本回合」是键空间的不变量。曾用「本次回放用过的号集合」，集合一旦没填上
  （装配失败、换会话时序）就会把整批历史行改成当前回合的号，正是上面那起混乱的成因之一。
- 没有可换的行返回原列表，不复制（每帧都走这条路径）。

### 汇总栏不印 traceId

存档按 traceId 命名，`TurnTrace.turnId()` 读回来就是那串毫秒编码；面板原先印「回合 N」，
换成 traceId 后变成「回合 1765824000123」。改为印该回合最早事件的时刻（`起始 HH:mm:ss`），
既能区分回合，又与对话里「本轮 · … · 14:23」那行同口径。

### 保留 turnId

- `CodingAgent` 的进程内 `turnId` 不动（事件过滤、迟到判定照旧）。traceId 只用于追踪存档与按钮定位，两者解耦。
- 换号发生在桌面端 drain 之后、写屏之前；核心的 `OutputLine` 语义不变。

## 非目标

- 不改会话 JSON 格式、不改 Spring AI 落库。
- 不跨重启持久化 `TURN_IDS`（turnId 仍进程内）。
- 不做父子 span/瀑布图。

## 验证

- 先红后绿：`TraceIdsTest`（单调递增、跨「重启」模拟不撞、旧 turnId 号不被当成 traceId）、
  `TraceStoreTest.saveUsesExplicitTraceId`（文件名 = traceId）、`TraceStoreTest.legacyFilesAreMigratedToTraceIds`
  （老档改名、旧文件删除、内容不变）、`HistoryReplayPairingTest`（右对齐 + 原文校验 6 例，
  含用户现场「8 条历史 / 5 份存档」的形状）、
  `ConversationStateTest.replayAssignsTraceIdsByRealUserTurn`（插话不占位）、
  `DesktopControllerTraceTagTest`（实时行换号、回放行不动、空列表不复制）。
- 变异测试：把 `pairTraceIds` 的右对齐改成左对齐，`HistoryReplayPairingTest` 立刻 2 例变红
  （`expected: [-1, -1, t0, t1] but was: [-1, t1, -1, -1]`），证明用例真的盯着「不串号」。
- 桌面端全量 154/154 绿；core `ConversationStateTest` 38/38、`HistoryReplayTest` 37/37、
  `HistoryReplayPairingTest` 5/5、`CodeTuiApplicationTurnIdTest` 1/1 绿。
- core 全量里仅 `HookExecutorTest.timeoutKills`、`ToolEventCallbackHooksTest` 的 `@TempDir`
  清理失败（Windows 文件占用），与本改动无关，单跑同样复现。
