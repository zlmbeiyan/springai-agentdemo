# 修复：重连后 turnId 归零导致追踪错乱

- 日期：2026-12-14
- 状态：已实施
- 用户报告：「两条用户消息相同时执行追踪会错乱；两条消息执行追踪显示的信息相同，点击另一条应该打开另一条，现在会直接关闭」

## 根因（已确认）

截图证据：第一条「介绍下自己」因免费额度用尽报错并触发「正在按新设置重新连接模型」，
第二条「介绍下自己」是重连后发的；面板显示「回合 1」，两条追踪内容相同。

- `CodeTuiApplication.assemble()` 每次都 `new AtomicLong()` 作为回合计数器（`activeTurnId`）。
- 重连/换 Key/换模型会重新 assemble → 计数器归零 → 两条消息都拿到 `turnId=1`。
- 后果一：`TraceStore.save` 按 `<turnId>.jsonl` 写，第二条覆盖第一条 → 两条追踪信息相同。
- 后果二：两条用户气泡的 `data-turn-id` 都是 `"1"`，`TraceToggle` 把点第二条判为「同一条再点」→ 直接关闭。
- 「文本相同」是表象：真正条件是**跨重连的两条消息**；文本相同让用户注意到「点另一条怎么关了」。

## 修复

1. **进程级计数**（core）：`CodeTuiApplication` 加 `static final AtomicLong TURN_IDS` 与
   `nextTurnId()`；`assemble()` 把 `TURN_IDS` 直接传给 `CodingAgent`（它自己 `incrementAndGet()`）。
   重连再装配不再归零。注释写明「0 保留给无回合，不跨重启持久化」。
2. **类型失配**（desktop）：`conversation.html` 的 `setActiveTrace` 用 `===` 比较
   `getAttribute`（字符串）与 Java 传入的数字，永远 false → 按钮高亮不生效。统一 `String()` 再比。
3. **回归测试**：
   - `CodeTuiApplicationTurnIdTest`（先红后绿）：连续取号严格递增、重连后不归零。
   - `TraceToggleTest.identicalTextMessagesStillSwitchBecauseTurnIdsDiffer`：两条相同文本、
     turnId 1/2，点第二条是切换而非关闭——直接对应用户场景。

## 非目标

- turnId 不跨进程重启持久化：重启后回放的历史消息不带 turnId、不挂追踪按钮，无串位风险。
- 不改 JSONL 格式、存档目录、采集链路。

## 验证

core 相关 38/38、桌面端 121/121 绿；打包与 diff 检查通过。
