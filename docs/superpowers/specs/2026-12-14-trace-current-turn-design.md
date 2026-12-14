# 执行追踪：输入旁入口 + 仅看当前回合

- 日期：2026-12-14
- 状态：**已被 `2026-12-14-trace-per-user-message-design.md` 取代**（用户明确要求按钮在用户消息气泡右侧，不在输入框）——保留作历史记录
- 对应一期：`2026-12-13-conversation-trace-design.md`（本设计只改 **UI 入口与显示范围**，不动采集与存储格式）

## 目标

让追踪面板与「我正在看的这条回复」一一对应：输入区旁点一下，看到的就是**当前这一轮**（turn）的执行链路，不需要在下拉框里找是哪一轮。

## 需求解读

- 「以每轮对话为维度」= 追踪的组织单位是一个 turn（一期已按 `<sessionId>/<turnId>.jsonl` 存，无需改格式）。
- 「对话输入旁增加追踪按钮」= 入口从顶栏移到输入框工具行，与 ⌘ 能力按钮并列。
- 「仅显示本次对话的执行追踪」= 面板去掉回合选择下拉，只渲染当前 turn 一份快照。

## 改动范围

| 位置 | 现状 | 目标 |
| --- | --- | --- |
| `TopBar` | `⏱ 追踪` 按钮 | 移除（避免两个入口） |
| `ComposerPane` | ⌘ / ＋ / 回车发送 / 模型 / 发送停止 | 加 ⏱ 按钮，暴露 `setOnTrace(Runnable)`；回调放左侧按钮组，**不进 `actions`**（忙闲切换会冲掉） |
| `TracePanel` | `ComboBox<Long>` 回合选择 + `offer`/`setTurns` 多回合 | 去掉下拉；`show(TurnTrace)` 只渲染一份；空 turn 显示「当前回合暂无追踪」 |
| `DesktopController` | 回合结束 `offer(snapshot)`；换会话 `setTurns(load(sessionId))` | 新增 `currentTrace()`：优先内存快照（回合进行中/刚结束），无回合时从磁盘取该会话最新 turn；回合结束 `show(snapshot)`；换会话清空面板 |
| `TraceStore` | `load(sessionId)` 整批读 | 新增 `loadLatest(sessionId)`：按 turnId 数值取最大的一份 |
| `DesktopLauncher` | `topBar.setOnTrace(...)` 显隐 + 整批 load | `composer.setOnTrace(...)` 显隐 + `tracePanel.show(controller.currentTrace())` |

## 关键决策

1. **当前 turn 的定义**：`assembled.trace().turnId()` 在回合中返回活跃 turnId，`snapshot()` 非空即当前回合；没开始过回合（`turnId == -1` / 空快照）时回退到磁盘最新 turn。这样「点按钮看当前」在回合前、中、后都成立。
2. **不保留回合下拉**：一期设计里下拉是为「回看历史回合」；本需求明确「仅显示本次」，历史回合仍留在 JSONL 里，需要时直接看文件，不给 UI 增加歧义。
3. **失败隔离不变**：追踪读盘失败只 WARN、面板显示空态，不影响对话。
4. **按钮状态**：不做选中态高亮——面板显隐由调用方决定，沿用一期 `setOnTrace` 的薄回调风格。

## 非目标

- 不改 `agent/trace` 采集链路与事件模型。
- 不改 JSONL 格式与存档位置。
- 不做父子 span、瀑布图（二期范围）。
- 不改命令面板（⌘ 入口）。

## 验证

- 先写 `TraceStoreTest.loadLatest*` 红测（取最大 turnId、空目录返回 empty），再实现转绿。
- 桌面端全量测试（`mvn -pl springai-code-tui-desktop -am test` 加 `-Dtest=...` 指定桌面测试类，绕开核心模块 Windows 平台用例）。
- 冒烟：点追踪按钮能看到当前回合时间线；换会话后点按钮显示空态或新会话最新回合。
