package io.github.javaside.springai.codetui.desktop.view;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.TextArea;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.function.Consumer;

/**
 * 输入区：圆角容器 + 多行输入 + 左侧附件/模型 + 右侧发送/停止。
 *
 * <p><b>Ctrl+Enter 发送、Enter 换行</b>：聊天客户端里 Enter 直接发送会让「写多段提示词」
 * 变成一次误发。
 *
 * <p><b>发送与停止是同一位置的两种状态</b>（截图里的圆形按钮）：闲时发送、忙时停止。
 * 忙时发送按钮不置灰——消息会进排队队列，置灰等于逼用户等回合结束。
 */
public final class ComposerPane extends VBox {

    private final TextArea input = new TextArea();
    private final Button sendButton = new Button("↑");
    private final Button stopButton = new Button("■");
    private final HBox actions = new HBox();
    private final HBox leftControls = new HBox(6);

    private Consumer<String> onSend;
    private Runnable onStop;
    private boolean busy;

    public ComposerPane() {
        getStyleClass().add("composer-wrap");
        setPadding(new Insets(10, 18, 16, 18));

        input.getStyleClass().add("composer-input");
        input.setPromptText("描述你想要构建的内容，/ 调用指令，@ 文件或对话");
        input.setPrefRowCount(2);
        input.setWrapText(true);
        input.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.getCode() == KeyCode.ENTER && event.isControlDown()) {
                event.consume();
                fireSend();
            }
        });

        sendButton.getStyleClass().add("send-button");
        sendButton.setTooltip(new Tooltip("发送（Ctrl+Enter）"));
        sendButton.setOnAction(event -> fireSend());

        stopButton.getStyleClass().add("stop-button");
        stopButton.setTooltip(new Tooltip("停止当前回合"));
        stopButton.setOnAction(event -> {
            if (onStop != null) {
                onStop.run();
            }
        });

        Button attach = new Button("＋");
        attach.getStyleClass().add("round-button");
        attach.setDisable(true);                       // 图片/附件在 Task 8 接入
        attach.setTooltip(new Tooltip("附件（待接入）"));

        leftControls.setAlignment(Pos.CENTER_LEFT);
        leftControls.getChildren().add(attach);

        actions.setAlignment(Pos.CENTER_RIGHT);
        actions.getChildren().add(sendButton);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox controls = new HBox(8, leftControls, spacer, actions);
        controls.setAlignment(Pos.CENTER_LEFT);
        controls.setPadding(new Insets(6, 0, 0, 0));

        VBox box = new VBox(4, input, controls);
        box.getStyleClass().add("composer-box");
        VBox.setVgrow(input, Priority.ALWAYS);

        getChildren().add(box);
    }

    public void setOnSend(Consumer<String> onSend) {
        this.onSend = onSend;
    }

    public void setOnStop(Runnable onStop) {
        this.onStop = onStop;
    }

    /** 把模型下拉插到附件按钮右侧（装配完成后由控制器调用）。 */
    public void setModelPicker(Node picker) {
        if (picker == null) {
            return;
        }
        leftControls.getChildren().removeIf(node -> node.getStyleClass().contains("model-picker"));
        leftControls.getChildren().add(picker);
    }

    /** 回合状态变化时切换「发送 / 停止」。 */
    public void setBusy(boolean busy) {
        if (this.busy == busy) {
            return;
        }
        this.busy = busy;
        actions.getChildren().setAll(busy ? stopButton : sendButton);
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
