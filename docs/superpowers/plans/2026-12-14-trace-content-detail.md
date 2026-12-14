# 实施计划：追踪记录模型对话内容 + 折叠详情

对应设计：`docs/superpowers/specs/2026-12-14-trace-content-detail-design.md`

## Task 1：TraceText 两档上限（core）（已完成）

- [x] `TraceTextTest` 5 例：null/空白归一；摘要超 2048 只补 `…`；详情 5000 字符完整保留；
      详情超 32768 截断并标「已截断，原文共 N 字符」；emoji 边界不劈代理对。
- [x] `TraceText.MAX_DETAIL = 32768`、`truncateDetail(String)`；`TraceEvent.point/span` 的
      `input`/`output` 改走 `truncateDetail`。

## Task 2：TracingChatModel 记录请求全文与回复（core）（已完成）

- [x] `TracingChatModelTest` 新增/改写：完整上下文进 `input`（含 `[i/N] 角色` 编号与 tool_call /
      tool_response）；流式回复拼进 `output`；同步回复进 `output`、用量进 `summary`；
      流失败保留半截回复并标 fail；只回 tool_calls 时 `output` 写 `[调用工具] name(args)`。
- [x] `requestInput` 拼全部消息；流式 `doOnNext` 累加文本，`doOnTerminate`/`doOnCancel` 落 `output`；
      `call` 用 `replyText(response)`；`requestSummary` 加 usage 参数。

## Task 3：TracingAgentListener 思考文本（core）（已完成）

- [x] 用例：两段思考聚合后的 `output` 是「先看看目录结构」；超长思考截到 `MAX_DETAIL` 并写明
      「思考过长，只保留前 N 字符」，摘要仍报真实总字数；工具 6000 字符入参/输出完整保留。
- [x] `onReasoningToken` 累加 capped 文本；`flushReasoning` 写正文，标记本身也压在 `MAX_DETAIL` 内
      （否则 `TraceEvent` 二次截断会把提示切掉）。

## Task 4：面板折叠详情（desktop）（已完成）

- [x] `TraceCardTextTest` 6 例：短文本不裁；超 4 行裁到 4 行补 `…`；正好 4 行不裁；单行超 200 字
      裁到 200 字；空文本返回空；emoji 边界不劈。
- [x] `TraceCardText` 纯逻辑类（`Preview(text, clipped)`）。
- [x] `TracePanel.card`：头行 + 摘要行（原先漏显示了 `summary`）+ 入/出详情；任一段被裁则整卡可点，
      底部「▸ 点击展开详情」/「▾ 点击收起」；`app.css` 加 `.trace-card-summary`、`.trace-hint`、
      `.trace-card-expandable`。

## Task 5：验证与收尾（已完成）

- [x] 变异 1：`TraceEvent.span` 的 `input`/`output` 改回 `truncate`（2048）→ 2 例红
      （`toolDetailsAreNotCutAt2048`、`stream` 长回复）→ 改回后绿。
- [x] 变异 2：`TraceCardText.preview` 取消裁剪 → `TraceCardTextTest` 3 例红 → 改回后绿。
- [x] core：`TraceTextTest` 5 + `TracingChatModelTest` 12 + `TracingAgentListenerTest` 18 +
      `TraceRecorderTest` 5 全绿（与 state 包合计 121 绿）。
- [x] 桌面端全量 160/160 绿；`mvn -DskipTests package` 通过；`git diff --check` 干净。
- [x] 一期 spec 里被取代的四条（payload 非目标、摘要档、单字段上限、隐私）已加注指向本设计。
