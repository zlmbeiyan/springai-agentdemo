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

    public TopBar() {
        getStyleClass().add("topbar");
        setAlignment(Pos.CENTER_LEFT);

        title.getStyleClass().add("topbar-title");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        Button collapse = new Button("◧");
        collapse.getStyleClass().add("ghost-button");
        collapse.setDisable(true);

        getChildren().addAll(title, spacer, collapse);
    }

    public void setTitle(String text) {
        title.setText(text == null || text.isBlank() ? "新会话" : text);
    }
}
