# 运行时状态目录迁移到 `~/.codetui`

日期：2026-12-11
状态：已实施

## 1. 目标

把**运行时状态**（会话、记忆、附件、上次用的模型、思考强度、桌面端思考存档）从
`<项目根>/.codetui` 搬到用户目录 `~/.codetui`，启动时从那里读取历史会话；
升级后旧数据自动复制过来，不丢历史。

## 2. 非目标

- 不动**项目配置**：`permissions.json`（项目层）、`mcp.json`（项目层）、`hooks.json`、
  项目级 skills/agents、`AGENTS.md` 仍留在 `<项目根>/.codetui`。它们随仓库分发
  （clone 别人的仓库时那些 deny 规则本来就在保护你），搬走会改变安全语义。
- 不改会话文件格式（`FileSessionRepository` 的 DTO 一个字没动）。
- 不改用户级配置路径（`~/.codetui/permissions.json` 等本来就在用户目录）。

## 3. 事实依据（改动前的实际路径）

| 数据 | 改动前 | 代码位置 |
| --- | --- | --- |
| 会话 | `<root>/.codetui/sessions` | `AgentTools:701`、`CodeTuiApplication:230`、`SessionSidebar:103` |
| 记忆 | `<root>/.codetui/memory` | `AgentTools.memoryDir` |
| 附件 | `<root>/.codetui/artifacts` | `AgentTools:557,568`、`McpRegistry:173`、`TaskResultStore:54`、`MediaExternalizingCallback:243` |
| 上次模型 | `<root>/.codetui/model.json` | `ModelPreference.fileFor` |
| 思考强度 | `<root>/.codetui/thinking.json` | `ThinkingConfigStore.fileFor` |
| 桌面设置 | `~/.codetui/desktop-settings.env` | `DesktopSettings.defaultFile`（已是用户目录） |
| 桌面思考存档 | `<root>/.codetui/desktop/reasoning` | `ReasoningLog.dirFor` |

`FileSessionRepository.PersistedSession` **没有** projectPath 字段——「哪个项目的会话」完全由目录表达，
这是下面「按项目分区」的直接原因。

## 4. 设计

### 4.1 单一解析点 `CodeTuiHome`

`io.github.javaside.springai.codetui.agent.storage.CodeTuiHome`：

```
~/.codetui/
├── sessions/<项目键>/<sessionId>.json
├── memory/<项目键>/
├── artifacts/<项目键>/
├── desktop/reasoning/<sessionId>/
├── desktop-settings.env
├── model.json
├── thinking.json
└── （用户级 permissions.json / mcp.json / hooks.json / skills / agents / AGENTS.md，保持原样）
```

- 根目录：`~/.codetui`，可用 `-Dcodetui.home=<path>` 覆盖（排查、便携安装、测试隔离）。
- 项目键：`<目录名小写>-<绝对路径 SHA-256 前 8 位>`，如 `springai-agentdemo-1a2b3c4d`。
  只取目录名会撞车，只用哈希没法肉眼辨认。

### 4.2 老数据迁移

`CodeTuiHome.ensureProjectState(root)`：

- 复制 `<root>/.codetui/{sessions,memory,artifacts,model.json,thinking.json}` 到新位置；
- **只复制、不删除**（迁移出错时旧数据还在）；
- 目标目录已有内容则整批跳过（不覆盖用户新产生的数据）；
- 失败只记 WARN，绝不阻断启动。

调用点两处：`CodeTuiApplication.assemble`（任何入口都覆盖）与 `DesktopLauncher.start`
（必须早于 `sidebar.refresh`——装配是异步的，等它跑完首帧列表已经空了）。

### 4.3 测试隔离

新增测试扩展 `TempCodeTuiHome`（核心与桌面端各一份），通过
`META-INF/services/org.junit.jupiter.api.extension.Extension` + `junit-platform.properties`
的自动发现全局注册，**每个测试方法一个临时 `~/.codetui`**。

不隔离的后果是实测到的：`ModelPreferenceTest` 写进共享 home 后，
`CodeTuiApplicationModelRestoreTest.noMemoryChangesNothing` 立刻变红——测试之间通过
`model.json` 互相污染。

## 5. 风险

- `DangerousPaths` 里 `<root>/.codetui/{memory,sessions,artifacts}` 的白名单条目现在成了死规则
  （这些目录不再落项目内），保留无害，未改。
- 用户级配置（permissions/mcp/hooks/skills/agents）仍用 `user.home` 拼路径，
  不认 `-Dcodetui.home`；它们本来就在 `~/.codetui`，本次不动以缩小风险面。
- 会话目录按项目分区后，侧栏只列当前项目的会话——跨项目「串会话」在结构上不再可能。

## 6. 验证

- `CodeTuiHomeTest`（6）：根目录覆盖、分区键、用户偏好、迁移复制、不覆盖、空操作。
- 受影响的既有用例已按新语义更新断言：`ModelPreferenceTest`、`ThinkingConfigStoreTest`、
  `ProviderRegistryThinkingTest`、`AgentMemoryToolsTest`、`TaskResultStoreTest`。
- 相关类单跑全绿（核心 53 + 装配/媒体 8 + 桌面 19）。
