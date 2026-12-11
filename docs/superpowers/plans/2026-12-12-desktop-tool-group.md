# 实施计划：桌面端工具调用分组（连续调用折成一行一次）

对应设计：`docs/superpowers/specs/2026-12-12-desktop-tool-group-design.md`

## 测试策略说明（先读）

这段 JS（`conversation.html`）在仓库里**没有单测基础设施**：没有 JS 测试框架，也没有
JavaFX `WebView` 的测试脚手架（`springai-code-tui-desktop/src/test` 里没有任何一处起 `Platform`）。
所以本次的「红→绿」落在 `--smoke` 冒烟上，口径是 `ConversationView` 暴露的三个数：

- `toolCards()`（冒烟输出「工具行=」）：一次调用一行，4 次调用必须是 4；
- `toolLineTexts()`（「工具行文案=」）：文案取空了（入参字段名猜错）时行还在、只是空白，
  只数数量发现不了，必须连文案一起断言；
- `orphanToolResults()`（「孤立结果=」）：结果标记没并进行里就会 > 0，正常必须 0；

外加 `renderedBlocks()`：分组生效后，4 次连续调用只占 **1** 个顶层块。

改前基线未实测：工作树里压着一大批未提交改动，`git stash` 的代价大于收益。
改后实测 `渲染块数=7 … 工具行=4 … 孤立结果=0`，与「每卡一块」应得的 10 块按算术核对（见任务 5）。

## 任务 1：冒烟样例按真实事件流灌（桌面）

1. `DesktopLauncher.seedSmokeContent` 灌 4 次调用 + 4 条结果：Read（Windows 绝对路径）/ Glob /
   Bash（命令）/ Grep（失败）。只灌一次调用验不出「同组多行、状态各自更新、文件名折叠」。
2. 冒烟输出标签「工具卡=」改为「工具行=」，并加「工具行文案=」。

## 任务 2：`appendEvent` 分流（桌面，JS）

1. `appendEvent` 在 `mergeToolResult` 之后加一条分支：命中 `.tool` 卡片就交给 `appendToolCall`，
   并置 `lastAssistant = null`（工具调用打断助手段落），然后直接返回——卡片不再作为顶层块插入。
2. `appendToolCall(holder)`：取 `#log.lastElementChild`，是 `.tool-group` 就复用，否则新建
   `<details class="tool-group">`（默认收起）+ `.tool-group-body`；把卡片折成
   `.tool-line.running`（动作 / 目标 / 状态三格）。

## 任务 3：行内只说「做了什么」（桌面，JS）

1. `toolAction(toolName, args)`：按工具名给「动作 + 目标」——`Read` → `读取 <文件名> 文件`，
   `Bash` → `执行 <命令>`，`Glob`/`Grep` → `查找`/`搜索 <pattern>`，`Write`/`Edit` → 写入/修改，
   `WebFetch`/`*WebSearch` → 抓取/搜索网页，`TodoWrite`/`Task`/`Skill` 各给一句；
   未知工具（含 MCP）动作名回落成工具名，目标取第一个像目标的字符串值。
2. `baseName(path)`：Windows 反斜杠先统一成正斜杠再取尾段——行内只留文件名，
   完整路径与原始入参写进 `textEl.title`（悬停才展开，即「折叠详细路径」）。
3. `parseToolArgs(raw)`：先 `JSON.parse`，失败退回正则抠 `"key": "value"`
   （Java 侧 `summarize` 会截断到 80 显示列，解析失败是常态）。
4. 值一律 `textContent` 赋值，不拼 `innerHTML`。

## 任务 3.5：入参改走 `raw`（核心 + 桌面渲染，先红后绿）

真机截图暴露的问题：`读取` / `查找` 行是空白，只有短入参的 `搜索` 有内容——
行文本里的入参被 `summarize` 截到 80 显示列，长路径的文件名整个没了。

1. 红：`ConversationStateTest.toolStartCarriesRawArgumentsForEveryTool`（Read 的长入参 → `raw` 必须是原文）；
   `HistoryReplayTest.assistantTextThenToolCallRenderCompactly` 改为断言回放也带 `arguments()`；
   `MarkdownHtmlRendererTest.toolStartCardPrefersRawArgsOverTruncatedLineText`（截断文本 + 完整 raw → 卡片含文件名、不含 `…`）。
2. 实现：`ConversationState.onToolStarted` 的 `raw` 去掉「仅写文件工具」的条件；
   `HistoryReplay` 回放 `raw = tc.arguments()`；`MarkdownHtmlRenderer.toolCard` 优先 `raw`。
3. 巨量入参：`toolStartCardCapsHugeRawArgumentsButKeepsTargetFields`——`Write` 的 content 截到 4000 字符，
   目标字段仍在，前端 `parseToolArgs` 的正则回退兜住截断后的 JSON。
4. 实测：`mvn -o -pl springai-code-tui-desktop -am test -Dtest=…` 三个类全绿（核心 72 + 桌面 22），
   `--smoke` 文案恢复为 `读取 ConversationView.java 文件 …`。

## 任务 3.6：点击行看详情 + 审批卡去掉原始入参

1. 红：`ModalCardTest.rawInputIsNotRendered`（改自原「原始入参收进折叠区」用例）——
   断言卡片不含 `modal-raw`、不含 `查看原始入参`、不含 `{"command"`，目标正文照旧。
2. 实现：`ModalCard.permission` 删掉 `modal-raw` 整块；`conversation.html` 删掉 `.modal-raw` /
   `.modal-body.raw` 样式。
3. 工具行点击：`line.__args` / `line.__toolName` 存住解析结果；`toggleToolDetail` 在行下插入
   `.tool-detail`（`工具名 + 每字段一行「键: 值」`，超 1200 字符截断，数组给「n 项」），再点收起；
   走 document 事件委托（动态 DOM 不能逐个绑定）。
4. 冒烟：新增 `ConversationView.toolDetailProbe()`——真的 `click()` 第一行、读回详情、再 `click()`
   收回，读不到或收不回返回空串；冒烟输出「工具行详情=」。**实测**：
   `工具行详情=Read filePath: f:\AI\springai-agentdemo\…\ConversationView.java`。

## 任务 4：`mergeToolResult` 改行内状态（桌面，JS）

1. 当前分组里取**最后一条** `.tool-line.running`（不用 `querySelector` 的第一条：并发交错时最后一条才对）。
2. 命中：换 `running → ok|fail`、状态文案「完成/失败」、刷新摘要。
3. 未命中：返回 `false`，保持既有兜底——`.tool-result` 作为独立一行插入，信息不丢。
4. `updateToolGroup(group)`：摘要行 `工具调用 ×N`，有运行中的行时追加 ` · 运行中`。

## 任务 5：`ConversationView` 换口径（桌面，Java）

1. `toolCards()`：选择器 `#log .tool` → `#log .tool-line`，注释同步（为什么数行、两个数为什么要一起看）。
2. 新增 `toolLineTexts()`：把每行读成 `动作 目标 [状态]` 并用 ` / ` 连接，冒烟据此断言文案。

## 任务 6：验证

1. 冒烟（临时目录里跑，避免把 `.codetui` 写进仓库）：
   `mvn -pl springai-code-tui -DskipTests install` →
   `mvn -pl springai-code-tui-desktop dependency:build-classpath -Dmdep.outputFile=target/smoke-cp.txt -Dmdep.includeScope=runtime` →
   `java -cp "<desktop>/target/classes;<code-tui>/target/classes;<cp.txt>" …DesktopMain --smoke`。
   期望 `工具行=4`、`孤立结果=0`、顶层块 7（若每卡一块为 10），且文案为
   `读取 ConversationView.java 文件 / 查找 **/*.md / 执行 mvn -pl springai-code-tui test / 搜索 TODO（superpowers）`。
   **实测通过**。
2. 模块测试：`mvn -pl springai-code-tui-desktop -am test`。
3. 全量编译：`mvn -DskipTests package`。
