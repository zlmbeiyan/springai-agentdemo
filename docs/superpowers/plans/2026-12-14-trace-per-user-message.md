# 实施计划：追踪按钮挂到用户消息气泡右侧

对应设计：`docs/superpowers/specs/2026-12-14-trace-per-user-message-design.md`
取代：`2026-12-14-trace-current-turn.md`（输入区按钮方案——用户口述修正）

## Task 1：OutputLine 透传 turnId（core）（已完成）

- [x] 先测：`ConversationStateTest.userLineCarriesTurnId` 断言 `onUserMessage(7,…)` 的 USER 行 `turnId()==7`、其余行 -1、旧构造器填 -1；先见红（方法不存在）。
- [x] `OutputLine` 末尾加 `long turnId`，保留 2/4 参构造器（填 -1），`onUserMessage` 用 5 参构造器。
- [x] core `ConversationStateTest` 37/37 绿。

## Task 2：渲染器输出 data-turn-id（desktop）（已完成）

- [x] 先测：`MarkdownHtmlRendererTest.userMessageExposesTurnIdForTraceButton` 断言实时 USER 行含 `data-turn-id="7"`、历史（-1）不含；先红后绿。
- [x] `MarkdownHtmlRenderer.toHtml(OutputLine)` 对 USER + turnId>=0 输出专属 HTML（其他 kind 走原路径）。

## Task 3：JS 注入按钮 + 动作队列（desktop）（已完成）

- [x] `conversation.html` 的 `enhance()` 给 `.msg.user[data-turn-id]` 注入 ⏱ 按钮（绝对定位气泡右侧、hover 显形，CSS 同步）。
- [x] `window.__traceActions` 队列 + 点击压 turnId。
- [x] `ConversationView.takeTraceActions()` 仿 modal 队列；`traceButtons()` 冒烟探针。

## Task 4：Controller 消费动作 + TraceStore 按 turnId 读（desktop）（已完成）

- [x] 先测：`TraceStoreTest.loadTurnReadsOnlyRequestedTurn`（命中/不存在）；先红后绿。
- [x] `TraceStore.loadTurn(sessionId, turnId)` 复用 `load()` 过滤。
- [x] `DesktopController.showTraceForTurn(long)`：磁盘优先、活跃回合内存快照兜底；`tick()` 每帧取 `takeTraceActions()` 解析 turnId 并显示；`setOnOpenTrace` 注入显隐。
- [x] `DesktopLauncher`：`controller.setOnOpenTrace(...)` 管面板显隐；移除 `composer.setOnTrace`。
- [x] `ComposerPane` 删除 traceButton 字段/创建/`setOnTrace`，恢复工具行原样。

## Task 5：验证与收尾（已完成）

- [x] 桌面端 116/116 绿、core `ConversationStateTest` 37/37 绿；编译打包通过、`git diff --check`、IDE 诊断干净。
- [x] 两份 2026-12-14 旧 spec/plan 标注「已被取代」。
- [x] 冒烟输出新增「追踪按钮=」探针。
