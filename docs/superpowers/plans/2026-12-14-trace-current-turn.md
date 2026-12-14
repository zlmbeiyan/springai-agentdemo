# 实施计划：追踪仅看当前回合 + 输入旁入口

> **已被 `2026-12-14-trace-per-user-message.md` 取代**——按钮位置按用户口述改为「用户消息气泡右侧」，保留作历史记录。

对应设计：`docs/superpowers/specs/2026-12-14-trace-current-turn-design.md`

## Task 1：TraceStore 支持只读最新回合（已完成）

- [x] 先写 `TraceStoreTest`：`loadLatest` 取 turnId 数值最大者、空目录/空回合返回 empty。先见红（方法不存在，编译失败）。
- [x] 实现 `loadLatest(sessionId)`：复用 `load(sessionId)` 取最后一个（已按数值升序），不另写扫描/排序逻辑。
- [x] 测试转绿：`TraceStoreTest` 8/8。

## Task 2：TracePanel 去掉回合下拉，只显示当前回合（已完成）

- [x] 删除 `ComboBox<Long>` 与 `turns` 列表；`offer`/`setTurns` 合并为 `show(TurnTrace)`。
- [x] 空 trace 显示「当前回合暂无追踪」；汇总行 + 事件数 + 按 `startMillis` 稳定排序的卡片保留。
- [x] 无 TestFX，靠全量编译与冒烟验证。

## Task 3：ComposerPane 加追踪按钮，TopBar 移除（已完成）

- [x] `ComposerPane` 加 ⏱（round-button），放 `controls` 左侧按钮组（⌘ 旁），未进 `actions`（忙闲切换不会冲掉）。
- [x] 新增 `setOnTrace(Runnable)`；Tooltip「查看本轮执行追踪」。
- [x] `TopBar` 删除 trace 字段、样式、`setOnTrace`，避免双入口。

## Task 4：Controller 与 Launcher 接线（已完成）

- [x] `DesktopController.currentTrace()`：内存快照非空用它（回合中/刚结束），否则 `TraceStore.loadLatest`；`showCurrentTrace()` 推给面板。
- [x] 回合结束存档后 `tracePanel.show(trace)`；换会话 `tracePanel.show(null)`。
- [x] `DesktopLauncher`：`composer.setOnTrace(...)` 控制显隐 + `controller.showCurrentTrace()`；移除 `TraceStore` import。
- [x] `--smoke` 输出不变。

## Task 5：验证与收尾（已完成）

- [x] 桌面端全量测试 114/114 绿（新增 2 例），编译/打包通过。
- [x] 一期 plan 与 design 的 §4.6 加注记，指向本设计（旧描述标为历史记录）。
- [x] `git diff --check` 与 IDE 诊断无问题。
