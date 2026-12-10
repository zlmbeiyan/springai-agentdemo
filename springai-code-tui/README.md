# springai-code-tui（agent 核心库）

编码智能体的 **agent 核心**：装配、模型接入、工具、会话、权限、子 agent、MCP、Skills、上下文压缩、
goal 循环。它不再提供可运行的命令行界面——**唯一交互入口是
[`springai-code-tui-desktop`](../springai-code-tui-desktop/README.md)（JavaFX 桌面端）**。

> 2026-12-10 起，原 TUI（TamboUI 行内渲染）与 headless（`-p`）两种命令行形态已移除。
> 仓库里的 `docs/guide/`、`docs/implementation-map.md` 与历史 release notes 仍描述 TUI，
> 保留作为实现索引与决策记录，不再是当前入口的使用说明。

## 它提供什么

| 能力 | 关键类 / 接缝 |
| --- | --- |
| 装配入口 | `CodeTuiApplication.assemble(...)`，桌面端与测试共用 |
| UI 接缝 | `agent.seam.AgentListener`（事件 / 模态 / 回合）；桌面端实现自己的 listener |
| 共享状态 | `agent.state.ConversationState`（同步的真相源、模态队列、输出行；脏位通告在 `agent.state.update`） |
| 模型 | 六家 provider：DeepSeek / 智谱 GLM / 通义千问 / Anthropic / OpenAI / OpenCode Go |
| 工具与权限 | `AgentTools` 装饰链 + `PermissionEngine` 四档模式 |
| 会话 | `FileSessionRepository`（`<root>/.codetui/sessions/`）、压缩、恢复、fork |
| 扩展 | MCP（stdio / Streamable HTTP）、Skills、子 agent、hooks、长期记忆 |
| 自主循环 | `agent.goal.GoalManager` / `GoalEvaluationRunner` |

## 构建

```bash
# 只构建本模块及其依赖（库产物 target/springai-code-tui.jar）
mvn -pl springai-code-tui -am package -DskipTests

# 测试（-am 不可省：compile 依赖同仓库 springai-tamboui-inline-patch）
mvn -pl springai-code-tui -am test

# 单个测试类
mvn -pl springai-code-tui -am test -Dtest='SomeTest' -Dsurefire.failIfNoSpecifiedTests=false
```

## 桌面端

```bash
mvn -pl springai-code-tui-desktop -am package -DskipTests
powershell -ExecutionPolicy Bypass -File ..\scripts\pack-desktop.ps1   # Windows
./scripts/package-desktop.sh                                          # macOS / Linux
```

产物：`springai-code-tui-desktop/target/dist/CodeTui/CodeTui.exe`（整个 `CodeTui` 目录一起分发）。

## 安全

**不是安全沙箱。** 权限层只决定「要不要做这一步」，批准后即以当前用户权限执行，不受目录边界约束。
只在可随意丢弃、被 Git 干净纳管的目录中运行。完整说明见
[`docs/guide/security.md`](docs/guide/security.md)（TUI 时代的文档，安全边界仍适用）。
