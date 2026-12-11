# 桌面端工具调用分组（连续调用折成一行一次）

日期：2026-12-12
状态：已实施（实现见 `docs/superpowers/plans/2026-12-12-desktop-tool-group.md`）

## 1. 目标

把桌面端对话区里的工具调用从「一次调用一张卡」改成「连续调用合成一个分组，一次调用一行」：

- 一轮里十几次调用不再把对话刷屏，只留一行摘要「工具调用 ×N」。
- 展开分组后每行是「动作 + 具体目标 + 状态」，**不显示原始 JSON 入参**：
  Read 只说「读取 xxxx 文件」（完整路径折叠），Bash 只说执行的命令，其余按此风格类推。
- 调用结束（`TOOL_OK` / `TOOL_FAIL`）就地改该行状态，**不新开一行**。

## 2. 非目标

- 不改 `MarkdownHtmlRenderer`：`.tool` 卡片 HTML 仍是渲染器的产物（纯函数、有单测），
  由前端负责折叠，渲染器契约不动。
- 不改核心侧的 `OutputLine.Kind` / 事件流形状（`TOOL_START` + `TOOL_OK/FAIL` 两条）。
- 不做按工具名分组、耗时统计、结果预览这类增强——先把「不刷屏」这件事做对。

## 3. 已核准的事实依据（含证据）

- **样式早已写好，JS 从未接上**：`conversation.html` 的 CSS 段有 `.tool-group` / `.tool-group-body` /
  `.tool-line` / `.tool-line-name|text|status` 全套规则（含 `ok/fail/running` 三态色），
  但改动前在整个文件里搜 `tool-group` 只命中 CSS 自身，没有任何 JS 引用——即样式是死代码。
- **渲染器产出的是「卡片」**：`MarkdownHtmlRenderer.toolCard(...)` 输出
  `<div class="tool running"><div class="tool-head">…tool-name/tool-status…</div><pre class="tool-args">…</pre></div>`；
  `toolResult(...)` 输出 `<div class="tool-result ok|fail">名字 ✓/✗</div>`（`MarkdownHtmlRenderer.java:94-116`）。
- **旧实现的位置假设**：`appendEvent` 把卡片作为 `#log` 的直接子元素插入，`mergeToolResult` 只认
  `#log.lastElementChild` 是 `.tool`——所以「结果并入」依赖「上一块就是那张卡」，卡片一张一个顶层块。
- **工具入参字段名**（`ToolRegistry` 的 `targetField`，`ToolRegistry.java:40-52`）：`Read`/`Write`/`Edit` 为
  `filePath`，`Glob`/`Grep` 为 `pattern`（+ 可选 `path`），`Bash` 为 `command`，`WebFetch` 为 `url`，
  各家 `*WebSearch` 为 `query`。行内文案的取数键以此为准。
- **入参文本可能不是合法 JSON**：`ConversationState.onToolStarted` 用 `summarize(toolInput)`
  压成一行、超过 80 显示列就加 `…` 截断（`ConversationState.java:1466-1472`），
  所以解析必须带正则回退。
- **改后实测（`--smoke`）**：
  ```
  [smoke] 渲染块数=7 … 工具行=4
          工具行文案=读取 ConversationView.java 文件 [完成] {f:\AI\demo\ConversationView.java}
                   / 查找 **/*.md [完成] {**/*.md}
                   / 执行 mvn -pl springai-code-tui test [完成] {mvn -pl springai-code-tui test}
                   / 搜索 TODO（superpowers） [失败] {TODO（docs/superpowers）}
          孤立结果=0
  ```
  花括号是折叠进 `title` 的详细信息。冒烟样例灌了 4 次连续调用（Read 带 Windows 绝对路径 / Glob /
  Bash / Grep 失败）：4 次调用只产生 1 个顶层 `.tool-group` 块
  （顶层块 7 = 用户 1 + 助手 1 + diff 2 + 工具分组 1 + info 1 + 思考 1；若每卡一块应为 10），
  且没有孤立结果标记。
- 冒烟启动方式（无 exec 插件，需手动拼 classpath；工作目录放在临时目录，避免把 `.codetui` 写进仓库）：
  `mvn -pl springai-code-tui -DskipTests install` →
  `mvn -pl springai-code-tui-desktop dependency:build-classpath -Dmdep.outputFile=target/smoke-cp.txt -Dmdep.includeScope=runtime` →
  `java -cp "<desktop/target/classes>;<code-tui/target/classes>;<cp.txt>" …DesktopMain --smoke`。

## 4. 设计

### 4.1 分组边界不靠状态

分组的「当前组」直接取 `#log` 的 `lastElementChild`：是 `.tool-group` 就复用，否则新建一个
`<details class="tool-group"><summary></summary><div class="tool-group-body"></div></details>` 追加。

- 中间插进任何别的块（助手正文、info、diff…）后，`lastElementChild` 就不再是分组，
  下一次调用自然另起一组——不需要维护「当前分组」变量，`clearAll()` 也不必复位它。
- 分组默认收起（不带 `open`）：摘要行是唯一常驻内容，细节点开才占版面。

### 4.2 一行一次调用，只说「做了什么」

`appendToolCall(holder)` 把渲染器的 `.tool` 卡片就地折成 `.tool-line.running`，
三格分别是**动作 / 目标 / 状态**，原始 JSON 入参一律不上屏：

| 行内元素 | 内容 |
| --- | --- |
| `.tool-line-name` | 动作（读取 / 写入 / 修改 / 执行 / 查找 / 搜索 / 抓取 / 委派…），不是工具名 |
| `.tool-line-text` | 目标：文件名、命令、pattern、url、查询词 |
| `.tool-line-status` | 初始「运行中」，结束后「完成」/「失败」 |

动作 → 目标映射（`toolAction`，按工具名不区分大小写）：

| 工具 | 行内文案 |
| --- | --- |
| `Read` | `读取 <文件名> 文件` |
| `Write` / `Edit` | `写入 <文件名>` / `修改 <文件名>` |
| `Bash` | `执行 <命令>` |
| `Glob` / `Grep` | `查找 <pattern>` / `搜索 <pattern>（<目录名>）` |
| `WebFetch` / `*WebSearch` | `抓取 <url>` / `搜索网页 <query>` |
| `TodoWrite` / `Task` | `更新待办 <n 项>` / `委派 <description>` |
| 其余（含 MCP） | 动作名回落成工具名，目标取第一个像目标的字符串值；取不到就留空 |

- **详细路径折叠**：行内只留文件名（`baseName`：Windows 反斜杠先统一成正斜杠再取尾段），
  完整路径 / 完整命令进 `textEl.title`（`toolAction` 的 `detail`），悬停才展开——
  这既满足「只显示读取 xxxx 文件」，又保证信息不丢。
  **原始 JSON 入参不落到任何可见位置**（连提示里也不放），`title` 只有详细目标本身。
- 目标列用等宽字体（`Consolas` 系），整组读起来就是一个代码块窗口。
- 值一律用 `textContent` 赋值，不拼 `innerHTML`：入参里有引号/尖括号也不会变成标签。
- 入参解析（`parseToolArgs`）先试 `JSON.parse`；失败就退回正则抠 `"key": "value"`。
  **为什么不能只靠 JSON.parse**：Java 侧 `ConversationState.summarize` 已把入参压成一行，
  超过 80 显示列还会加 `…` 截断（`ConversationState.java:1466-1472`），真实调用里
  `parse` 失败是常态而非异常。
- **入参必须走 `raw`，不能走行文本**（实测踩到的坑）：行文本里的入参是 summarize 后的截断版，
  长路径的 `Read` / 带绝对路径的 `Glob` 被截在文件名之前，行内文案就成了空白
  （真机表现：`搜索 license|notice（scripts）` 有内容，`读取` / `查找` 全空——短入参没被截，长入参被截）。
  修法：`ConversationState.onToolStarted` 对**所有** `TOOL_START` 携带未截断的 `raw`
  （原来只给写文件工具），`HistoryReplay` 回放同样带 `tc.arguments()`；
  `MarkdownHtmlRenderer.toolCard` 优先用 `raw`，保留 4000 字符上限（`Write` 的整篇 content
  塞进 JS 字面量是白花开销，目标字段都在前几百字符内，截断后前端正则回退照样抠得到）。

### 4.2.1 点击一行看「具体信息」

行内只给一句话，细节靠**点击**（不是悬停）展开：

- 点 `.tool-line` → 在它下面插入一个 `.tool-detail`（等宽、可滚、最多 260px），
  内容是「工具名 + 每个入参一行 `键: 值`」；再点收起。
- 入参对象在生成行时就挂在元素上（`line.__args`），点开时直接摊，不再从 DOM 文本反解。
- 值仍是**人话**：字符串原样（超 1200 字符截断）、数组给「n 项」、嵌套对象才 `JSON.stringify`。
  不把整串 JSON 摆回来——花括号与引号是噪音，用户要看的是路径 / 命令 / pattern。
- 走事件委托：行是动态生成的，清屏与重放会整片换 DOM，逐个绑定必然留悬空监听。
- 分组本身的展开仍由 `<details>` 负责，行详情只归行自己。

### 4.3 结果并入最后一条运行中的行

`mergeToolResult(holder)`：

1. 当前分组（`#log.lastElementChild` 是 `.tool-group`）里找**最后一条** `.tool-line.running`；
2. 命中就按标记的 `ok/fail` 换状态文案（「完成」/「失败」）并刷新摘要行；
3. 没命中（清屏、重放错位、并发交错的残留）返回 `false`，由调用方把 `.tool-result` 当独立一行插入，
   信息不丢——这条兜底路径本来就是既有行为，`orphanToolResults()` 仍能数到它。

摘要行 `工具调用 ×N`，有运行中的行时追加 ` · 运行中`：分组收起时这是唯一的进度反馈。

### 4.4 冒烟口径跟着改

`ConversationView.toolCards()` 原来数 `#log .tool`（改后恒为 0），改为数 `#log .tool-line`，
即「一次调用一行」。三个数要一起看：`工具行` 少一行且 `孤立结果` 多一条 = 结果没并进去；
`工具行文案` 出现空目标 = 入参字段名猜错（行还在，只是空白，光数数量发现不了）。

`DesktopLauncher` 的冒烟输出加「工具行文案=」，样例内容按真实事件流灌 4 次调用
（Read 带 Windows 绝对路径 / Glob / Bash / Grep 失败），覆盖「同组多行、状态各自更新、
文件名折叠、命令原样显示」四种情形。

### 4.5 审批卡片不再展示原始入参

`ModalCard.permission` 删掉 `<details class="modal-raw">查看原始入参</details>` 整块，
CSS 里的 `.modal-raw` 与 `.modal-body.raw` 一并删除。

- 理由：审批卡要回答的是「这条命令 / 这个路径放不放行」，`target` 就是那句话；
  完整 JSON 的花括号与键名对判断没有增量，只会把卡片撑高、把注意力引开。
- 与 4.2 同一取向：原始参数不该上屏，要看细节就点开那一行工具调用（4.2.1）。
- 代价（有意取舍）：`Write` / `Edit` 的改动内容不在审批卡里（本来也没渲染 diff），
  要看清内容就先拒绝、自己打开文件。审批卡只负责「放不放行」，不负责预览改动。

## 5. 风险与验证

- 风险：折叠后完整路径默认不可见。缓解：行内保留文件名/命令/pattern，
  完整路径与完整命令在 `title` 里，且分组可展开；原始 JSON 入参本来就不该给人看。
- 风险：JS 选择器拼错不抛异常，只表现为「行不出现」。缓解：冒烟同时打印
  `工具行`、`工具行文案` 与 `孤立结果`。
- 风险：`toolAction` 的字段名与工具实现不一致（如 `filePath` 写成 `file_path`），
  表现是行内目标为空。缓解：`parseToolArgs` 同时接受 camelCase/snake_case，
  未知工具回落到「第一个像目标的字符串值」，并由冒烟文案断言兜住。
- 风险：`.tool` 卡片样式变成事实上的中间态样式。已在 CSS 注释里写明它的角色，
  渲染器单测（`MarkdownHtmlRendererTest`）保持原样。
- 验证（实测）：`--smoke` 输出
  `渲染块数=7 … 工具行=4 工具行文案=读取 ConversationView.java 文件 [完成] / 查找 **/*.md [完成] / 执行 mvn -pl springai-code-tui test [完成] / 搜索 TODO（superpowers） [失败] 孤立结果=0`；
  顶层块数 7 比「每卡一块」的 10 少 3，说明 4 次调用只占 1 个分组。
  `mvn -pl springai-code-tui-desktop -am test` 全绿。
