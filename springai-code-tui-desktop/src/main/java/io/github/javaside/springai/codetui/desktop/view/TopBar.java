package io.github.javaside.springai.codetui.desktop.view;

import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;

/**
 * 顶栏：当前会话标题 + 右侧占位按钮。
 *
 * <p>标题随会话切换更新；右侧按钮目前只做视觉占位（截图里的「收起侧栏」），
 * 没有绑定行为——宁可留空，也不要放一个点了没反应、又不说明的控件。
 */
public final class TopBar extends HBox {

    private final Label title = new Label("新会话");
    private final Button settings = new Button("⚙ 设置");
    private final Button trace = new Button("⏱ 追踪");

    public TopBar() {
        getStyleClass().add("topbar");
        setAlignment(Pos.CENTER_LEFT);

        title.getStyleClass().add("topbar-title");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        settings.getStyleClass().add("ghost-button");
        trace.getStyleClass().add("ghost-button");

        Button collapse = new Button("◧");
        collapse.getStyleClass().add("ghost-button");
        collapse.setDisable(true);

        getChildren().addAll(title, spacer, trace, settings, collapse);
    }

    public void setTitle(String text) {
        title.setText(text == null || text.isBlank() ? "新会话" : text);
    }

    /**
     * 「设置」按钮的行为。没绑定时按钮仍在——它是「没配 key 时唯一的出路」，
     * 藏起来只会让用户面对一个提示却无处可点。
     */
    public void setOnSettings(Runnable onSettings) {
        settings.setOnAction(event -> {
            if (onSettings != null) {
                onSettings.run();
            }
        });
    }

    /** 「追踪」开关：显隐由调用方决定（面板挂在 BorderPane 右侧）。 */
    public void setOnTrace(Runnable onTrace) {
        trace.setOnAction(event -> {
            if (onTrace != null) {
                onTrace.run();
            }
        });
    }
}
