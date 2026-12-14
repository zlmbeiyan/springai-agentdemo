# 执行追踪记录模型对话内容 + 折叠详情

- 日期：2026-12-14
- 状态：已实施
- 用户诉求：「执行追踪需要记录，每次与模型对话的内容，输入了什么，模型返回了什么，调用了什么工具等，
  显示不下默认隐藏，点击可查看详细信息」
- 取代一期设计（`2026-12-13-conversation-trace-design.md`）里的两条非目标：
  - 「不展示完整的原始 payload（对话全文、文件内容），默认只留摘要」→ 现在按用户要求记录内容；
  - 「单字段 ≤ 2048 字符」→ 摘要仍 2048，`input`/`output` 详情放宽到 32768。

## 现状（改前的事实）

| 位置 | 改前行为 |
| --- | --- |
| `TracingChatModel#requestInput` | 只留**最后一条**消息（注释：完整上下文属于隐私红线） |
| `TracingChatModel#stream` | `MODEL_REQUEST.output` 只放 `in x / out y` 用量；模型回复文本完全不记 |
| `TracingChatModel#call` | 同上，回复文本不记 |
| `TracingAgentListener#flushReasoning` | 思考只记字数，`output` 是占位句「内容不入追踪，只记字数与耗时」 |
| `TracingAgentListener#onToolStarted/Finished` | 工具名、入参、输出已记，但被 2048 截断（写入文件的内容经常被切掉） |
| `TracePanel#card` | 只显示 `TraceRow.format` + 入/出详情，**不显示 `summary`**；详情整段展开，长内容撑满面板 |

## 设计

### 记录（core）

1. **`TraceText` 两档上限**：摘要 `MAX = 2048`（不变），详情 `MAX_DETAIL = 32768`。
   `truncateDetail` 截断时在尾部写明「…（已截断，原文共 N 字符）」，让用户知道看到的不是全部；
   截断不劈开代理对（emoji）。`TraceEvent.point/span` 的 `summary` 走 `truncate`，
   `input`/`output` 走 `truncateDetail`。
2. **`TracingChatModel`**：
   - `requestInput`：把本次请求的全部消息按 `[i/N] 角色\n正文` 拼起来；`AssistantMessage` 附
     `[tool_call] name(args)`，`ToolResponseMessage` 附 `[tool_response] name → data`。
     这是「输入了什么」的完整答案（含系统提示与历史）。
   - 回复：流式在 `doOnNext` 里累加各 chunk 的 `result.output.text`，`doOnTerminate`/`doOnCancel`
     把累加结果写进 `output`；同步 `call` 取 `response.results` 的文本，若只有 tool_calls 则写
     `[调用工具] name(args)`。用量移到 `summary`（`… · in 15205 / out 189`），不再占 `output`。
3. **`TracingAgentListener`**：思考流在 `onReasoningToken` 里累加（上限 `MAX_DETAIL`，超了记标记），
   `flushReasoning` 把文本写进 `output` 取代占位句。工具入参/输出借 `truncateDetail` 拿到更大上限。

### 隐私与体积

- 文件仍只落在本机 `~/.codetui/desktop/trace/`、随会话存档，不上传。
- 单字段 32K 上限 + 单回合 2000 事件上限，最坏体积可 estimate：2000 × 2 × 32K ≈ 128 MB 属理论上界，
  实际每回合事件数是个位数到几十（模型调用 + 工具调用），实测单回合 < 1 MB。
- 思考/回复的逐 token 仍不落事件，只在收尾聚合一次（一期红线不变）。

### 面板（desktop）

- 每张卡片三段：头部（`TraceRow.format`）、摘要（`event.summary()`，原先漏显示）、详情（入/出）。
- 折叠：摘要与详情各自先过 `TraceCardText.preview`（4 行 / 200 字，超出补 `…`）。
  有任一段被裁剪时卡片底部出现「▸ 点击展开详情」，整卡可点；点击切换为全文 + 「▾ 收起」。
- 纯文本裁剪逻辑放 `TraceCardText`（无 JavaFX 依赖，可单测）；`TracePanel.card` 只管装配与点击切换。
- 交互只用鼠标点击（与现有气泡追踪按钮一致）；展开/收起是纯 UI 状态，不持久化。

### 被淘汰的备选

- **详情弹独立窗口/对话框**：多一步、关掉后丢上下文；原地展开更贴近「时间线」语义。
- **只加大上限不做折叠**：面板一定被长文本撑爆（用户原话「显示不下默认隐藏」）。
- **把思考内容也逐 token 记事件**：违背一期「逐 token 不落事件」红线，事件数会爆。

## 验证

- `TraceTextTest` 5 例（两档上限、截断标记、代理对）、`TracingChatModelTest` 12 例（全量输入、
  工具往返、流式/同步回复、失败留部分回复、只回 tool_calls）、`TracingAgentListenerTest` 18 例
  （思考文本落 output、超长思考截断标记、长工具入参不被 2048 切）、`TraceCardTextTest` 6 例
  （按行/按字裁剪、未裁剪不标记、空文本、emoji）。
- 变异测试：① `TraceEvent` 详情改回 2048 上限 → 2 例红；② `TraceCardText.preview` 取消裁剪
  → 3 例红；均改回后绿。
- core 相关（trace + state）121/121 绿；桌面端全量 160/160 绿；
  `mvn -DskipTests package` 通过；`git diff --check` 干净。
