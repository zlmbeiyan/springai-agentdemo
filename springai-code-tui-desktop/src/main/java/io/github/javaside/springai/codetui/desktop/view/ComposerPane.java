package io.github.javaside.springai.codetui.desktop.view;

import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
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
 * 输入区：浮起的圆角卡片 + 多行输入 + 底部工具行（附件 / 模型 / 发送）+ 一行免责小字。
 *
 * <p><b>Ctrl+Enter 发送、Enter 换行</b>：聊天客户端里 Enter 直接发送会让「写多段提示词」
 * 变成一次误发。
 *
 * <p><b>发送与停止是同一位置的两种状态</b>（圆形按钮）：闲时发送、忙时停止。
 * 忙时发送按钮不置灰——消息会进排队队列，置灰等于逼用户等回合结束。
 */
public final class ComposerPane extends VBox {

    private final TextArea input = new TextArea();
    private final Button sendButton = new Button("↑");
    private final Button stopButton = new Button("■");
    private final Button commandButton = new Button("⌘");
    private final HBox actions = new HBox();
    private final HBox modelSlot = new HBox();
    /** 「还没配 key」提示条：独立于对话区，连上模型后立即收起。 */
    private final Label keyHint = new Label();

    private Consumer<String> onSend;
    private Consumer<String> onCommand;
    private Runnable onStop;
    private boolean busy;

    public ComposerPane() {
        getStyleClass().add("composer-wrap");
        setSpacing(2);

        input.getStyleClass().add("composer-input");
        input.setPromptText("描述你想要构建的内容，/ 调用指令，@ 文件或对话");
        input.setPrefRowCount(2);
        input.setWrapText(true);
        input.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.getCode() == KeyCode.K && event.isControlDown()) {
                event.consume();
                showCommands();
                return;
            }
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

        commandButton.getStyleClass().add("round-button");
        commandButton.setTooltip(new Tooltip("核心能力（Ctrl+K）"));
        commandButton.setOnAction(event -> showCommands());

        modelSlot.setAlignment(Pos.CENTER_RIGHT);

        actions.setAlignment(Pos.CENTER_RIGHT);
        actions.getChildren().add(sendButton);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox controls = new HBox(8, attach, commandButton, spacer, modelSlot, actions);
        controls.setAlignment(Pos.CENTER_LEFT);

        VBox box = new VBox(6, input, controls);
        box.getStyleClass().add("composer-box");
        VBox.setVgrow(input, Priority.ALWAYS);

        Label hint = new Label("内容由 AI 生成，请核实重要信息");
        hint.getStyleClass().add("composer-hint");
        hint.setMaxWidth(Double.MAX_VALUE);
        hint.setAlignment(Pos.CENTER);

        // 提示条默认不占位：没配 key 时由控制器调 showKeyHint 显示，
        // 连上模型后 hideKeyHint 收起（配好之后不应该再看到这句话）。
        keyHint.getStyleClass().add("key-hint");
        keyHint.setWrapText(true);
        keyHint.setMaxWidth(Double.MAX_VALUE);
        hideKeyHint();

        getChildren().addAll(keyHint, box, hint);
    }

    public void setOnSend(Consumer<String> onSend) {
        this.onSend = onSend;
    }

    public void setOnStop(Runnable onStop) {
        this.onStop = onStop;
    }

    public void setOnCommand(Consumer<String> onCommand) {
        this.onCommand = onCommand;
    }

    private void showCommands() {
        ContextMenu menu = new ContextMenu();
        for (String[] command : new String[][] {
                {"查看上下文用量", "/context"}, {"查看技能", "/skills"}, {"重载技能", "/skills-reload"},
                {"查看后台任务", "/tasks"},
                {"手动压缩", "/compact"}, {"分叉会话", "/fork"}, {"目标状态", "/goal-status"},
                {"暂停目标", "/goal-pause"}, {"恢复目标", "/goal-resume"}, {"停止目标", "/goal-stop"},
                {"查看钩子", "/hooks"}, {"信任项目钩子", "/hooks-trust"}, {"插话", "/interject"}
        }) {
            MenuItem item = new MenuItem(command[0]);
            item.setOnAction(event -> {
                if (onCommand == null) return;
                if (command[1].equals("/interject")) {
                    javafx.scene.control.TextInputDialog dialog = new javafx.scene.control.TextInputDialog();
                    dialog.setTitle("回合中插话");
                    dialog.setHeaderText("把补充要求加入当前回合");
                    dialog.setContentText("内容：");
                    dialog.showAndWait().filter(value -> !value.isBlank())
                            .ifPresent(value -> onCommand.accept("/interject " + value));
                } else {
                    onCommand.accept(command[1]);
                }
            });
            menu.getItems().add(item);
        }
        menu.show(commandButton, javafx.geometry.Side.TOP, 0, 0);
    }

    /** 显示「还没配 key」提示条（重复调用只换文案，不会叠出多条）。 */
    public void showKeyHint(String text) {
        keyHint.setText(text == null ? "" : text);
        keyHint.setManaged(true);
        keyHint.setVisible(true);
    }

    /**
     * 收起提示条。
     *
     * <p>必须同时把 {@code managed} 置 false：只设 {@code visible=false} 时该节点仍参与布局，
     * 收起后会在输入卡片上方留出一条空白。
     */
    public void hideKeyHint() {
        keyHint.setManaged(false);
        keyHint.setVisible(false);
    }

    /** 提示条当前是否可见（冒烟与单测用，正常交互不读）。 */
    public boolean isKeyHintVisible() {
        return keyHint.isVisible();
    }

    /** 把模型下拉插到发送按钮左侧（装配完成后由控制器调用）。 */
    public void setModelPicker(Node picker) {
        if (picker == null) {
            return;
        }
        modelSlot.getChildren().setAll(picker);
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
