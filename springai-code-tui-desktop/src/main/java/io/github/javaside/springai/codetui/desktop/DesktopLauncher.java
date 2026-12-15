package io.github.javaside.springai.codetui.desktop;

import io.github.javaside.springai.codetui.agent.permission.PermissionMode;
import io.github.javaside.springai.codetui.agent.session.SessionIds;
import io.github.javaside.springai.codetui.agent.storage.CodeTuiHome;
import io.github.javaside.springai.codetui.desktop.view.ComposerPane;
import io.github.javaside.springai.codetui.desktop.view.ConversationView;
import io.github.javaside.springai.codetui.desktop.view.SessionSidebar;
import io.github.javaside.springai.codetui.desktop.view.StatusBarPane;
import io.github.javaside.springai.codetui.desktop.view.TopBar;
import io.github.javaside.springai.codetui.desktop.view.TracePanel;
import io.github.javaside.springai.codetui.agent.state.ConversationState;
import io.github.javaside.springai.codetui.agent.state.ConversationState.OutputLine;
import javafx.animation.PauseTransition;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URL;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * 桌面端入口。
 *
 * <p>当前进度：key 检测 → 窗口 + 对话区（WebView）→ {@code --smoke} 灌样例并自退。
 * Agent 装配与输入区在后续任务接入；每一步都能单独验证，出问题时不必在一堆 UI 代码里猜是哪层坏了。
 */
public final class DesktopLauncher extends Application {

    private static final Logger log = LoggerFactory.getLogger(DesktopLauncher.class);

    /** 启动后 2 秒自动退出，供命令行冒烟（无交互环境下验证窗口能起来且不崩）。 */
    static final String SMOKE_FLAG = "--smoke";

    /** 冒烟附加开关：启动 1.5 秒后切到一个新会话，验证「换会话重新装配」这条链路。 */
    static final String SMOKE_SWITCH_FLAG = "--smoke-switch";

    private Stage stage;
    private Path settingsFile;
    /** 设置文件里的值（不含环境变量）：设置面板每次打开都基于它回填，而不是回填合并后的结果。 */
    private Map<String, String> savedSettings = Map.of();
    private ConversationState state;
    private DesktopController controller;
    /** 设置面板与装配共用同一个输入区：引导条的显示/收起都由它负责。 */
    private ComposerPane composer;

    @Override
    public void start(Stage stage) {
        // 没配 key 也照常进主界面：双击 exe 的用户手上没有终端，弹一个「去配环境变量」的错误框
        // 然后退出，等于把程序锁死。配置入口改成界面里的「设置」按钮。
        this.stage = stage;
        this.settingsFile = DesktopSettings.defaultFile();
        this.savedSettings = DesktopSettings.load(settingsFile);
        Map<String, String> env = DesktopSettings.effective(savedSettings);

        SessionSidebar sidebar = new SessionSidebar();
        TopBar topBar = new TopBar();
        ConversationView conversation = new ConversationView();
        ComposerPane composer = new ComposerPane();
        StatusBarPane statusBar = new StatusBarPane();
        ConversationState state = new ConversationState();
        DesktopController controller = new DesktopController(
                state, new DesktopUiListener(), conversation, composer, statusBar, stage);
        this.state = state;
        this.controller = controller;
        this.composer = composer;
        composer.setStage(stage);                      // 附件文件选择器需要主窗口
        sidebar.setOnSettings(this::openSettings);
        // 启动即应用持久化的桌面偏好：回车发送就地生效；权限模式经 --permission-mode 注入首次装配
        composer.setEnterToSend(DesktopSettings.enterToSend(savedSettings));
        controller.setLaunchArgs(DesktopSettings.launchArgs(savedSettings));

        // 右侧追踪面板：默认隐藏且不占位（managed=false），点用户气泡旁的 ⏱ 才滑出。
        // 显示哪一轮由气泡的 turnId 决定，显隐由这里控制。
        TracePanel tracePanel = new TracePanel();
        tracePanel.setVisible(false);
        tracePanel.setManaged(false);
        controller.setTracePanel(tracePanel);

        BorderPane main = new BorderPane();
        main.setTop(topBar);
        main.setCenter(conversation.node());
        main.setBottom(new VBox(statusBar, composer));
        main.setRight(tracePanel);

        BorderPane root = new BorderPane();
        root.setLeft(sidebar);
        root.setCenter(main);

        controller.setOnOpenTrace(() -> {
            // 先恢复 managed 再请求布局：managed=false 期间 BorderPane 不会给面板分配宽度，
            // 同一帧里立刻读 getWidth() 必然是 0——这正是此前「点了没反应」的观测假象。
            tracePanel.setManaged(true);
            tracePanel.setVisible(true);
            main.requestLayout();
            // 日志放到下一帧再打：此时布局已跑完，宽度才是用户真正看到的宽度。
            Platform.runLater(() -> log.info("显示追踪面板：可见={}，managed={}，宽={}，高={}，父节点={}",
                    tracePanel.isVisible(), tracePanel.isManaged(),
                    Math.round(tracePanel.getWidth()), Math.round(tracePanel.getHeight()),
                    tracePanel.getParent() == null ? "无" : tracePanel.getParent().getClass().getSimpleName()));
        });
        Runnable hideTrace = () -> {
            tracePanel.setVisible(false);
            tracePanel.setManaged(false);
            main.requestLayout();
        };
        controller.setOnCloseTrace(hideTrace);
        tracePanel.setOnClose(controller::closeTrace);

        // 顶栏 ◧：真正切换左侧栏显隐，mananged 一起切，收起后不占宽度。
        topBar.setOnSidebarVisibility(visible -> {
            sidebar.setManaged(visible);
            sidebar.setVisible(visible);
            root.requestLayout();
        });

        sidebar.setOnNewSession(() -> {
            topBar.setTitle("新会话");
            // 新会话没有历史可回放，别把空历史当异常去提示（见 switchSession 的 expectHistory）
            controller.switchSession(SessionIds.newId(), false);
        });
        sidebar.setOnSelect(id -> controller.switchSession(id));
        controller.setOnSessionChanged(id -> {
            topBar.setTitle(sidebar.titleOf(id));
            sidebar.select(id);
        });

        Scene scene = new Scene(root, 1180, 800);
        URL stylesheet = DesktopLauncher.class.getResource("/desktop/app.css");
        if (stylesheet != null) {
            scene.getStylesheets().add(stylesheet.toExternalForm());
        } else {
            System.err.println("样式表缺失：/desktop/app.css（打包时 resources 未带上？）");
        }

        stage.setTitle("CODE TUI");
        // 窗口 / 任务栏 / Alt-Tab 图标。与 exe 文件图标是两个独立的东西：
        // 后者来自 jpackage 的 --icon（src/package/app.ico），这里只负责运行中的窗口。
        // 资源缺失不拦启动——图标问题不该让用户连界面都进不去。
        URL icon = DesktopLauncher.class.getResource("/desktop/app.png");
        if (icon != null) {
            stage.getIcons().add(new javafx.scene.image.Image(icon.toExternalForm()));
        } else {
            System.err.println("图标缺失：/desktop/app.png");
        }
        stage.setScene(scene);
        stage.setOnCloseRequest(event -> controller.shutdown());
        stage.show();
        controller.start();

        // 装配放后台：会起 HTTP client 与 MCP 子进程，在 FX 线程做会让窗口白屏数秒
        Path projectRoot = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        // 先迁移再扫列表：assemble 是异步的，侧栏刷新是即时的，等装配里的迁移跑完，
        // 首帧的会话列表就已经是空的了（用户会以为历史丢了）。
        CodeTuiHome.ensureProjectState(projectRoot);
        String sessionId = SessionIds.newId();
        sidebar.refresh(projectRoot, sessionId);
        // 无 key 的提示只由装配失败那条出（DesktopController.assembleAsync → 输入区上方的引导条）：
        // 两处都提示会在界面里留下两行几乎一样的话，用户以为是两个问题。
        //
        // 冒烟种子走闸门：装配落定前灌的种子会被 attach 里的清屏整体冲掉，必须等落定通知。
        // 闸门对两路事件的先后不敏感（无 key/失败时落定可能早于 request），先接好即可。
        SmokeSeedGate smokeSeeds = new SmokeSeedGate(() -> seedSmokeContent(conversation));
        controller.setOnAssembleSettled(smokeSeeds::settle);
        controller.assembleAsync(projectRoot, sessionId, env);

        if (isSmokeRun()) {
            smokeSeeds.request();
            if (getParameters().getRaw().contains(SMOKE_SWITCH_FLAG)) {
                // 模拟「点会话列表换会话」：换会话会重新装配，必须沿用设置面板里配的 key。
                // 只靠启动那次装配验不出这条链路——启动走的是 Launcher 显式传入的合并环境。
                PauseTransition switchLater = new PauseTransition(Duration.seconds(1.5));
                switchLater.setOnFinished(e -> {
                    // 切会话会清屏并触发第二次装配：种子闸门重新武装，等新装配落定后重灌。
                    smokeSeeds.reset();
                    smokeSeeds.request();
                    controller.switchSession(SessionIds.newId());
                });
                switchLater.play();
            }
            PauseTransition pause = new PauseTransition(Duration.seconds(4));
            pause.setOnFinished(e -> {
                // 冒烟断言：内容进了 DOM + 装配链路走通（不是「窗口能开」就算过）；
                // 未配 key 提示是否显示也一并打出来，才能用一条命令分别验两种环境。
                System.err.println("[smoke] 渲染块数=" + conversation.renderedBlocks()
                        + " 已装配=" + controller.isAssembled()
                        + " 未配key提示=" + composer.isKeyHintVisible()
                        + " 回车发送=" + composer.isEnterToSend()
                        + " 交互按钮=" + conversation.actionButtons()
                        + " 表格=" + conversation.renderedTables()
                        + " 有内容代码块=" + conversation.filledCodeBlocks()
                        + " 工具行=" + conversation.toolCards()
                        + " 工具行文案=" + conversation.toolLineTexts()
                        + " 工具行详情=" + conversation.toolDetailProbe()
                        + " 孤立结果=" + conversation.orphanToolResults()
                        + " 追踪事件数=" + controller.traceEventCount()
                        + " 追踪按钮=" + conversation.traceButtons());
                controller.shutdown();
                Platform.exit();
            });
            pause.play();
        }
    }

    /**
     * 打开设置页：保存后写盘；provider 配置变化才重连模型，桌面偏好（回车发送/权限模式）就地生效。
     *
     * <p>写盘失败不阻断本次会话——用户刚填的值已在内存里，这一轮能用；只提示下次启动要重填。
     * 反过来「写盘成功但没生效」才是真问题，所以这里先落盘、后应用/重连，顺序不换。
     */
    private void openSettings() {
        SettingsDialog dialog = new SettingsDialog(stage, savedSettings);
        dialog.showAndWait().ifPresent(values -> {
            Map<String, String> previous = savedSettings;
            savedSettings = values;
            if (!DesktopSettings.save(settingsFile, values)) {
                state.pushInfo("设置已生效，但写入 " + settingsFile + " 失败，下次启动需要重新填写。");
            }
            // 桌面偏好就地生效，不必重连模型（重连会打断当前回合与 MCP/后台资源）
            composer.setEnterToSend(DesktopSettings.enterToSend(values));
            PermissionMode mode = DesktopSettings.permissionMode(values);
            controller.setLaunchArgs(DesktopSettings.launchArgs(values));
            controller.applyPermissionMode(mode);

            Map<String, String> merged = DesktopSettings.effective(values);
            if (!DesktopSettings.hasAnyKey(merged)) {
                composer.showKeyHint("仍未配置任何 API Key：点左下角「⚙ 设置」至少填写一家的 key，保存后立即生效。");
                return;
            }
            if (DesktopSettings.providerConfigChanged(previous, values)) {
                controller.reassemble(merged);
            }
        });
    }

    private boolean isSmokeRun() {
        return getParameters().getRaw().contains(SMOKE_FLAG);
    }

    /**
     * {@code --smoke} 的样例内容：每种 {@link OutputLine.Kind} 各来一条，
     * 让冒烟覆盖「纯文本 / Markdown / 代码块 / 表格 / diff / 工具分组」全部渲染分支。
     * 只在冒烟路径调用，正常启动不会出现这些假数据。
     */
    private static void seedSmokeContent(ConversationView view) {
        view.append(new OutputLine("这是用户消息", OutputLine.Kind.USER));
        // 必须按**真实事件流的形状**灌：ConversationState 把一段回复按物理行拆成多条 ASSISTANT，
        // 表格三行、围栏三行各自独立。写成「一条含换行的 ASSISTANT」会绕过本题——
        // 逐行解析时表格退化、围栏变成空代码块的那个 bug 就藏在这条路径上。
        view.appendAll(List.of(
                new OutputLine("这是 **assistant** 回复，含 `行内代码`：", OutputLine.Kind.ASSISTANT),
                new OutputLine("", OutputLine.Kind.ASSISTANT),
                new OutputLine("- 列表第一项", OutputLine.Kind.ASSISTANT),
                new OutputLine("- 列表第二项", OutputLine.Kind.ASSISTANT),
                new OutputLine("", OutputLine.Kind.ASSISTANT),
                new OutputLine("```java", OutputLine.Kind.ASSISTANT),
                new OutputLine("int a = 1;", OutputLine.Kind.ASSISTANT),
                new OutputLine("```", OutputLine.Kind.ASSISTANT),
                new OutputLine("", OutputLine.Kind.ASSISTANT),
                new OutputLine("| 列1 | 列2 |", OutputLine.Kind.ASSISTANT),
                new OutputLine("|---|---|", OutputLine.Kind.ASSISTANT),
                new OutputLine("| 1 | 2 |", OutputLine.Kind.ASSISTANT)));
        view.append(new OutputLine("+added line", OutputLine.Kind.DIFF));
        view.append(new OutputLine("-removed line", OutputLine.Kind.DIFF));
        // 一次工具调用在事件流里是两条：开始 + 结束。桌面视图必须合成**一行**，
        // 所以这里按真实顺序灌四次调用：连着调用要落进同一个分组，每条结果各改自己那一行，
        // 冒烟才有东西可断言（见 toolCards / orphanToolResults）。
        // 入参照真实形状写：行文本是 summarize 过的（Read 那条故意截断），完整 JSON 在 raw 里——
        // 桌面按 raw 取「读取哪个文件 / 执行什么命令」，取不到就是一堆空行。
        String readArgs = "{\"filePath\":\"f:\\\\AI\\\\springai-agentdemo\\\\springai-code-tui-desktop\\\\src\\\\main"
                + "\\\\java\\\\io\\\\github\\\\javaside\\\\springai\\\\codetui\\\\desktop\\\\view\\\\ConversationView.java\"}";
        view.append(new OutputLine("⏺ Read  {\"filePath\":\"f:\\\\AI\\\\springai-agentdemo\\\\springai-code-tui-desktop\\\\src…",
                OutputLine.Kind.TOOL_START, "Read", readArgs));
        view.append(new OutputLine("  ⎿ Read ✓", OutputLine.Kind.TOOL_OK));
        view.append(new OutputLine("⏺ Glob  {\"pattern\":\"**/*.md\"}", OutputLine.Kind.TOOL_START,
                "Glob", "{\"pattern\":\"**/*.md\"}"));
        view.append(new OutputLine("  ⎿ Glob ✓", OutputLine.Kind.TOOL_OK));
        view.append(new OutputLine("⏺ Bash  {\"command\":\"mvn -pl springai-code-tui test\"}",
                OutputLine.Kind.TOOL_START, "Bash", "{\"command\":\"mvn -pl springai-code-tui test\"}"));
        view.append(new OutputLine("  ⎿ Bash ✓", OutputLine.Kind.TOOL_OK));
        view.append(new OutputLine("⏺ Grep  {\"pattern\":\"TODO\",\"path\":\"docs/superpowers\"}",
                OutputLine.Kind.TOOL_START, "Grep",
                "{\"pattern\":\"TODO\",\"path\":\"docs/superpowers\"}"));
        view.append(new OutputLine("  ⎿ Grep ✗", OutputLine.Kind.TOOL_FAIL));
        view.append(new OutputLine("系统提示一行", OutputLine.Kind.INFO));
        // 思考块也是对话流内的节点（本回合第一条），一并冒烟覆盖：否则只有正文分支被测到，
        // JS 里一个拼写错误要到真机流式时才暴露。
        view.appendReasoning("（冒烟）先确认构建通过，再动手改。");
        view.finishReasoning();
    }

    /**
     * 任意一家 provider 配了非空白 key 即视为可启动。
     *
     * <p>判定逻辑只有 {@link DesktopSettings#hasAnyKey} 一份——这里留个同名入口是因为
     * 「哪些变量算 provider」的清单必须与 {@code createProviderRegistry} 对齐，
     * 两处各写一份迟早分家（漏一家 = 那家用户明明配了 key 却被提示「未配置」）。
     */
    static boolean hasAnyKey(Map<String, String> env) {
        return DesktopSettings.hasAnyKey(env);
    }

    public static void main(String[] args) {
        launch(args);
    }
}
