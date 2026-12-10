package io.github.javaside.springai.codetui.desktop;

import io.github.javaside.springai.codetui.agent.session.SessionIds;
import io.github.javaside.springai.codetui.desktop.view.ComposerPane;
import io.github.javaside.springai.codetui.desktop.view.ConversationView;
import io.github.javaside.springai.codetui.desktop.view.SessionSidebar;
import io.github.javaside.springai.codetui.desktop.view.StatusBarPane;
import io.github.javaside.springai.codetui.desktop.view.TopBar;
import io.github.javaside.springai.codetui.ui.ConversationState;
import io.github.javaside.springai.codetui.ui.ConversationState.OutputLine;
import javafx.animation.PauseTransition;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.Duration;

import java.net.URL;
import java.nio.file.Path;
import java.util.Map;

/**
 * 桌面端入口。
 *
 * <p>当前进度：key 检测 → 窗口 + 对话区（WebView）→ {@code --smoke} 灌样例并自退。
 * Agent 装配与输入区在后续任务接入；每一步都能单独验证，出问题时不必在一堆 UI 代码里猜是哪层坏了。
 */
public final class DesktopLauncher extends Application {

    /** 启动后 2 秒自动退出，供命令行冒烟（无交互环境下验证窗口能起来且不崩）。 */
    static final String SMOKE_FLAG = "--smoke";

    private Stage stage;
    private Path settingsFile;
    /** 设置文件里的值（不含环境变量）：设置面板每次打开都基于它回填，而不是回填合并后的结果。 */
    private Map<String, String> savedSettings = Map.of();
    private ConversationState state;
    private DesktopController controller;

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
        topBar.setOnSettings(this::openSettings);

        sidebar.setOnNewSession(() -> {
            topBar.setTitle("新会话");
            controller.switchSession(SessionIds.newId());
        });
        sidebar.setOnSelect(id -> controller.switchSession(id));
        controller.setOnSessionChanged(id -> {
            topBar.setTitle(sidebar.titleOf(id));
            sidebar.select(id);
        });

        BorderPane main = new BorderPane();
        main.setTop(topBar);
        main.setCenter(conversation.node());
        main.setBottom(new VBox(statusBar, composer));

        BorderPane root = new BorderPane();
        root.setLeft(sidebar);
        root.setCenter(main);

        Scene scene = new Scene(root, 1180, 800);
        URL stylesheet = DesktopLauncher.class.getResource("/desktop/app.css");
        if (stylesheet != null) {
            scene.getStylesheets().add(stylesheet.toExternalForm());
        } else {
            System.err.println("样式表缺失：/desktop/app.css（打包时 resources 未带上？）");
        }

        stage.setTitle("springai-code-tui");
        stage.setScene(scene);
        stage.setOnCloseRequest(event -> controller.shutdown());
        stage.show();
        controller.start();

        // 装配放后台：会起 HTTP client 与 MCP 子进程，在 FX 线程做会让窗口白屏数秒
        Path projectRoot = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        String sessionId = SessionIds.newId();
        sidebar.refresh(projectRoot, sessionId);
        // 无 key 的提示只由装配失败那条出（DesktopController.assembleAsync）：
        // 两处都提示会在对话区留下两行几乎一样的话，用户以为是两个问题。
        controller.assembleAsync(projectRoot, sessionId, env);

        if (isSmokeRun()) {
            seedSmokeContent(conversation);
            PauseTransition pause = new PauseTransition(Duration.seconds(4));
            pause.setOnFinished(e -> {
                // 冒烟断言：内容进了 DOM + 装配链路走通（不是「窗口能开」就算过）
                System.err.println("[smoke] 渲染块数=" + conversation.renderedBlocks()
                        + " 已装配=" + controller.isAssembled());
                controller.shutdown();
                Platform.exit();
            });
            pause.play();
        }
    }

    /**
     * 打开「设置 · 模型」：保存后写盘，并立刻按新配置重连（不重启进程）。
     *
     * <p>写盘失败不阻断本次会话——用户刚填的值已在内存里，这一轮能用；只提示下次启动要重填。
     * 反过来「写盘成功但没生效」才是真问题，所以这里先落盘、后重连，顺序不换。
     */
    private void openSettings() {
        SettingsDialog dialog = new SettingsDialog(stage, savedSettings);
        dialog.showAndWait().ifPresent(values -> {
            savedSettings = values;
            if (!DesktopSettings.save(settingsFile, values)) {
                state.pushInfo("设置已生效，但写入 " + settingsFile + " 失败，下次启动需要重新填写。");
            }
            Map<String, String> merged = DesktopSettings.effective(values);
            if (!DesktopSettings.hasAnyKey(merged)) {
                state.pushInfo("仍未配置任何 API Key，请至少填写一家的 key。");
                return;
            }
            controller.reassemble(merged);
        });
    }

    private boolean isSmokeRun() {
        return getParameters().getRaw().contains(SMOKE_FLAG);
    }

    /**
     * {@code --smoke} 的样例内容：每种 {@link OutputLine.Kind} 各来一条，
     * 让冒烟覆盖「纯文本 / Markdown / 代码块 / 表格 / diff / 工具卡片」全部渲染分支。
     * 只在冒烟路径调用，正常启动不会出现这些假数据。
     */
    private static void seedSmokeContent(ConversationView view) {
        view.append(new OutputLine("这是用户消息", OutputLine.Kind.USER));
        view.append(new OutputLine(
                "这是 **assistant** 回复，含 `行内代码`：\n\n"
                        + "```java\nint a = 1;\n```\n\n"
                        + "| 列1 | 列2 |\n|---|---|\n| 1 | 2 |",
                OutputLine.Kind.ASSISTANT));
        view.append(new OutputLine("+added line", OutputLine.Kind.DIFF));
        view.append(new OutputLine("-removed line", OutputLine.Kind.DIFF));
        view.append(new OutputLine("ls -la", OutputLine.Kind.TOOL_OK, "Bash", "{}"));
        view.append(new OutputLine("bash: not found", OutputLine.Kind.TOOL_FAIL, "Bash", "{}"));
        view.append(new OutputLine("系统提示一行", OutputLine.Kind.INFO));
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
