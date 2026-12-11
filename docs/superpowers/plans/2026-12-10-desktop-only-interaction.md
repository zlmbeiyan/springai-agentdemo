# 仅保留桌面端交互方式 Implementation Plan

> **For agentic workers:** 按任务顺序执行，每步完成后跑对应验证。设计依据：`docs/superpowers/specs/2026-12-10-desktop-only-interaction-design.md`。

**Goal:** 删除 TUI 与 headless，只保留 `springai-code-tui-desktop` 作为唯一交互入口，`springai-code-tui` 降为库。

**Architecture:** 保留 `agent/` 与 `ConversationState` 及其共享逻辑；删除终端渲染域与 headless 消费者；`CodeTuiApplication` 只留 `assemble(...)`。

**Tech Stack:** Java 17、Maven 3.9+、JavaFX 21。

## Global Constraints

- 语言级别锁 17；注释写**为什么**，中文。
- 测试命令必须带模块作用域与 `-am`：
  `mvn -pl springai-code-tui -am test`
  `mvn -pl springai-code-tui-desktop -am test`
- 分支 `feature/code-tui-desktop`；不直接提交 `main`。
- 不碰 `agent/` 的行为语义。若确需改动，单独提交并跑全量回归。
- 每步删完立即编译，不要攒到最后一次性面对几百个错误。

---

### Task 1: 删除 TUI 渲染类与 headless

**Files（删除）：**
- `springai-code-tui/src/main/java/.../ui/CodeTuiView.java`
- `ui/AttentionTracker.java`、`ui/TerminalAttention.java`、`ui/InlineRenderBatch.java`
- `ui/ScreenCleaner.java`、`ui/StatusBar.java`、`ui/Theme.java`
- `ui/MarkdownRenderer.java`、`ui/MarkdownTable.java`、`ui/SyntaxHighlighter.java`
- `ui/ScrollbackPrinter.java`、`ui/SegmentedWrap.java`、`ui/TextWrap.java`
- `ui/ContextUsage.java`、`ui/ImageAttachmentInjector.java`
- `ui/output/OutputCursor.java`、`ui/output/PhysicalOutputQueue.java`
- `ui/update/UiUpdateCoordinator.java`、`ui/update/ContextUsageRefreshController.java`
- `headless/HeadlessRunner.java`、`headless/HeadlessAgentListener.java`

- [ ] **Step 1: 删除上述文件**（`git rm`）
- [ ] **Step 2: 不改其他文件先编译**，预期只有 `CodeTuiApplication` 与测试报错——据此确认删除边界没有漏掉共享类。

### Task 2: 裁剪 `CodeTuiApplication`

**Files:**
- Modify: `springai-code-tui/src/main/java/.../CodeTuiApplication.java`

- [ ] **Step 1:** 删除 `main(...)`、`hasHelpFlag`、`usageText`、`applyRenderDiagFlags`、`hasPrintFlag`、`headlessPrompt`、`outputLastMessagePath`、`resumeFlagValue`、`resolveResumeTarget`；删除 `CodeTuiView` / `HeadlessRunner` import。
- [ ] **Step 2:** 更新类注释与 `Assembled` 注释（不再提 TUI/headless）。
- [ ] **Step 3:** `mvn -pl springai-code-tui -am compile` 应通过。

### Task 3: 清理测试

**Files（删除）：**
- `src/test/java/.../ui/CodeTuiView*Test.java`（全部）
- `ui/CacheHitStatusBarWidthTest.java`、`ui/RetryStatusBarWidthTest.java`、`ui/StatusBarTest.java`
- `ui/MarkdownRendererTest.java`、`ui/MarkdownRendererTableTest.java`、`ui/MarkdownTableTest.java`
- `ui/ScrollbackPrinterTest.java`、`ui/RawDiffChannelTest.java`（若仅测 CodeTuiView 通道）
- `ui/ContextUsage*Test.java`
- `headless/*Test.java`、`HeadlessStartupTest.java`

- [ ] **Step 1:** 删除上列测试。
- [ ] **Step 2:** `mvn -pl springai-code-tui -am test-compile`，按报错逐个处理仍引用已删类的测试。
- [ ] **Step 3:** `mvn -pl springai-code-tui -am test` 全绿。

### Task 4: 构建与发行配置

**Files:**
- Modify: `springai-code-tui/pom.xml`
- Delete: `springai-code-tui/src/package/`（assembly.xml 与 bin 脚本）

- [ ] **Step 1:** 移除 `maven-jar-plugin` 的 `<mainClass>`。
- [ ] **Step 2:** 移除 `-Pdist` profile 与 `src/package`。
- [ ] **Step 3:** `mvn -pl springai-code-tui -am package -DskipTests` 成功，确认 `target/springai-code-tui.jar` 存在。

### Task 5: 更新文档

**Files:**
- Modify: `README.md`（第 6 步与运行方式改为桌面端）
- Modify: `AGENTS.md`（模块表、构建命令、桌面端定位）
- Modify: `../../CONTRIBUTING.md`（去掉 TUI/headless 的测试与打包说明）
- Modify: `springai-code-tui/README.md`（改为「库 + 桌面端入口」说明）
- Modify: `springai-code-tui/docs/implementation-map.md`（顶部加一句：TUI 已移除，本文档保留为历史实现索引）

- [ ] **Step 1:** 更新上述入口级文档。
- [ ] **Step 2:** 不重写历史 spec/plan/release-notes。

### Task 6: 最终验证

- [ ] `mvn -pl springai-code-tui -am test`
- [ ] `mvn -pl springai-code-tui-desktop -am test`
- [ ] `mvn -pl springai-code-tui-desktop -am package -DskipTests`
- [ ] `git status` 确认只剩预期改动，`grep -r CodeTuiView|HeadlessRunner` 无编译引用。

## 提交

建议拆两个提交：

1. `refactor: 移除 TUI 与 headless，只保留桌面端交互入口`
2. `docs: 同步桌面端为唯一入口的说明`
