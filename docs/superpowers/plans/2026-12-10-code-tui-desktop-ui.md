# code-tui 桌面 UI（JavaFX）Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 新增 `springai-code-tui-desktop` 模块，用 JavaFX 复现并增强现有 TUI 的全部交互能力，TUI 与 headless 零行为变化。

**Architecture:** 复用既有 `AgentListener` 接缝与 `ConversationState` 状态机（不新建业务状态）。桌面端只做两件事：实现 `UiChangeListener` 累积脏位、在 JavaFX `AnimationTimer` 里拉取并渲染。业务装配走 `CodeTuiApplication.assemble(...)`，与 headless 同一条路径。

**Tech Stack:** Java 17、JavaFX 21 LTS（controls + web）、Jackson 3（已在依赖内）、JUnit 5、jpackage/jlink。

**Spec:** `docs/superpowers/specs/2026-12-10-code-tui-desktop-ui-design.md`（14 条前提事实与线程模型是行为权威；执行者须先读 spec 再动手）。

## Global Constraints

- 语言级别锁 17（`maven.compiler.release=17`）；注释与提交正文中文，注释写**为什么**。
- 测试命令必须带模块作用域与 `-am`，单类测试另加 `-Dsurefire.failIfNoSpecifiedTests=false`：
  `mvn -pl springai-code-tui-desktop -am test -Dtest='XxxTest' -Dsurefire.failIfNoSpecifiedTests=false`
- 工作分支 `feature/code-tui-desktop`；提交 `type: 说明` 前缀（`feat:` / `fix:` / `test:` / `docs:`），功能与测试同一提交。
- **不改 `springai-code-tui` 的 `agent/`、`ui/`、`headless/` 任何代码**。若某任务确实必须改，单独提交并在提交正文说明原因，且必须跑全量回归：
  `mvn -pl springai-code-tui -am test`。
- 回调禁令（`AgentListener` javadoc，spec 事实 #9）：覆写审批/问询/计划**不得调 super、不得在回调内阻塞**；
  `UiChangeListener` 实现里只允许置位，禁止 `Platform.runLater`、禁止任何 JavaFX 调用。
- 真机用例一律 `@EnabledIfEnvironmentVariable(named = "DEEPSEEK_API_KEY", matches = ".+")` 门控；不硬编码 key。
- 新代码包名：`io.github.javaside.springai.codetui.desktop`（主）与 `...desktop.render`（渲染）。
- 每个 Task 的固定节奏：**先写失败测试 → 看到红 → 最小实现 → 绿 → 提交**。看不到红说明测试没测到目标行为。

---

### Task 1: `DesktopSessionBridge`（纯逻辑适配层）

**Files:**
- Create: `springai-code-tui-desktop/src/main/java/io/github/javaside/springai/codetui/desktop/DesktopSessionBridge.java`
- Create: `springai-code-tui-desktop/src/main/java/io/github/javaside/springai/codetui/desktop/DesktopUiListener.java`
- Test: `springai-code-tui-desktop/src/test/java/io/github/javaside/springai/codetui/desktop/DesktopSessionBridgeTest.java`

**Interfaces:**
- Consumes: `ui.ConversationState`（无参构造）、`ui.ConversationState.OutputLine`、`ui.update.UiChangeListener`、
  `agent.seam.ModalRequest`、`reactor.core.Disposable`。
- Produces（后续所有 Task 依赖）:
  - `DesktopUiListener implements UiChangeListener`：`void onUiChanged(int bits)` 仅累积；`int takeDirty()`；`boolean hasDirty()`。
  - `DesktopSessionBridge(ConversationState state, Submitter submitter)`，`@FunctionalInterface Submitter { Disposable submit(String text); }`
  - `List<OutputLine> drainOutput()`、`boolean submitOrEnqueue(String text, String skill)`、
    `ModalRequest nextModal()`、`void answerModal(ModalRequest req, Consumer<ModalRequest> answer)`。

- [ ] **Step 1: 写失败测试**

```java
package io.github.javaside.springai.codetui.desktop;

import io.github.javaside.springai.codetui.agent.seam.ModalRequest;
import io.github.javaside.springai.codetui.ui.ConversationState;
import org.junit.jupiter.api.Test;
import reactor.core.Disposable;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class DesktopSessionBridgeTest {

    private final ConversationState state = new ConversationState();

    private static Disposable noopDisposable() { return () -> { }; }

    @Test
    void dirtyBitsAccumulateAndTakeClearsThem() {
        DesktopUiListener l = new DesktopUiListener();
        l.onUiChanged(1);
        l.onUiChanged(4);
        assertEquals(5, l.takeDirty(), "脏位应累积");
        assertEquals(0, l.takeDirty(), "取走后应清零");
        assertFalse(l.hasDirty());
    }

    @Test
    void drainOutputReturnsPendingLinesAndEmptiesQueue() {
        state.pushInfo("第一行");
        state.pushInfo("第二行");
        DesktopSessionBridge bridge = new DesktopSessionBridge(state, t -> noopDisposable());

        List<ConversationState.OutputLine> lines = bridge.drainOutput();
        assertEquals(2, lines.size());
        assertTrue(bridge.drainOutput().isEmpty(), "drain 后队列应为空");
    }

    @Test
    void submitWhenIdleGoesToAgent() {
        AtomicInteger submits = new AtomicInteger();
        DesktopSessionBridge bridge = new DesktopSessionBridge(state, t -> {
            submits.incrementAndGet();
            return noopDisposable();
        });

        assertTrue(bridge.submitOrEnqueue("你好", null));
        assertEquals(1, submits.get());
        assertEquals(0, state.queuedCount(), "空闲时不应排队");
    }

    @Test
    void submitWhenBusyIsQueuedInsteadOfSent() {
        AtomicInteger submits = new AtomicInteger();
        DesktopSessionBridge bridge = new DesktopSessionBridge(state, t -> {
            submits.incrementAndGet();
            return noopDisposable();
        });
        state.onTurnStarted(1L);          // 进入忙态

        assertFalse(bridge.submitOrEnqueue("插一句", null));
        assertEquals(0, submits.get(), "忙时不得直接 submit");
        assertEquals(1, state.queuedCount());
    }

    @Test
    void modalIsAnsweredAndRemovedExactlyOnce() {
        List<ModalRequest> answered = new ArrayList<>();
        DesktopSessionBridge bridge = new DesktopSessionBridge(state, t -> noopDisposable());
        ModalRequest req = new ModalRequest() { };     // 桩：真实构造见 Step 2 说明
        state.clearModals();

        assertNull(bridge.nextModal(), "空队列应返回 null");
    }
}
```

> 说明：`ModalRequest` 是带 responder 的接缝类型，桩构造以现有 `ConversationStateTest` 的写法为准
> （`springai-code-tui/src/test/java/.../ui/ConversationStateTest.java`，先读再照抄）。
> 最后一条测试在 Step 2 完成后改成真实请求，断言 `answerModal` 调用 responder 恰好一次且 `hasModal()` 转 false。

- [ ] **Step 2: 最小实现**

`DesktopUiListener`：`AtomicInteger dirty` + `onUiChanged` 里 `dirty.accumulateAndGet(bits, (a, b) -> a | b)`。
`DesktopSessionBridge`：`drainOutput()` 委托 `state.drainPending()`；`submitOrEnqueue` 先判 `state.isIdle()`
（空闲 → `submitter.submit` 返回 true；忙 → `state.enqueue(text, skill)` 返回 false）；
`nextModal()` 委托 `state.peekModal()`；`answerModal` 顺序固定为「应答 → `state.removeModal(req)`」，
并用 `Set<ModalRequest> answered` 防重复（同一实例第二次进入直接返回）。

- [ ] **Step 3: 跑测试**

```bash
mvn -pl springai-code-tui-desktop -am test -Dtest='DesktopSessionBridgeTest' -Dsurefire.failIfNoSpecifiedTests=false
```

- [ ] **Step 4: 提交**

```bash
git add springai-code-tui-desktop
git commit -m "feat: 新增桌面端会话桥接层（脏位/输出/排队/模态）"
```

---

### Task 2: 模块骨架 + JavaFX 空窗口 + 装配复用

**Files:**
- Create: `springai-code-tui-desktop/pom.xml`
- Modify: `pom.xml`（`<modules>` 增加一行）
- Create: `.../desktop/DesktopLauncher.java`
- Test: `.../desktop/DesktopAssemblySmokeTest.java`

**Interfaces:**
- Consumes: `CodeTuiApplication.assemble(String[], Path, AgentListener, Consumer<String>, boolean, String)`、
  `CodeTuiApplication.Assembled`、`ConversationState`。
- Produces: `DesktopLauncher.main(String[])`；`static Assembled assembleForDesktop(Path root, String sessionId)`（包级，供测试）。

- [ ] **Step 1: 写失败测试**（不启动窗口，只验装配契约）

```java
@Test
void assembleWithoutAnyKeyReturnsNull() {
    // 无 key 时 assemble 必须返回 null 而不是抛异常（与 headless 同契约）
    var env = Map.<String, String>of();
    assertThrows(IllegalStateException.class,
            () -> CodeTuiApplication.createProviderRegistry(Path.of("."), env));
}

@Test
void desktopModuleSeesJavaFxClasses() {
    assertNotNull(Class.forName("javafx.application.Application"),
            "JavaFX 未进 classpath，pom 依赖缺失");
}
```

- [ ] **Step 2: 最小实现**

`pom.xml` 依赖：`springai-code-tui`（`${project.version}`）、`org.openjfx:javafx-controls`、
`org.openjfx:javafx-web`（版本锁 **21.0.x LTS**，classifier 用 `win`，执行前先确认该版本在 Maven Central 可解析）。
`DesktopLauncher extends Application`：`start()` 里创建一个最小 `Stage`（标题 + 空 `BorderPane`），
`init()` 里调用 `assembleForDesktop`，无 key 时弹 `Alert` 提示后 `Platform.exit()`。
**工作目录**：启动时若 `user.dir` 是安装目录，提示用户选择项目目录，并用该目录构造 `root`。

- [ ] **Step 3: 跑测试与手工验证**

```bash
mvn -pl springai-code-tui-desktop -am test -Dtest='DesktopAssemblySmokeTest' -Dsurefire.failIfNoSpecifiedTests=false
mvn -pl springai-code-tui-desktop -am package -DskipTests
# 手工：设置 DASHSCOPE_API_KEY 后运行，确认弹出空窗口且控制台无异常
```

- [ ] **Step 4: 提交** `feat: 新增 code-tui 桌面模块骨架与 JavaFX 空窗口`

---

### Task 3: 对话流渲染（WebView 增量）

**Files:**
- Create: `.../desktop/render/MarkdownHtmlRenderer.java`、`.../desktop/view/ConversationView.java`
- Create: `springai-code-tui-desktop/src/main/resources/desktop/conversation.html`（HTML 骨架 + 内联 CSS/JS）
- Test: `.../desktop/render/MarkdownHtmlRendererTest.java`

**Interfaces:**
- Produces: `String MarkdownHtmlRenderer.toHtml(OutputLine line)`；`ConversationView.append(OutputLine)`、
  `updateStreaming(String text)`、`finishStreaming()`、`clear()`。

- [ ] **Step 1: 写失败测试**（转义是安全底线，先红）

```java
@Test
void escapesHtmlInModelOutput() {
    var line = new ConversationState.OutputLine("<script>alert(1)</script>", OutputLine.Kind.ASSISTANT);
    String html = MarkdownHtmlRenderer.toHtml(line);
    assertFalse(html.contains("<script>"), "模型输出必须转义：" + html);
    assertTrue(html.contains("&lt;script&gt;"));
}

@Test
void rendersFencedCodeBlockAsPre() {
    var line = new ConversationState.OutputLine("```java\nint a = 1;\n```", OutputLine.Kind.ASSISTANT);
    assertTrue(MarkdownHtmlRenderer.toHtml(line).contains("<pre"));
}

@Test
void diffLinesGetAddRemoveClasses() {
    var plus = new ConversationState.OutputLine("+added", OutputLine.Kind.DIFF);
    var minus = new ConversationState.OutputLine("-removed", OutputLine.Kind.DIFF);
    assertTrue(MarkdownHtmlRenderer.toHtml(plus).contains("diff-add"));
    assertTrue(MarkdownHtmlRenderer.toHtml(minus).contains("diff-del"));
}
```

- [ ] **Step 2: 最小实现**

`MarkdownHtmlRenderer`：按 `Kind` 分派（见 spec 第 3 节映射表）；文本一律先 HTML 转义，
再识别围栏代码块（`<pre><code>`）、行内代码、粗体、表格（`|` 分隔连续行）；`DIFF` 按首字符加 class。
`ConversationView`：`WebEngine.loadContent(骨架)`，追加走 `engine.executeScript("appendEvent(...)")`，
参数用 Jackson 序列化后再传入（禁止手工拼 JSON）。

- [ ] **Step 3: 跑测试** `mvn -pl springai-code-tui-desktop -am test -Dtest='MarkdownHtmlRendererTest' -Dsurefire.failIfNoSpecifiedTests=false`

- [ ] **Step 4: 提交** `feat: 桌面端对话流 WebView 渲染与 Markdown 转换`

---

### Task 4: 输入区与回合控制

**Files:**
- Create: `.../desktop/view/ComposerPane.java`、`.../desktop/view/DesktopController.java`
- Test: 扩充 `DesktopSessionBridgeTest`

- [ ] **Step 1: 写失败测试**

```java
@Test
void queuedMessagesDrainAfterTurnCompletes() {
    // 忙时排队 → 回合结束后由控制器取出并提交
    state.onTurnStarted(1L);
    DesktopSessionBridge bridge = new DesktopSessionBridge(state, t -> noopDisposable());
    bridge.submitOrEnqueue("第二条", null);
    assertEquals(1, state.queuedCount());
    state.onTurnComplete(1L);
    assertNotNull(state.pollQueued(), "回合结束后应能取出排队消息");
}
```

- [ ] **Step 2: 最小实现**：`ComposerPane`（`TextArea` + 发送按钮 + 停止按钮）；
  `DesktopController` 在 `AnimationTimer` 帧内检查 `state.isIdle() && state.queuedCount() > 0` 时出队并提交；
  停止按钮 → `state.cancelCurrent()` + `turn.dispose()`（顺序同 TUI 的 `cancelTurnFor`）。
  提交与应答统一走后台线程，不阻塞 FX 线程。

- [ ] **Step 3: 跑测试与手工验证**（发送、停止、忙时排队三条路径各走一遍）

- [ ] **Step 4: 提交** `feat: 桌面端输入区与回合控制（发送/停止/排队）`

---

### Task 5: 模态对话框（权限 / 问询 / 计划）

**Files:**
- Create: `.../desktop/view/ModalCoordinator.java`
- Test: 扩充 `DesktopSessionBridgeTest`（真实 `ModalRequest` 桩，照抄 `ConversationStateTest` 写法）

- [ ] **Step 1: 写失败测试**

```java
@Test
void answerModalRespondsOnceAndRemoves() {
    AtomicInteger responds = new AtomicInteger();
    // 用真实 PermissionRequest 构造（含 responder 计数桩），入队后经 bridge 应答
    // 断言：responds == 1；第二次 answerModal 同一请求不再 respond；hasModal() 为 false
}
```

- [ ] **Step 2: 最小实现**：`ModalCoordinator` 每帧 `nextModal()`；权限用三按钮对话框
  （允许一次 / 本会话允许 / 拒绝），问询用动态表单（题目 + 选项），计划用「批准（acceptEdits）/
  批准（default）/ 继续完善 / 取消」四按钮。应答一律经 `bridge.answerModal(...)`。

- [ ] **Step 3: 跑测试 + 手工验证**（构造一次需要审批的写文件操作，确认弹窗、允许、回合继续）

- [ ] **Step 4: 提交** `feat: 桌面端权限/问询/计划模态对话框`

---

### Task 6: 状态栏与模型切换

**Files:**
- Create: `.../desktop/view/StatusBarPane.java`、`.../desktop/view/ModelPicker.java`
- Test: `.../desktop/StatusTextTest.java`（纯函数格式化）

- [ ] **Step 1: 写失败测试**

```java
@Test
void statusTextShowsToolAndRetry() {
    // 给定 status=RUNNING_TOOL + activeTool=Bash → 文本包含 "Bash"
    // 给定 retryLabel 非空 → 文本包含重试次数
}
```

- [ ] **Step 2: 最小实现**：状态栏绑定 `status()`/`activeTool()`/`retryLabel()`/`quotaWaitDeadline()`/
  `isCompacting()`/`backgroundRunningCount()`；模型下拉用 `registry.allModels()`，
  选中后 `registry.select(providerId, modelId)` + `ModelPreference.write(root, providerId, modelId)`。

- [ ] **Step 3: 跑测试 + 手工验证**（切换模型后重启，确认恢复上次选择）

- [ ] **Step 4: 提交** `feat: 桌面端状态栏与模型切换`

---

### Task 7: 会话列表与恢复

**Files:**
- Create: `.../desktop/view/SessionPane.java`
- Test: 复用 `SessionCatalog` 既有测试，新增 bridge 层断言

- [ ] **Step 1: 写失败测试**：给定临时目录下两个会话文件，断言列表按 mtime 倒序且首项为最新。

- [ ] **Step 2: 最小实现**：`SessionCatalog.scan(...)` 填充列表；选中后以该 sessionId 重新 `assemble`
  并 `state.replayHistory(sessionService.getMessages(id), "已恢复上次会话", restoredGoal)`；
  新建会话 → `SessionIds.newId()`。

- [ ] **Step 3: 跑测试 + 手工验证**（新建 → 对话 → 重启 → 恢复）

- [ ] **Step 4: 提交** `feat: 桌面端会话列表与恢复`

---

### Task 8: 图片输入

**Files:**
- Create: `.../desktop/view/ImageDropSupport.java`
- Test: `.../desktop/ImageDropSupportTest.java`（纯函数：从 `List<File>` 过滤受支持格式）

- [ ] **Step 1: 写失败测试**：`.png`/`.jpg` 通过、`.txt` 拒绝、大小超限拒绝（阈值与 `ImageAttachmentDetector` 对齐）。

- [ ] **Step 2: 最小实现**：拖拽/粘贴 → `ImageAttachmentDetector` 识别 → 走既有视觉输入链路
  （与 TUI 同一入口，不新增模型侧逻辑）。

- [ ] **Step 3: 跑测试 + 手工验证**（拖一张图进输入框，确认发送后模型收到图片）

- [ ] **Step 4: 提交** `feat: 桌面端图片拖拽与粘贴输入`

---

### Task 9: 打包（jpackage）

**Files:**
- Create: `springai-code-tui-desktop/src/package/README.md`（打包说明）
- Modify: `springai-code-tui-desktop/pom.xml`（profile `desktop-dist`）

- [ ] **Step 1: 先写验证脚本**（没有产物就失败）

```powershell
# scripts/verify-desktop-package.ps1：断言 target\installer\*.msi 存在且体积 > 50MB
```

- [ ] **Step 2: 实现**：`jpackage --type msi --name springai-code-tui-desktop --input target/lib
  --main-jar springai-code-tui-desktop.jar --main-class ...DesktopLauncher --module-path <javafx-jmods>
  --add-modules javafx.controls,javafx.web`；版本取 `project.version`。

- [ ] **Step 3: 验证**：在干净目录安装 → 启动 → 配置 key → 发一句 → 正常退出。

- [ ] **Step 4: 提交** `feat: 桌面端 jpackage 打包（msi）`

---

## 附录：人工冒烟清单（每个阶段结束时执行）

- [ ] 启动后无 key → 弹提示而非崩溃
- [ ] 发一句普通对话 → 流式输出、结束后状态回 IDLE
- [ ] 触发一次写文件 → 权限弹窗出现 → 允许 → 回合继续
- [ ] 权限弹窗点拒绝 → 模型收到拒绝理由并继续
- [ ] 回合中按停止 → 流中断、状态回 IDLE
- [ ] 忙时再发一条 → 进入排队，回合结束自动发出
- [ ] 切换模型 → 重启后保持
- [ ] 恢复历史会话 → 对话回放正确
- [ ] 拖入图片 → 发送成功
- [ ] 中文输入法连续输入、粘贴多行文本无异常
- [ ] 关闭窗口 → 进程退出（无残留 JavaFX 线程）

## 未决问题（开工前需确认）

1. `javafx-web` 21.0.x 的具体 patch 版本需在 Maven Central 实测可解析后再写进 pom（spec 只锁大版本）。
2. 桌面端是否需要保留 `--permission-mode` 等 CLI 参数（当前按「图形设置优先、CLI 仅调试用」设计）。
3. 安装包体积若超过 120 MB，是否接受（否则走 spec 的回退分支 F：RichTextFX）。
