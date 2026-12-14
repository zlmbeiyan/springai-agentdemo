# 实施计划：追踪稳定 traceId

对应设计：`docs/superpowers/specs/2026-12-14-trace-stable-id-design.md`

## Task 1：TraceIds 生成器（desktop）（已完成）

- [x] `TraceIdsTest`：连续取号严格递增；模拟「重启」（固定时间基准）后新号大于旧号；同毫秒内不撞。先红后绿。
- [x] `TraceIds`：`next()` = `System.currentTimeMillis() * 1000 + seq % 1000`；`next(long nowMillis)` 包内测试钩子。

## Task 2：TraceStore 支持显式 traceId（desktop）（已完成）

- [x] `TraceStoreTest.saveUsesExplicitTraceId`：`save(session, trace, 5000L)` 后 `loadTurn(session, 5000L)` 命中、`loadTurn(session, 1L)` 落空。先红后绿。
- [x] `save(sessionId, trace, traceId)` 用 traceId 命名；旧两参重载委托 `trace.turnId()`（既有测试与历史存档继续可用）。

## Task 3：OutputLine.withTurnId + 回放注入（core）（已完成）

- [x] `ConversationStateTest.replayAssignsTraceIdsByRealUserTurn`：两条真实用户消息 + 一条插话，传 traceIds=[101,102]，
      插话行 -1、两条真实用户行分别 101/102。先红后绿。
- [x] `OutputLine.withTurnId(long)`；`replayHistory(..., List<Long> traceIdsByTurn)` 重载，旧三参委托空列表。
- [x] `HistoryReplay.toReplayLines(messages, traceIdsByTurn)`：只给真实用户回合配号（插话 / goal 合成不占号）。

## Task 4：接线（desktop）（已完成）

- [x] `submitNow` 生成 `currentTraceId = TraceIds.next()`；回合结束 `TraceStore.save(sessionId, trace, currentTraceId)`。
- [x] 回合结束的面板刷新改为按 `currentTraceId` 比对 `traceToggle.shownTurnId()`（原来比的是内存快照的 turnId）。
- [x] `showTraceForTurn(traceId)`：磁盘优先；仅当 `traceId == currentTraceId`（本回合还没落盘）才用内存快照兜底。
- [x] `replayIfResumed`：`TraceStore.load(sessionId)` 取号表，除传给 `replayHistory` 外，还记进 `replayTraceIds`。
      旧版本的存档（按进程内 turnId 命名，与本进程新回合撞号）经 `TraceIds.isTraceId` 判为 `-1`，
      不挂按钮、不进 `replayTraceIds`——`TraceIdsTest.legacyTurnCounterIdsAreNotTraceIds` 先红后绿。
- [x] **实时气泡换号**（计划外，实现时发现缺一环）：核心只给 USER 行填进程内 turnId，
      而气泡的 `data-turn-id` 必须等于存档文件名。新增 `DesktopController.TraceRetag`：
      把「非回放」的 USER 行换成本回合 traceId（回放行识别方式在 Task 6 里换成了键空间判定，
      当初的「回放号集合」会被时序击穿）。`DesktopControllerTraceTagTest` 3 例先红后绿。
- [x] **面板汇总栏不印 traceId**（计划外，实现后暴露）：存档按 traceId 命名，读回后
      `TurnTrace.turnId()` 就是那串毫秒编码，原样印出来是「回合 1765824000123」。
      改为「起始 HH:mm:ss」——既能区分回合，又能和对话里「本轮 · … · 14:23」对上。

## Task 5：验证与收尾（已完成）

- [x] `DesktopControllerTraceTagTest` 3 例先红（`expected: <1765824000123> but was: <7>`）后绿；
      `TraceIdsTest.legacyTurnCounterIdsAreNotTraceIds` 先红（缺方法，编译失败）后绿。
- [x] 桌面端全量 152/152 绿；core `ConversationStateTest` 38/38、`HistoryReplayTest` 37/37、
      `CodeTuiApplicationTurnIdTest` 1/1 绿；`mvn -DskipTests package` 通过、`git diff --check` 干净。
- [x] core 全量 1984 例中仅 `HookExecutorTest.timeoutKills` / `ToolEventCallbackHooksTest.…` 两个用例
      报 `@TempDir` 清理失败（Windows 文件占用，`java.nio.file.FileSystemException`），与本改动无关。
- [x] spec 补「traceId 与 turnId 的分工」「气泡 id 的两条来源」「面板汇总栏」。

## Task 6：重进会话追踪串号（用户实测，已完成）

现场：同一会话历史 8 条用户消息、磁盘 5 份存档（前 3 轮早于追踪上线），重进会话后 4 条
一模一样的「你是谁」每条都挂按钮、点哪条都显示同一轮。Task 4 的「按序配号 + 回放号集合」
两个假设在这里同时失效。

- [x] 先写 `HistoryReplayPairingTest`（右对齐 / 文本不符 / 存档更多 / 插话不占位 / 空原文 / 用户现场形状 6 例）。
- [x] `HistoryReplay.pairTraceIds`：偏移 = `真实回合数 - 存档数`，逐位比对 `ReplayTurn.userText`
      与历史用户原文（同口径剥 skill 前缀与引用块），不符即 -1。
- [x] `toReplayLines` 改为**按位**取号（取不到也前进），避免「取到一个才前进」造成的整体错位。
- [x] `ConversationState.replayHistory` 四参改成 `List<ReplayTurn>`（`List<Long>` 与它擦除后同签名）。
- [x] 变异测试：把偏移改成 0（左对齐），2 例立刻红（`expected: [-1, -1, t0, t1] but was: [-1, t1, -1, -1]`）。
- [x] `TraceStore` 迁移旧档（`1.jsonl` → `startMillis × 1000`），旧名删除、内容原样复制；
      迁不动的老档保留文件但不展示，并如实 WARN（`legacyFileWithoutTimestampIsHidden` 捕获断言）。
- [x] 换号判据换成 `TraceIds.isTraceId`（键空间不变量），删掉会失效的 `replayTraceIds` 集合。
- [x] 桌面端全量 154/154 绿、`mvn -DskipTests package` 通过、`git diff --check` 干净。
