package io.github.javaside.springai.codetui.desktop;

import javafx.animation.PauseTransition;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Label;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;
import javafx.util.Duration;

import java.util.List;
import java.util.Map;

/**
 * 桌面端入口。
 *
 * <p>本任务只落「能起来」的最小骨架：key 检测 → 空窗口 → {@code --smoke} 自退。
 * 装配（{@code CodeTuiApplication.assemble}）与对话区在后续任务接入，
 * 这样每一步都能单独验证，出问题时不必在一堆 UI 代码里猜是哪层坏了。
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

        BorderPane root = new BorderPane();
        root.setCenter(new Label("桌面端骨架：对话区将在后续任务接入。\n工作目录：" + System.getProperty("user.dir")));
        stage.setTitle("springai-code-tui");
        stage.setScene(new Scene(root, 1100, 760));
        stage.show();

        if (isSmokeRun()) {
            PauseTransition pause = new PauseTransition(Duration.seconds(2));
            pause.setOnFinished(e -> Platform.exit());
            pause.play();
        }
    }

    private boolean isSmokeRun() {
        return getParameters().getRaw().contains(SMOKE_FLAG);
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
