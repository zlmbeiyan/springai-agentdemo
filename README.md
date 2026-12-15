# Spring AI Agent 桌面版

基于 Spring AI 的**编码智能体桌面客户端**：JavaFX 界面 + 复用 `springai-code-tui` 的 agent 链路，
用 `jpackage` 打成双击即用的自包含程序（内含 JRE，目标机不用装 Java）。

给它一个任务，它会自己读代码、改文件、跑命令、跑测试；需要你拍板的地方（工具审批、计划确认、
模型反问）会弹窗问，回答完继续干。

**[⬇️ 下载桌面端](https://github.com/javaside/springai-agent/releases/latest)** ·
[变更日志](CHANGELOG.md) ·
[参与贡献](docs/CONTRIBUTING.md) ·
[安全策略](docs/SECURITY.md)

## 能做什么

| 能力 | 说明 |
| --- | --- |
| 多轮对话 | 流式输出、Markdown 渲染（表格 / 代码块 / 列表），代码块自带复制按钮 |
| 工具调用 | 读写文件、搜索、执行命令、TodoWrite 等；连续调用合并成一组，一行一次调用（`读取 x 文件`、`执行 xxx`，运行中 → 完成 / 失败），点开可看该次调用的具体入参 |
| 审批与计划 | 权限审批、计划审批、模型反问三类内联卡片；可「允许一次 / 本会话允许 / 永久允许 / 拒绝」，审批卡只展示要判断的目标、不附原始入参 |
| 输入 | 回车发送（默认）：`Enter` 发送、`Shift+Enter` 换行，可关掉改为 `Ctrl+Enter` 发送 |
| 思考过程 | 支持 reasoning 的模型会显示可折叠的思考块，回合结束收起为「已思考」 |
| 多 provider | DeepSeek、智谱 GLM、通义千问、Anthropic、OpenAI、OpenCode Go，各自独立 key / 端点 / 模型清单 |
| 会话 | 侧栏切换历史会话，落盘后可恢复 |
| 子 Agent | 并发委派的 `Task` / `ParallelTasks`（来自 code-tui 的 agent 核心） |

## 快速开始

### 1. 打包出可执行程序

```powershell
# Windows（需 mvn 在 PATH、JAVA_HOME 指向 JDK 17+）
powershell -ExecutionPolicy Bypass -File scripts\pack-desktop.ps1
```

```bash
# macOS / Linux
./scripts/package-desktop.sh
```

产物在 `springai-code-tui-desktop/target/dist/CodeTui/`，`CodeTui.exe` 双击运行，**整个目录一起分发**
（exe 只是启动器，依赖与 JRE 在同级目录）。

### 2. 配置模型

首次启动没有配 key 也能进主界面，点左下角「⚙ 设置」在左侧选「模型」按 provider 填 key、可选填 Base URL 与
模型清单，保存后立即重连。配置存在 `~/.codetui/desktop-settings.env`。

优先级：**设置文件 > 环境变量**（`DEEPSEEK_API_KEY`、`ZHIPU_API_KEY`、`DASHSCOPE_API_KEY`、
`ANTHROPIC_API_KEY`、`OPENAI_API_KEY`、`OPENCODE_GO_API_KEY`），空值不覆盖环境变量。

### 3. 使用

在工作目录里启动程序，它就在那个目录干活。**运行时状态**（会话、记忆、附件、上次用的模型、
思考强度）落在用户目录 `~/.codetui/`，按项目分区（`~/.codetui/sessions/<项目键>/` 等），
不再写进工作区；**项目配置**（`permissions.json`、`mcp.json`、`hooks.json`、项目级 skills/agents）
仍在该目录的 `.codetui/` 下，随仓库分发。旧版本留在工作区 `.codetui/` 里的状态会在首次启动时
自动复制到用户目录（只复制、不删除）。
细节见 [springai-code-tui-desktop/README.md](springai-code-tui-desktop/README.md)。

## 仓库结构

| 模块 | 角色 |
| --- | --- |
| `springai-code-tui-desktop` | **本仓库的主角**：JavaFX 桌面端，唯一交互入口（复用 agent 核心与 `agent.state.ConversationState`），jpackage 打自包含 exe |
| `springai-code-tui` | agent 核心库（装配、工具、会话、权限、子 agent；TUI 与 headless 已移除） |

## 开发

```bash
# 测试（-am 保证顺带构建 desktop 依赖的核心库，否则会用本地仓库里的旧 jar）
mvn -pl springai-code-tui-desktop -am test

# 只重跑打包（改的是资源 / CSS / JS）
powershell -ExecutionPolicy Bypass -File scripts\pack-desktop.ps1 -SkipBuild
```

- 贡献约定、打包脚本的四个坑：[CONTRIBUTING.md](docs/CONTRIBUTING.md)
- 给 AI 编码智能体的项目说明：[AGENTS.md](AGENTS.md)
- code-tui 源码导览：[springai-code-tui/docs/implementation-map.md](springai-code-tui/docs/implementation-map.md)
- 历史发版说明：[docs/release-notes](docs/release-notes)

## 安全

- 安全漏洞请**不要开公开 issue**，见 [SECURITY.md](docs/SECURITY.md)。
- 桌面端**没有沙箱**：agent 能以你的权限读写文件、执行命令。这是已知且被接受的风险，不作为漏洞受理。

## 许可

本项目以 [Apache License 2.0](LICENSE) 开源（另见 [NOTICE](NOTICE)），Copyright 2026 Xinghua Zhou。
桌面端发布包会分发第三方 jar，故包内随附 `LICENSE` 与 `NOTICE`。

按 Apache 2.0 的「AS IS」条款不提供任何担保——agent 开放了本机文件系统与 shell 的实质性访问，
且**不是安全沙箱**，请先读 [SECURITY.md](docs/SECURITY.md) 与桌面端 README 的「安全声明」。
