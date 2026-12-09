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
import javafx.scene.control.Alert;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.Duration;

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

    /**
     * 与 {@code CodeTuiApplication.createProviderRegistry} 读取的环境变量一一对应。
     * 新增 provider 时两处必须同步——这里漏一家，那家用户会在启动时被误判为「没配 key」。
     */
    private static final List<String> KEY_VARS = List.of(
            "DEEPSEEK_API_KEY",
            "ZHIPU_API_KEY",
            "DASHSCOPE_API_KEY",
            "ANTHROPIC_API_KEY",
            "OPENAI_API_KEY",
            "OPENCODE_GO_API_KEY");

    /** 启动后 2 秒自动退出，供命令行冒烟（无交互环境下验证窗口能起来且不崩）。 */
    static final String SMOKE_FLAG = "--smoke";

    @Override
    public void start(Stage stage) {
        if (!hasAnyKey(System.getenv())) {
            Alert alert = new Alert(Alert.AlertType.ERROR);
            alert.setTitle("springai-code-tui");
            alert.setHeaderText("未检测到任何可用大模型 key");
            alert.setContentText("请至少配置一个：" + String.join(" / ", KEY_VARS) + "，再启动。");
            alert.showAndWait();
            Platform.exit();
            return;
        }

        SessionSidebar sidebar = new SessionSidebar();
        TopBar topBar = new TopBar();
        ConversationView conversation = new ConversationView();
        ComposerPane composer = new ComposerPane();
        StatusBarPane statusBar = new StatusBarPane();
        ConversationState state = new ConversationState();
        DesktopController controller = new DesktopController(
                state, new DesktopUiListener(), conversation, composer, statusBar, stage);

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
        controller.assembleAsync(projectRoot, sessionId);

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
     * <p>空白值按未配置处理：{@code KEY=   } 在 config.env 里很常见，
     * 若判为「有 key」，用户会在第一次请求时才看到 401，而不是启动时看到明确提示。
     */
    static boolean hasAnyKey(Map<String, String> env) {
        for (String name : KEY_VARS) {
            String value = env.get(name);
            if (value != null && !value.isBlank()) {
                return true;
            }
        }
        return false;
    }

    public static void main(String[] args) {
        launch(args);
    }
}
