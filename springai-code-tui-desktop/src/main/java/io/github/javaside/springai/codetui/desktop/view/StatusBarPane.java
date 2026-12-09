package io.github.javaside.springai.codetui.desktop.view;

import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;

/**
 * 状态行：一行小字，位于输入区上方。
 *
 * <p>只在文本真的变化时才 {@code setText}：{@code AnimationTimer} 每帧都会调用
 * {@link #update(String)}，无条件设置会触发无谓的布局失效。
 */
public final class StatusBarPane extends HBox {

    private final Label label = new Label("就绪");
    private String last;

    public StatusBarPane() {
        getStyleClass().add("statusbar");
        setAlignment(Pos.CENTER_LEFT);
        label.getStyleClass().add("status-text");
        getChildren().add(label);
        last = label.getText();
    }

    public void update(String text) {
        if (text == null || text.equals(last)) {
            return;
        }
        last = text;
        label.setText(text);
    }
}
