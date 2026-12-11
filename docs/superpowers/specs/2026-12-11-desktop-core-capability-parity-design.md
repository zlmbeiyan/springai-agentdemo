# 桌面端与 agent 核心能力对齐

- 日期：2026-12-11
- 状态：分阶段实施

## 目标

让桌面用户能发现并使用核心已提供且适合交互界面的能力。保持 `springai-code-tui-desktop` 为唯一 UI，复用核心服务，不复制业务规则。功能按只读、会话操作、后台/高影响操作逐层接入。

## 能力矩阵

| 能力 | 核心入口 | 桌面现状/阶段 |
|---|---|---|
| 对话、工具、审批/计划/问询 | `CodingAgent` + `AgentListener` | 已有 |
| 会话列表/恢复 | `DesktopSessionBridge` / Controller | 已有 |
| 上下文用量 | `CodingAgent.contextStats()` | 首批命令面板接入 |
| 技能查看/选择/重载 | `SkillCatalog` / `ReloadableSkillTool` | 首批只读查看，后续选择/重载 |
| 后台任务 | `BackgroundTaskRegistry` | 首批只读列表；取消/取结果后续 |
| 会话 fork | `CodingAgent.forkSession` | 第二阶段，操作确认与切换 |
| 手动压缩 | `CodingAgent.requestCompaction` 等 | 第二阶段，忙闲状态与失败反馈 |
| Goal 控制 | `GoalManager` | 后续完整状态/创建/暂停/恢复/停止；当前只有恢复线 |
| Hooks | `HookRegistry` | 后续查看/启停/信任提示；执行沿用核心授权 |
| 回合中插话 | `CodingAgent.interject` | 后续输入控件动作 |
| 自动压缩 | 核心 advisor/策略 | 已随对话链运行；桌面状态仅部分显示 |

## 交互设计

增加显式「命令/能力」入口及快捷键 `/` 聚焦搜索。命令定义为稳定 id、标题、说明、忙闲条件、执行器；JavaFX 控件只负责呈现和路由，不把命令文本伪装成用户 prompt。命令按权限标只读或会改变会话，写操作展示确认和结果。执行核心调用需遵守 FX 线程规则：耗时动作后台执行，状态通过 `ConversationState`/listener 或 Platform.runLater 回 UI。

首阶段交付 `/context`、`/skills`、`/tasks` 只读视图，并暴露面板键盘导航、Escape 关闭、无匹配和空态。第二阶段逐项加入 compact/fork、skills 管理、task cancel/result。后续接 goal、hooks 与插话。

## 非目标

不恢复 TUI/headless，不重建旧斜杠命令解释器，不在桌面模块复制核心能力、不绕过权限系统、不在首阶段接写操作命令。

## 线程和错误

命令路由必须引用当前活动 session/assembled 快照，换会话后旧异步回调不能污染新视图。执行异常显示用户可读错误且日志可诊断；秘密和完整 hook 命令不得写进 UI 错误。

## 验收

各阶段均覆盖可见入口、键盘交互、会话切换、忙碌状态、空态、异常反馈和 FX 线程；核心逻辑仍由核心 API 完成。桌面端测试遵循模块命令 `mvn -pl springai-code-tui-desktop -am test`。按阶段合并，首阶段完成后再决定写操作范围。
