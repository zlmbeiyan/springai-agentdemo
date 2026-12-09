package io.github.javaside.springai.codetui.desktop.view;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.TextArea;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;

import java.util.function.Consumer;

/**
 * 输入区：多行文本框 + 发送 / 停止。
 *
 * <p><b>Ctrl+Enter 发送、Enter 换行</b>：聊天客户端里 Enter 直接发送会让「写多段提示词」
 * 变成一次误发；Ctrl+Enter 是这类工具的共同约定。
 *
 * <p>忙时发送按钮<b>不置灰</b>：消息会进排队队列（与 TUI 一致），置灰等于逼用户等回合结束。
 * 停止按钮只在忙时可用。
 */
public final class ComposerPane extends BorderPane {

    private final TextArea input = new TextArea();
    private final Button sendButton = new Button("发送");
    private final Button stopButton = new Button("停止");

    private Consumer<String> onSend;
    private Runnable onStop;

    public ComposerPane() {
        input.setPromptText("输入消息，Ctrl+Enter 发送");
        input.setPrefRowCount(3);
        input.setWrapText(true);
        input.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.getCode() == KeyCode.ENTER && event.isControlDown()) {
                event.consume();
                fireSend();
            }
        });

        sendButton.setOnAction(event -> fireSend());
        stopButton.setOnAction(event -> {
            if (onStop != null) {
                onStop.run();
            }
        });
        stopButton.setDisable(true);

        HBox buttons = new HBox(8, sendButton, stopButton);
        buttons.setAlignment(Pos.CENTER_RIGHT);
        buttons.setPadding(new Insets(6, 0, 0, 0));

        setCenter(input);
        setBottom(buttons);
        setPadding(new Insets(8));
    }

    public void setOnSend(Consumer<String> onSend) {
        this.onSend = onSend;
    }

    public void setOnStop(Runnable onStop) {
        this.onStop = onStop;
    }

    /** 回合状态变化时更新按钮可用性。 */
    public void setBusy(boolean busy) {
        stopButton.setDisable(!busy);
    }

    public void clear() {
        input.clear();
    }

    /** 供无焦点场景（如冒烟）直接注入文本。 */
    public void setText(String text) {
        input.setText(text);
    }

    public String text() {
        return input.getText();
    }

    private void fireSend() {
        String text = input.getText();
        if (text == null || text.isBlank()) {
            return;
        }
        if (onSend != null) {
            onSend.accept(text.strip());
        }
        input.clear();
    }
}
