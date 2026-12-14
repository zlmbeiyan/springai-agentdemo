# 执行追踪按钮挂到用户消息气泡右侧

- 日期：2026-12-14
- 状态：实施前设计
- 前置：`2026-12-14-trace-current-turn-design.md`（输入区按钮方案）**被本设计取代**——用户明确要求按钮在「已发送对话右侧」，不在输入框。

## 目标

每条用户消息（一轮对话的输入）气泡右侧带一个 ⏱ 按钮，点开看**那一条消息所在回合**的执行追踪。
按钮与消息一一对应，不再有「当前回合」的歧义。

## 已核准事实

1. `OutputLine`（`ConversationState.java:81`）是四分量 record，**不带 turnId**；`onUserMessage(long turnId, …)`（`:765-776`）收到 turnId 后丢弃——实时路径的 turnId 就在作用域里，可透传。
2. `HistoryReplay`（`HistoryReplay.java:42-68`）回放 USER 行也没有 turnId；且 turnId 是进程内计数（重连/重启从 0 重算），**历史消息的「第几轮」与磁盘 turnId 不保证相等**。
3. 对话区 WebView 没有 JSObject bridge；JS→Java 走「压 `window.__xxxActions` 数组 → Java 每帧 `executeScript` 拉取」（`conversation.html:671-678`、`ConversationView.takeModalActions():181-195`），模态卡片按钮是既有范例。
4. USER 消息 HTML 只有 `<div class="msg user">`（`MarkdownHtmlRenderer.java:73`），CSS 注释（`conversation.html:64-65`）记录「消息级操作行曾因噪音移除」——本次只加一个小图标按钮，绝对定位在气泡右侧、hover 才显形，避免刷屏。
5. `TraceStore` 只有 `load` / `loadLatest`，需新增 `loadTurn(sessionId, turnId)`。

## 设计

### 数据接缝

- `OutputLine` 末尾加 `long turnId` 分量；保留 2 参/4 参重载构造器（大量调用点在 core 与测试里，不动它们）。`onUserMessage` 用带 turnId 的构造器生成 USER 行，其余行填 `-1`。
- 渲染器 `MarkdownHtmlRenderer` 的 USER 分支输出 `data-turn-id="N"`（`-1` 不输出）。JS `enhance()` 看到该属性时在气泡内注入 `<button class="trace-open" data-turn-id="N">⏱</button>`——保持渲染器只做文本转义，按钮 DOM 交给我们已有的 `enhance` 环节。
- 历史回放：`HistoryReplay` 的 USER 行 turnId 填 `-1`（不挂按钮）。理由：turnId 是进程内计数，「第几轮」与磁盘文件名不保证一致，硬挂按钮会点开错误的追踪——宁可不显示，也不显示错的。当前会话实时发的消息都有正确 turnId。

### JS → Java 链路（照模态按钮模式）

- `conversation.html`：`window.__traceActions = []`；事件委托监听 `.trace-open` 点击，压入 turnId。
- `ConversationView.takeTraceActions()`：仿 `takeModalActions()` 每帧拉取。
- `DesktopController.tick()`：在 `modal.poll()` 附近取回 turnId 列表 → `showTraceForTurn(long)`。

### 显示

- `TracePanel.show(TurnTrace)`（2026-12-14 已改成单回合）复用；点气泡按钮时 `TraceStore.loadTurn(currentSessionId, turnId)` 取磁盘快照，读到就 show。
- 面板显隐：点气泡按钮时若面板隐藏则显示（复用 `DesktopController` 的显隐接缝，由 `DesktopLauncher` 注入一个 `Runnable openTracePanel()`）。
- 追踪还没落盘（回合进行中点按钮）：`loadTurn` 读不到 → 若该 turnId 正是当前活跃回合，用 `assembled.trace().snapshot()` 兜底（与 `currentTrace()` 同一判据）。

### 非目标

- 不改事件模型、采集链路、JSONL 格式。
- 历史回放消息不挂追踪按钮（见上）。
- 不做按钮悬停提示以外的交互（不右键、不长按）。

## 验证

- 先写红测：`MarkdownHtmlRendererTest` 断言实时 USER 行含 `data-turn-id`、历史 USER 行（-1）不含；`TraceStoreTest` 断言 `loadTurn` 命中/不存在。
- 桌面端全量测试绿；冒烟加 `traceButtons()` 探针证明按钮真的渲染出来。
