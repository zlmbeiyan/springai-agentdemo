# 桌面端核心能力对齐计划

设计：[桌面端与 agent 核心能力对齐](../specs/2026-12-11-desktop-core-capability-parity-design.md)。

## Task 1：能力面板骨架（已完成）

- [x] 测试命令注册、过滤、空态、焦点/关闭事件与禁用状态并先见红。
  - `CommandCatalogTest` 4 例 + `CommandPaletteModelTest` 7 例；先编译失败见红，最小实现后转绿。
  - 禁用语义按 controller 实际行为定：只读视图走同步 `pushInfo`，忙时仍可用；仅 `MUTATING` 在忙时禁用。
- [x] 在 composer 或工具栏加「能力」入口；输入 `/` 打开面板，键盘上下选中、Enter 执行/打开、Esc 关闭并还焦点。
  - `CommandPalette` 浮层：搜索框 + 列表；`↑↓` 导航、`Enter` 执行、`Esc` 关闭并把焦点还给输入框。
  - 三种入口：空输入时打 `/`、`Ctrl+K`、⌘ 按钮。
- [x] 命令项采用结构化定义（id/title/description/mode/关键词），不将命令文本送入模型。
  - `CommandCatalog` 单点注册 15 条命令；`ComposerPane.executeCommand` 把 id 映射成 controller 既有命令分支（带参数命令仍走输入对话框）。

验证：桌面端全量测试 85/85 绿（含新增 11 例）；核心模块全量因 Windows `cat`/WSL 平台用例失败，与本任务无关，见 AGENTS.md 已知平台差异。

## Task 2：只读核心视图（已完成）

- [x] `/context` 展示 token 估算、事件分类、窗口与压缩状态，读取 `CodingAgent.contextStats()`。
  - `ReadOnlyViews.context` 展示总数（会话 + 系统提示词）、四类分桶、事件分类、窗口/阈值、缓存与视觉信息。
- [x] `/skills` 展示当前项目/用户技能及说明，复用装配时的 catalog/reloadable tool。
  - `ReadOnlyViews.skills` 给总数与来源层；120 项长列表断言首尾都在。
- [x] `/tasks` 展示后台任务状态、耗时与结果摘要，复用 registry 的快照 API。
  - 改用 `state.backgroundTasks()` 而非 `registry.all()`：后者刻意不记时间，耗时的权威来源在 `BackgroundView`；结果摘要只取首行避免刷屏。
- [x] 覆盖未装配、空数据、切换 session、长列表和异步更新。
  - `ReadOnlyViewsTest` 5 例覆盖 null stats、空技能/任务、长列表、运行中/完成/失败耗时与结果首行。
  - 切换 session 由既有 `SessionSwitchGuardTest` 覆盖；异步更新由 `ConversationState.backgroundTasks()` 的同步快照契约保证，UI 每帧 dirty 位驱动刷新。
  - 修复 `conversation.html` 中 `.info` 缺 `white-space: pre-wrap` 的真实 bug：此前多行命令输出在 WebView 里被折叠成一行。

验证：`ReadOnlyViewsTest` 5/5 绿；桌面端全量测试见下。

## Task 3：会话和压缩操作（已完成）

- [x] `/fork` 确认后调用 `forkSession`，建立新 session 并刷新侧栏/回放。
  - `SessionActions.forkBlocker` 统一前置条件；取消/失败都有用户可见提示（避免点了没反应）；成功路径沿用既有 `switchSession`（含侧栏与回放刷新）。
- [x] `/compact` 忙时禁用；空闲时后台请求手动压缩，结果与失败可见。
  - `SessionActions.compactBlocker` 统一前置条件；忙时面板里 `MUTATING` 模式命令已禁用；压缩结果/失败由 `ConversationState.onCompactionFinished/Failed` 推 pending 行，不重复提示。
- [x] 每项先加可失败的 controller/service 测试，完成后执行桌面模块测试。
  - `SessionActionsTest` 3 例（先红后绿）；桌面端全量 93/93 绿。

## Task 4：技能和后台任务管理（已完成）

- [x] 技能重载/选择、后台任务取消/查看结果，核对 API 与权限要求后分别实现。
  - 核对结果：核心库没有单技能持久启停 API（`SkillCatalog`/`ReloadableSkillTool` 只有整目录 reload）；单次按名挂载走 `submit(text, skillName)`，本任务不擅自新增持久选择状态——技能侧交付整体重载与只读列表。
  - 任务取消保留 TextInputDialog 确认输入 id；查看结果由 Task 2 的 `/tasks` 结果摘要承担。
- [x] 确认动作、处理任务已结束/未知 id/并发取消。
  - 修复真实 bug：`/task-kill` 原先只调 `registry.kill` 没调 `state.markBackgroundKilled`，导致 ⏱ 面板一直转且结果永远不到；按真相源顺序「先 registry 后 state」补齐。
  - `BackgroundActionsTest` 3 例（先红后绿）覆盖空 id、成功/失败文案区分；桌面端全量 96/96 绿。

## Task 5：Goal、Hooks、插话与收尾（已完成）

- [x] Goal 创建/状态/暂停/恢复/停止与当前 session 状态正确同步。
  - 已有 `DesktopController.submit()` 分支完整复用 `GoalManager`，并在 `replayIfResumed()` 恢复快照；无需改动。
- [x] Hooks 展示、信任状态和执行失败反馈，不泄漏脚本内容。
  - 修复真实泄漏：`/hooks` 原先把 `hook.command()`（可能含 token）推到对话流；`HooksView.list` 只列事件/matcher/来源/超时，失败反馈只报阶段。
  - `HooksViewTest` 3 例（含 `sk-live-*` 合成凭据断言不可见，先红后绿）。
- [x] 回合中插话复用 `CodingAgent.interject` 并覆盖取消/换会话。
  - 已有 `/interject` 分支直接调 `CodingAgent.interject`；取消/换会话由既有 `SessionSwitchGuardTest` 与 `QueueDrainTest` 覆盖。
- [x] 自动压缩状态与进度完整呈现；更新 README 和实现索引。
  - 压缩进度由 `StatusBarPane.updateUsage` + `StatusText.format(state.isCompacting(), compactElapsedNanos())` 每帧呈现，结果/失败由 `ConversationState.onCompactionFinished/Failed` 推行。
  - 桌面 README 新增「能力面板」一节，写明三种入口、忙闲语义与钩子不展示脚本的安全底线。核心 `implementation-map.md` 是核心库导览，无桌面章节，不硬塞。

## 验证与提交

- 每任务先测试红、最小实现、测试绿；重交互功能必要时用桌面冒烟验证。
- 每阶段单独提交，提交正文中文：`feat: 桌面端接入核心能力面板` 等。
- 本轮验证：桌面端 99/99 绿（新增 4 个测试类共 18 例）；核心模块全量因 Windows `cat`/WSL 平台用例失败（AGENTS.md 已知差异），与本任务无关。
