# 桌面端对话窗口体验修复（审批记忆 / 内联卡片 / 流式 Markdown / 思考块）

日期：2026-12-11
状态：已核准，按本文件实施

## 1. 目标

修掉桌面端（`springai-code-tui-desktop`）对话窗口的四个实际缺陷：

1. 审批面板选「本会话不再询问 / 永远不再询问」后依旧反复询问。
2. 审批与提问使用独立模态弹窗，交互与 CodeBuddy 式内联卡片差距大。
3. 最终答复流式生成期间显示的是 Markdown 源码，收尾后才变成排版后的样子。
4. 思考过程固定在对话最底部、位置不对；思考结束不自动折叠；历史会话里看不到思考过程。

## 2. 非目标

- 不改审批**语义**（deny 规则最高、BYPASS 不产生 ASK、内置危险检查不可被 allow 覆盖）。
- 不给 `Bash` 增加「整工具永久放行」这类放宽选项。
- 不做 TUI/headless 相关改动（已移除的形态）。
- 不改会话 JSON 的持久化格式（见 §3.4 的取舍）。

## 3. 已核准的事实依据（含证据）

### 3.1 Glob / Grep 每次都弹审批的真正原因

- `ToolRegistry` 把 `Glob` / `Grep` 的判定目标登记为可选字段 `path`：
  `springai-code-tui/.../permission/ToolRegistry.java:41-42`。
- 工具库自己的参数说明**要求模型省略该字段**（`javap -v` 读常量池 #354）：
  > The directory to search in, absolute or relative to the working directory.
  > If not specified, the working directory will be used. IMPORTANT: Omit this field to use the default directory.
  > DO NOT enter "undefined" or "null" - simply omit it for the default behavior.
- 于是 `ToolTargets.extract` 返回 `null` → `PermissionEngine.doDecide` 第 2.5 步
  `unverifiableReason` 判定「目标不可核实」→ `PermissionDecision.askOnly(...)`
  （`PermissionEngine.java:521-534`）。
- `askOnly` **刻意不带建议规则**（同文件 503、944 行注释），所以面板上的
  「本会话 / 永久」按钮点了也不会记下任何规则（`PermissionCallback.remember` 对 null 规则直接
  `return`，`PermissionCallback.java:282-287`）——这正是「选了不生效」的直接原因。
- 结论：`Glob`/`Grep` 在 DEFAULT 模式下**本应**被第 6 步判成 `ALLOW`（`READ_ONLY` 分支，
  `PermissionEngine.java:862-863`），弹审批完全是由「目标取不到」这一数据缺陷造成的。

### 3.2 `Bash` 的审批

- `ShellTools.bash` 的入参是必填 `command`（`javap` 常量池 #300 + `required` #322），
  所以目标可核实、ASK 带建议规则，规则记录链路本身是通的。
- 仍然存在两类「记不下来」的情形，属于设计而非缺陷：命令语义无法解析（含命令替换 / 引号不配对）、
  命中内置危险检查。这两种 `askOnly` 必须保持「每次都问」。
- 因此修复方向是**如实告知**：卡片上不提供记不住的选项，并展示「将记住的规则」。

### 3.3 思考过程链路

- `CodingAgent.handleChunk` 从 `AssistantMessage.getReasoning()` 抽 `ReasoningPart.text()`
  发 `listener.onReasoningToken(turnId, token)`（`CodingAgent.java:1596-1629`）。
- `ConversationState.onReasoningToken` 把它 append 进**回合级单个** `StringBuilder`
  （`ConversationState.java:848-856`），只在 `onTurnStarted` 清空（742 行）。
- 桌面端 `DesktopController.tick()` 每帧把 `state.reasoning()` 整段覆盖推给
  `ConversationView.updateReasoning`（`DesktopController.java:462-467`），
  回合结束（idle）才 `finishReasoning()`（501-504）。
- `conversation.html` 里思考块是**全局唯一**的 `<details id="reasoning">`，且位于 `#log`
  **之后**（228-231 行）——所以它永远出现在对话最底部，历史回放也完全不经过它。
- 没有任何「思考段结束」事件；边界只能由 UI 推断（正文开始 / 工具开始 / 回合结束）。

### 3.4 历史里没有思考过程

- 会话落盘由 `FileSessionRepository` 手写 DTO 完成，只写
  `messageType/content/toolCalls/toolResponses`，`AssistantMessage` 的 metadata 与
  reasoning part **在读回时被丢弃**（`FileSessionRepository.java:424` 一带）。
- `HistoryReplay.toReplayLines` 只按 `Message` 类型产出 `OutputLine`，没有思考通道。
- 取舍：**不动核心的会话格式**（改序列化会牵动压缩、分支、外部化等多条路径），
  改由桌面端旁挂一份按会话、按回合的思考记录文件，重放时按用户轮次注入。

## 4. 设计

### 4.1 审批记忆修复（核心）

- `ToolRegistry` 新增 `defaultsToRoot(toolName)`：`Glob`/`Grep` 为 true。
- `ToolTargets`：目标字段缺失 / 空白且该工具允许默认时，回落成项目根（与
  `GlobTool.builder().workingDirectory(root)` 一致），不再落「不可核实」。
- 效果：`Glob`/`Grep` 走 `READ_ONLY` → `ALLOW`；即使显式给了越界路径，仍由危险路径检查兜住。

### 4.2 内联卡片取代弹窗（桌面）

- 新 `ModalCard`（纯函数，可单测）生成三种卡片 HTML：审批 / 提问 / 计划。
- 新 `InlineModals`（JavaFX 胶水）负责登记、收动作、应答、把卡片收成结论文案。
- 动作回传**不用 JSObject 反射**，改由 JS 把动作压进 `window.__modalActions`，
  Java 在既有 `AnimationTimer` 帧里拉取（与「UI 只拉不推」的既有纪律一致）。
- `ModalCoordinator` 保留 `ModalGate`（一次只展示一个）与「异常也必须应答」的纪律。
- 审批卡片按 `suggested` 决定按钮集合：null 时只给「允许一次 / 拒绝 / 取消回合」并说明原因；
  非 null 时额外给出「本会话不再问 / 永久允许」并**显示将要写入的规则 DSL**。

### 4.3 流式 Markdown（桌面）

- `ConversationView.updateStreaming` 改为先 `MarkdownHtmlRenderer.toHtml(text, ASSISTANT)`
  再写 `#streaming` 的 `innerHTML`，并对代码块做与正文相同的增强（复制按钮）。
- `#streaming` 去掉 `white-space: pre-wrap`（否则 Markdown 源码里的换行会变成多余空白），
  改由渲染出的块元素自带排版。

### 4.4 思考块（桌面）

- 思考块改为**对话流内**的动态 `<details class="reasoning-block">`，在本回合第一个内容之前
  追加；`#log` 里此刻还没有本回合的正文，位置天然正确。
- 正文开始 / 工具开始 / 回合结束三处任一发生即折叠（标题「已思考」，`open=false`）。
- 同一回合多段思考：`ConversationState` 只累积不重置，故桌面端按**增量**推送
  （`text` 以 `lastReasoning` 为前缀时取后缀），每段另起一块，不重复整段。
  > **后续变更（2026-12-13，实测修复）**：增量基线**回合结束不许清空**。核心的 `reasoning`
  > 要等下一回合 `onTurnStarted` 才清零，若回合结束时把基线置空，下一帧会把上一轮整段思考
  > 当成新思考再插一块——对话底部（统计行之后）多出一个永远「思考中…」的块。基线归零只在
  > `submitNow`（新回合开始）做，并按核心实际值对齐；折叠条件补上「回合已结束」一条。
  > 判断收在 `DesktopController.ReasoningBaseline`，由 `DesktopControllerReasoningTest` 钉住。
- 历史：新增 `OutputLine.Kind.THINKING`（核心枚举），桌面端 `ReasoningLog` 在
  `<root>/.codetui/desktop/reasoning/<sessionId>/<turn>.txt` 每回合落一个文件；
  重放时按用户轮次序号注入到该轮开头。
  **限制**：仅当「思考文件数 == 历史里的用户轮数」时注入，否则整批跳过——宁可少显示，
  也不把 A 轮的思考挂到 B 轮头上（插话、goal 合成轮会让序号错位）。

## 5. 风险与验证

- 风险：`OutputLine.Kind` 新增枚举值 → 所有 `switch` 必须补分支（当前只有
  `MarkdownHtmlRenderer` 对 Kind 做穷尽 switch）。
- 风险：内联卡片不阻塞界面，用户不点就一直挂着（与弹窗一致，输入区「停止」仍可取消回合）。
- 验证：核心侧单测（`ToolTargetsTest`、`PermissionEngineTest`）+ 桌面侧单测
  （`ModalCardTest`、`ReasoningLogTest`）+ `mvn -pl springai-code-tui-desktop -am test`。
