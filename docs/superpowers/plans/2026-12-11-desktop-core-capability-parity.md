# 桌面端核心能力对齐计划

设计：[桌面端与 agent 核心能力对齐](../specs/2026-12-11-desktop-core-capability-parity-design.md)。

## Task 1：能力面板骨架

- [ ] 测试命令注册、过滤、空态、焦点/关闭事件与禁用状态并先见红。
- [ ] 在 composer 或工具栏加「能力」入口；输入 `/` 打开面板，键盘上下选中、Enter 执行/打开、Esc 关闭并还焦点。
- [ ] 命令项采用结构化定义（id/title/description/mode/handler），不将命令文本送入模型。

## Task 2：只读核心视图

- [ ] `/context` 展示 token 估算、事件分类、窗口与压缩状态，读取 `CodingAgent.contextStats()`。
- [ ] `/skills` 展示当前项目/用户技能及说明，复用装配时的 catalog/reloadable tool。
- [ ] `/tasks` 展示后台任务状态、耗时与结果摘要，复用 registry 的快照 API。
- [ ] 覆盖未装配、空数据、切换 session、长列表和异步更新。

## Task 3：会话和压缩操作

- [ ] `/fork` 确认后调用 `forkSession`，建立新 session 并刷新侧栏/回放。
- [ ] `/compact` 忙时禁用；空闲时后台请求手动压缩，结果与失败可见。
- [ ] 每项先加可失败的 controller/service 测试，完成后执行桌面模块测试。

## Task 4：技能和后台任务管理

- [ ] 技能重载/选择、后台任务取消/查看结果，核对 API 与权限要求后分别实现。
- [ ] 确认动作、处理任务已结束/未知 id/并发取消。

## Task 5：Goal、Hooks、插话与收尾

- [ ] Goal 创建/状态/暂停/恢复/停止与当前 session 状态正确同步。
- [ ] Hooks 展示、信任状态和执行失败反馈，不泄漏脚本内容。
- [ ] 回合中插话复用 `CodingAgent.interject` 并覆盖取消/换会话。
- [ ] 自动压缩状态与进度完整呈现；更新 README 和实现索引。

## 验证与提交

- 每任务先测试红、最小实现、测试绿；重交互功能必要时用桌面冒烟验证。
- 每阶段单独提交，提交正文中文：`feat: 桌面端接入核心能力面板` 等。
