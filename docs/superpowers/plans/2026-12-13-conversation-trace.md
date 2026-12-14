# 实施计划：对话执行追踪（一期）

对应设计：`docs/superpowers/specs/2026-12-13-conversation-trace-design.md`

## 任务 1：事件模型与记录器（core）

先写 `TraceRecorderTest`（红：类不存在），再实现：

1. `agent/trace/TraceStage.java`：枚举 + 中文标签 + 一句话说明。
2. `agent/trace/TraceEvent.java`：`record(seq, stage, classMethod, summary, input, output,
   startMillis, durationNanos, status)`，含 `instant(...)` / `span(...)` 工厂。
3. `agent/trace/TraceText.java`：`truncate(s, max)`（默认 2048，补 `…`）。
4. `agent/trace/TurnTrace.java`：`record(turnId, events)`，`totalMillis()`、`count(stage)`。
5. `agent/trace/TraceRecorder.java`：`startTurn(turnId)`、`add(TraceEvent)`、`snapshot()`；
   线程安全（reactor 线程与 agent 线程都写）；上限 2000 事件，超限记一条截断提示。

测试：序号递增、上限截断、snapshot 快照隔离、按阶段计数、总耗时。

## 任务 2：监听器装饰器（core）

先写 `TracingAgentListenerTest`，再实现 `agent/trace/TracingAgentListener.java`：

- 所有回调**转发给 delegate**（装饰器不得改变对话行为），同时按 §4.2 记录事件。
- 工具耗时：`onToolStarted` 记开始时刻（按工具名），`onToolFinished` 出 span。
- 思考聚合：`onReasoningToken` 只累加字符与起止；在 `onToolStarted` / `onAssistantToken` /
  `onTurnComplete` 处 flush 成一条 `REASONING` 事件（**不逐 token 记**）。
- `onTurnStarted` → `recorder.startTurn(turnId)`；`onError` → `ERROR` 事件。

## 任务 3：模型调用装饰器（core）

先写 `TracingChatModelTest`（用桩 `ChatModel` 返回固定 `Flux`），再实现：

- `TracingChatModel implements ChatModel`：`call` / `stream` 各记一条 `MODEL_REQUEST`（含耗时、
  消息数、模型名、usage 摘要）；流式首个增量记 `FIRST_TOKEN`（TTFT）。
- **必须转发 `getOptions()` / `getDefaultOptions()`**（见 `UsageRecordingChatModel` 的教训）。
- 流式用 `Flux.defer` 起算 + `doOnTerminate`/`doOnCancel` 收口（`doFinally` 会晚于下游完成）。
- `TracingProvider implements LlmProvider`：照 `UsageRecordingProvider` 的形状，把
  `chatModel()` 包成 `TracingChatModel`（幂等缓存）。

## 任务 4：装配（core）

1. `CodeTuiApplication.assemble(...)`：创建 `TraceRecorder`，`wrap(...)` 加一个 recorder 参数
   （`UsageRecordingProvider(StreamIdleTimeoutProvider(TracingProvider(provider, recorder)))`）。
2. `CodingAgent` 的 listener 参数改为 `new TracingAgentListener(listener, recorder)`。
3. `Assembled` 增加 `TraceRecorder trace()` 字段（唯一构造点在 `assemble`，无测试构造它）。

## 任务 5：追踪文件（desktop）

先写 `TraceStoreTest`，再实现 `desktop/trace/TraceStore.java`：

- `save(sessionId, TurnTrace)`：`~/.codetui/desktop/trace/<sessionId>/<turnId>.jsonl`，
  一行一个事件；手写最小 JSON 转义（引号/反斜杠/换行/控制字符）。
- `load(sessionId)`：按 turnId 升序读回全部回合；坏行跳过（不因一行坏掉整份）。
- 写失败只记 WARN，绝不抛给调用方。

## 任务 6：追踪面板（desktop）

1. `desktop/view/TracePanel.java`：`VBox` + 回合选择 + 汇总行 + `ScrollPane` 时间线卡片；
   `offer(TurnTrace)` 追加/刷新，`setTurns(List<TurnTrace>)` 换会话时重载。
2. `desktop/view/TraceRow.java`：把 `TraceEvent` 格式化成一行文字（纯函数，可单测）：
   `10:23:41.203 · 模型请求 · 312 ms · TracingChatModel#stream`。
3. `TopBar` 增加 `⏱ 追踪` 开关（`setOnTrace`）；`DesktopLauncher` 把 `TracePanel` 放到
   `main.setRight(...)`，开关控制显隐。
4. `DesktopController`：回合结束（idle 边沿）时 `trace().snapshot()` → `TraceStore.save` +
   `tracePanel.offer`；换会话时 `tracePanel.setTurns(TraceStore.load(sessionId))`。

## 任务 7：验证

1. `mvn -pl springai-code-tui test -Dtest='Trace*,Tracing*'`（`Trace*Test` 匹配不到 `Tracing*` 开头的用例）、
   `mvn -pl springai-code-tui-desktop -am test`。
2. 冒烟：`--smoke` 额外输出「追踪事件数=」（证明采集链路真的跑起来）。
3. 真机：发一句「介绍下自己」，打开追踪面板应看到
   输入 → 模型请求 → 首 token →（思考）→ 回复 的顺序，耗时字段非 0。

## UI 调整（2026-12-14）

一期按本计划交付后，入口与显示范围按 `docs/superpowers/specs/2026-12-14-trace-current-turn-design.md`
调整：追踪入口从顶栏移到输入区 ⏱ 按钮，面板去掉回合下拉，只显示当前这一轮；采集与存档格式不变。

## 约束

- 不改会话 JSON 格式；不改 `CodingAgent` 的调用链（只换 listener 包装）。
- 追踪任何一环失败都不能影响对话（记录器吞异常、写盘失败只 WARN）。
- 逐 token 不落事件；单回合 ≤ 2000 事件、单字段 ≤ 2048 字符。
