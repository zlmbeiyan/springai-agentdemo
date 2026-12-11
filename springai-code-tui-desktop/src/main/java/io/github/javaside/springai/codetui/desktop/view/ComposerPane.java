package io.github.javaside.springai.codetui.desktop.view;

import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.function.Consumer;

/**
 * 输入区：浮起的圆角卡片 + 多行输入 + 底部工具行（附件 / 能力 / 回车发送 / 模型 / 发送）+ 一行免责小字。
 *
 * <p><b>回车发送默认开</b>：聊天客户端的肌肉记忆就是「Enter 发送」，所以默认 Enter 发送、
 * Shift+Enter 换行，Ctrl+Enter 在两种模式下都发送。开关放在输入卡片里（看得见、改得动），
 * 关掉就回到旧行为：Enter 换行、Ctrl+Enter 发送。
 *
 * <p><b>不碰输入法通路</b>：曾用 {@code Node.setOnInputMethodTextChanged} 跟踪组词状态以避开
 * 「组词时 Enter 误发」，结果中文输入法下整个输入框打不进字——那个属性会把 TextInputControl
 * 自带的输入法处理顶掉（实测同一个 InputMethodEvent，设了属性的 TextArea 收不到提交的文字）。
 * 已知取舍：组词时按 Enter 可能提前发送，也不动输入法。
 *
 * <p><b>发送与停止是同一位置的两种状态</b>（圆形按钮）：闲时发送、忙时停止。
 * 忙时发送按钮不置灰——消息会进排队队列，置灰等于逼用户等回合结束。
 *
 * <p><b>能力面板</b>：命令定义在 {@link CommandCatalog} 单点维护；输入区只提供三种入口
 * （空输入时打 `/`、{@code Ctrl+K}、⌘ 按钮），选择结果以命令字符串回传 controller——
 * controller 的字符串匹配分支不会把命令当普通消息发给模型。
 */
public final class ComposerPane extends VBox {

    private final TextArea input = new TextArea();
    private final Button sendButton = new Button("↑");
    private final Button stopButton = new Button("■");
    private final Button commandButton = new Button("⌘");
    private final CheckBox enterToSend = new CheckBox("回车发送");
    private final HBox actions = new HBox();
    private final HBox modelSlot = new HBox();
    private final CommandPalette palette = new CommandPalette(CommandCatalog.defaults());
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
                openPalette();
                return;
            }
            // 空输入时打 `/` 打开面板：已输入内容时不拦截，避免表达式/路径里的斜杠被吃掉。
            if (event.getCode() == KeyCode.SLASH && (input.getText() == null || input.getText().isEmpty())) {
                event.consume();
                openPalette();
                return;
            }
            if (isSendKey(event.getCode(), event.isControlDown(), event.isShiftDown(),
                    enterToSend.isSelected())) {
                event.consume();
                fireSend();
            }
        });
        // 别在这里挂 InputMethodEvent 跟踪组词状态：Node.setOnInputMethodTextChanged 一设上，
        // TextInputControl 自己的输入法通路就被顶掉——实测同一个 InputMethodEvent 提交 "ni"，
        // 不设属性的 TextArea 得到 "ni"，设了属性的得到空串；中文输入法下表现就是「输入框打不进字」。
        // 宁可接受「组词时按 Enter 可能提前发送」，也不能让输入框变砖。

        sendButton.getStyleClass().add("send-button");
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
        commandButton.setTooltip(new Tooltip("核心能力（/ 或 Ctrl+K）"));
        commandButton.setOnAction(event -> openPalette());

        // 默认选中：Enter 发送是聊天客户端的肌肉记忆；取消勾选就回到 Enter 换行 + Ctrl+Enter 发送
        enterToSend.getStyleClass().add("composer-toggle");
        enterToSend.setSelected(true);
        enterToSend.setTooltip(new Tooltip("勾选：Enter 发送、Shift+Enter 换行；取消：Enter 换行、Ctrl+Enter 发送"));
        // 点完开关把焦点还给输入框：拨一下开关就丢掉焦点、下一句话得重新点一下，很烦
        enterToSend.setFocusTraversable(false);
        enterToSend.selectedProperty().addListener((obs, oldValue, value) -> {
            updateSendHint();
            input.requestFocus();
        });
        updateSendHint();

        modelSlot.setAlignment(Pos.CENTER_RIGHT);

        actions.setAlignment(Pos.CENTER_RIGHT);
        actions.getChildren().add(sendButton);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox controls = new HBox(8, attach, commandButton, enterToSend, spacer, modelSlot, actions);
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

        palette.setOnClose(input::requestFocus);        // Esc 关闭后焦点还给输入框
        palette.setOnExecute(this::executeCommand);
        getChildren().add(1, palette);                  // 输入卡片上方，打开时把 hint 往下推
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

    /** 发送按钮的提示跟着开关走：两种模式下「怎么发」不一样，提示不能写死。 */
    private void updateSendHint() {
        sendButton.setTooltip(new Tooltip(enterToSend.isSelected()
                ? "发送（Enter，Shift+Enter 换行）"
                : "发送（Ctrl+Enter）"));
    }

    /**
     * 这个按键算不算「发送」。
     *
     * <p>抽成静态纯函数是为了可单测：{@code ComposerPane} 要 JavaFX 工具包才能实例化，
     * 而这条判定最容易改错（开了回车发送还能不能换行、关掉之后 Ctrl+Enter 还灵不灵）。
     */
    static boolean isSendKey(KeyCode code, boolean controlDown, boolean shiftDown, boolean enterToSend) {
        if (code != KeyCode.ENTER) {
            return false;
        }
        return controlDown || (enterToSend && !shiftDown);
    }

    /** 「回车发送」当前是否勾选（冒烟用）。 */
    public boolean isEnterToSend() {
        return enterToSend.isSelected();
    }

    private void openPalette() {
        palette.open();
        palette.focusSearch();
    }

    /** 面板选中项 → 命令字符串回传 controller；带参数的命令仍走既有输入对话框。 */
    private void executeCommand(CommandCatalog.Spec spec) {
        if (onCommand == null) {
            return;
        }
        if (spec.id().equals("interject")) {
            TextInputDialog dialog = new TextInputDialog();
            dialog.setTitle("回合中插话");
            dialog.setHeaderText("把补充要求加入当前回合");
            dialog.setContentText("内容：");
            dialog.showAndWait().filter(value -> !value.isBlank())
                    .ifPresent(value -> onCommand.accept("/interject " + value.strip()));
            return;
        }
        if (spec.id().equals("task-kill")) {
            TextInputDialog dialog = new TextInputDialog();
            dialog.setTitle("终止后台任务");
            dialog.setHeaderText("输入要终止的任务 id");
            dialog.setContentText("任务 id：");
            dialog.showAndWait().filter(value -> !value.isBlank())
                    .ifPresent(value -> onCommand.accept("/task-kill " + value.strip()));
            return;
        }
        if (spec.id().equals("goal")) {
            TextInputDialog dialog = new TextInputDialog();
            dialog.setTitle("设定目标循环");
            dialog.setHeaderText("输入目标达成条件");
            dialog.setContentText("条件：");
            dialog.showAndWait().filter(value -> !value.isBlank())
                    .ifPresent(value -> onCommand.accept("/goal " + value.strip()));
            return;
        }
        onCommand.accept("/" + spec.id());
    }

    /** 模型装配状态变化时同步给面板，决定只读/写命令是否可用。 */
    public void setAssembled(boolean assembled) {
        palette.setAssembled(assembled);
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
        palette.setBusy(busy);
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
