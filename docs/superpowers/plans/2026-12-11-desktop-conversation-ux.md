# 实施计划：桌面端对话窗口体验修复

对应设计：`docs/superpowers/specs/2026-12-11-desktop-conversation-ux-design.md`

每步都是「先写失败的测试 → 红 → 最小实现 → 绿」，模块作用域跑测试。

## 任务 1：Glob/Grep 的判定目标默认到工作目录（核心）

1. `ToolTargetsTest` 新增：`Glob`/`Grep` 入参缺 `path` → 目标为规范化后的 root；显式 `path` 保持原逻辑；
   未登记工具不受影响。
2. `PermissionEngineTest` 新增：DEFAULT 模式下 `Glob` 只有 `pattern` → `ALLOW`（修复前是 `ASK`）。
3. 实现：`ToolRegistry.defaultsToRoot(...)` + `ToolTargets` 回落逻辑。

## 任务 2：思考行类型（核心）

1. `ConversationState.OutputLine.Kind` 增加 `THINKING`。
2. `MarkdownHtmlRenderer` 补该分支（`<details class="reasoning-block done">`）。
3. 单测：渲染 THINKING 行得到可折叠块且正文被转义。

## 任务 3：内联卡片渲染（桌面，纯函数）

1. `ModalCardTest`：审批卡片在 `suggested == null` 时**不含**「本会话 / 永久」按钮；非 null 时含且显示规则 DSL；
   提问卡片选项被转义；计划卡片含三段按钮。
2. 实现 `desktop.view.ModalCard`。

## 任务 4：内联卡片宿主 + 协调器改造（桌面）

1. `conversation.html`：新增 `.modal` 样式、`appendModal` / `resolveModal` / 动作队列。
2. `ConversationView`：`appendModal` / `resolveModal` / `takeModalActions`。
3. 新增 `InlineModals`：登记请求、解析动作、应答（`bridge.answerModal`）、收卡片。
4. `ModalCoordinator` 改为内联展示；保留 `ModalGate` 与异常应答纪律。
5. 单测：动作串编解码（`ModalActionCodec`）。

## 任务 5：流式 Markdown（桌面）

1. `ConversationView.updateStreaming` 渲染 Markdown；`conversation.html` 用 `innerHTML` + `enhance`。
2. CSS：`#streaming` 取消 `pre-wrap`。

## 任务 6：思考块位置与折叠（桌面）

1. `conversation.html`：动态 `reasoning-block`、`appendReasoning(delta)`、`finishReasoning()`。
2. `DesktopController`：按增量推送；正文/工具/回合结束三处折叠。

## 任务 7：历史思考（桌面）

1. `ReasoningLogTest`：写入-读取往返、序号不匹配时不注入、注入位置在该轮 USER 行之后。
2. 实现 `desktop.ReasoningLog`（每回合一个 txt 文件）。
3. `DesktopController`：回合结束落盘；重放时注入。

## 任务 8：验证

- `mvn -pl springai-code-tui test`
- `mvn -pl springai-code-tui-desktop -am test`
- `mvn -DskipTests package`
