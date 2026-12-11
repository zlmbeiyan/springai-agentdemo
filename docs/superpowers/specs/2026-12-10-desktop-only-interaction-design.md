# 仅保留桌面端交互方式（移除 TUI 与 headless）设计

- 日期：2026-12-10
- 状态：已定案
- 相关：`docs/superpowers/specs/2026-12-10-code-tui-desktop-ui-design.md`（桌面端立项，其中「不删除 TUI」条被本文推翻）

## 目标

`springai-code-tui-desktop` 成为唯一交互入口；删除两条命令行形态：

1. TUI：`ui/CodeTuiView` 及其终端渲染体系（TamboUI/JLine 行内渲染、按键、scrollback、Markdown 终端排版）。
2. headless：`-p` 非交互模式与 `headless/` 包。

保留 `springai-code-tui` 作为**库**存在（桌面端依赖其 agent 核心与 `ConversationState`），不再提供可运行的 CLI 入口。

## 非目标

- 不改 `agent/` 包任何行为语义（本次只动 `ui/`、`headless/`、`CodeTuiApplication` 与构建/文档）。
- 不改桌面端现有 UI 行为与接缝契约。
- 不删除历史 release-notes 与 `docs/superpowers/specs|plans` 下的历史文档（它们记录当时的决策）。

## 已核准的依赖边界（2026-12-10 逐一核查）

| 结论 | 依据 |
|---|---|
| `ConversationState` 是桌面端唯一依赖的 ui 状态类 | 桌面端 import `ui.ConversationState`（+ `OutputLine` / `Status`） |
| `ConversationState` 的同包依赖只有 `DiffRenderer` 与 `HistoryReplay` | `grep '^import io.github...ui.' ui/ConversationState.java` 仅命中这两类同名引用 |
| `agent/` 对 ui 的依赖只有 `ui.update` 的脏位接口 | 7 处 import 全部是 `UiChangeListener` / `UiChangeSource` / `UiDirty` |
| `ui.update.UiChangeListener` 被桌面端实现 | `DesktopUiListener implements UiChangeListener` |
| 其余 ui 类的引用者只有 `CodeTuiView`（及其内部渲染链） | 逐类 grep 引用文件，`GitSnapshot` 仅 `CodeTuiView`；`ContextUsage` 仅 `CodeTuiView` + `ContextUsageRefreshController` |
| `headless/` 只被 `CodeTuiApplication.main` 引用 | `grep HeadlessRunner` 仅 `CodeTuiApplication` |

## 删除清单

**TUI 交互与终端渲染（删除）**

- `ui/CodeTuiView.java`
- `ui/AttentionTracker.java`、`ui/TerminalAttention.java`
- `ui/InlineRenderBatch.java`、`ui/ScreenCleaner.java`、`ui/StatusBar.java`、`ui/Theme.java`
- `ui/MarkdownRenderer.java`、`ui/MarkdownTable.java`、`ui/SyntaxHighlighter.java`
- `ui/ScrollbackPrinter.java`、`ui/SegmentedWrap.java`、`ui/TextWrap.java`
- `ui/ContextUsage.java`
- `ui/output/OutputCursor.java`、`ui/output/PhysicalOutputQueue.java`
- `ui/update/UiUpdateCoordinator.java`、`ui/update/ContextUsageRefreshController.java`
- `ui/ImageAttachmentInjector.java`（仅 TUI 输入框注入路径文本用）
- `headless/HeadlessRunner.java`、`headless/HeadlessAgentListener.java`

**保留（共享逻辑，桌面端依赖或后续复用）**

- `ui/ConversationState.java`、`ui/DiffRenderer.java`、`ui/HistoryReplay.java`
- ~~`ui/GitSnapshot.java`~~ —— **2026-12-11 复核后删除**：唯一调用方是已移除的终端 `/diff`、
  `/review`，桌面端无消费者。将来做 `/diff` 视图需重新实现取快照逻辑。
- `ui/DetectedImage.java`、`ui/ImageAttachmentDetector.java` —— 2026-12-11 移入 `agent.media`
  （魔数嗅探、尺寸解析、张数上限本就在该包，留在 UI 包等于让 UI 反向定义媒体判定口径），
  桌面端图片输入可复用。
- `ui/update/UiChangeListener.java`、`UiChangeSource.java`、`UiDirty.java`
- `ui/package-info.java`（改写为共享状态域说明）

> **2026-12-11 追加（包内化）**：`ui` 包整体撤销。`ConversationState`、`DiffRenderer`、
> `HistoryReplay`、`package-info` 与 `update/` 三件迁入 **`agent/state`（含 `agent/state/update`）**，
> 理由：这些类的生产方全在 agent 内部（7 个类实现 `UiChangeSource`，`CodingAgent` /
> `PermissionRequest` 直读 `DiffRenderer`），留在 `ui` 等于让 agent 反向依赖 UI 层。
> 上面保留清单里的 `ui.X` 路径一律按 `agent.state.X` 读；桌面端 import 已同步。

## 入口裁剪

`CodeTuiApplication` 保留 `assemble(...)` 与装配辅助方法；删除：

- `main(...)`（TUI 与 headless 的分叉全部消失）
- `hasHelpFlag` / `usageText` / `applyRenderDiagFlags` / `hasPrintFlag` / `headlessPrompt` / `outputLastMessagePath` / `resumeFlagValue` / `resolveResumeTarget`（main 与 headless 专用）
- `import ui.CodeTuiView`、`import headless.HeadlessRunner`

保留：`assemble` 及其用到的 `createProviderRegistry` / `wrap` / `restoreLastModel` / `overBroadRootNotice` / `envFlag` / `hasContinueFlag` / `hasBypassFlag` / `startupMode` / `diagnosticTogglesNotice`。

## 构建与发行

- `springai-code-tui/pom.xml`：移除 `maven-jar-plugin` 的 `<mainClass>`；移除 `-Pdist` profile 与 `src/package`（CLI 发行脚本）。
- 桌面端打包脚本仍需要 `springai-code-tui/target/springai-code-tui.jar`（原样保留 `finalName`），不改。

## 风险与取舍

| 风险 | 处置 |
|---|---|
| 大量 TUI 测试随被测类一起失效 | 删除被测类对应的测试；保留 `ConversationState` / `DiffRenderer` / `HistoryReplay` / 脏位接口的测试 |
| 文档大面积描述 TUI | 先改根 README / AGENTS / CONTRIBUTING / code-tui README 的入口与构建段；历史 spec/plan/release-notes 保留 |
| 以后想在终端用 | 已明确放弃；如需恢复，从 git 历史取回，不保留半套代码 |
| 桌面端 `assemble(..., tuiMode=true, ...)` 语义 | 参数保留，行为不变（桌面端继续接 goal/todo 提醒线），仅注释更新 |

## 验收

1. `mvn -pl springai-code-tui -am test` 全绿。
2. `mvn -pl springai-code-tui-desktop -am test` 全绿。
3. `mvn -pl springai-code-tui-desktop -am package -DskipTests` 成功，`springai-code-tui.jar` 仍产出。
4. 仓库内不再有 `CodeTuiView` / `HeadlessRunner` 的编译引用。
