package io.github.javaside.springai.codetui.desktop.view;

import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.Tooltip;
import javafx.scene.input.InputMethodEvent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

import java.io.File;
import java.util.List;
import java.util.function.Consumer;

/**
 * 输入区：浮起的圆角卡片 + 多行输入 + 底部工具行（附件 / 能力 / 回车发送 / 模型 / 发送）+ 一行免责小字。
 *
 * <p><b>回车发送默认开</b>：聊天客户端的肌肉记忆就是「Enter 发送」，所以默认 Enter 发送、
 * Shift+Enter 换行，Ctrl+Enter 在两种模式下都发送。开关放在输入卡片里（看得见、改得动），
 * 关掉就回到旧行为：Enter 换行、Ctrl+Enter 发送。
 *
 * <p><b>输入法组词与 Enter</b>：早先用 {@code Node.setOnInputMethodTextChanged} 覆盖式地跟踪组词，
 * 结果把 TextInputControl 自带的输入法处理顶掉，中文输入框直接打不进字。现在改用
 * {@code addEventFilter} 只读监听输入法事件（不覆盖任何属性、不消费事件），仅据此维护一个
 * 「正在组词」标志；组词中按 Enter 不发送（让输入法用来选字），提交后再按 Enter 才发送。
 * 两条路互不干扰：既不顶掉输入法，也不误发。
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
    /** 回车发送：默认开启；由设置页改动并持久化，不再在输入卡片里重复放开关。 */
    private boolean enterToSend = true;
    private final HBox actions = new HBox();
    private final HBox modelSlot = new HBox();
    private final CommandPalette palette = new CommandPalette(CommandCatalog.defaults());
    /** 「还没配 key」提示条：独立于对话区，连上模型后立即收起。 */
    private final Label keyHint = new Label();

    private Consumer<String> onSend;
    private Consumer<String> onCommand;
    private Runnable onStop;
    private boolean busy;
    /** 中文输入法正在组词（composition 非空）。ENTER 事件据此判断是「选字」还是「发送」。 */
    private boolean composing;
    /** 附件文件选择器需要窗口；由 Launcher 在装配前注入，未注入时按钮不响应。 */
    private Stage stage;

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
            if (isSendKey(event.getCode(), event.isControlDown(), event.isShiftDown(), enterToSend, composing)) {
                event.consume();
                fireSend();
            }
        });
        // 只读监听，不消费、不覆盖 setOnInputMethodTextChanged：TextInputControl 靠内部属性处理
        // 输入法提交，一旦覆盖就会「打不进字」（历史踩坑）。事件过滤器只是旁路观察组词状态。
        // composition 非空 = 正在组词（Enter 用于候选栏选字）；提交或取消后清空 = Enter 恢复发送。
        // javap 实测（javafx-graphics 21.0.5）：JavaFX 的方法名是 getComposed()/getCommitted()，
        // 不是想当然的 getComposition()/getCommittedText()——按 API 名字写会编译不过。
        // 提交（committed 非空）时不能立刻清 composing：选字那一下的 KeyEvent 可能晚于提交事件到达，
        // 立刻清零会让那个 Enter 漏过去误发。用下一帧复位，把选字与「提交后再按 Enter」隔开。
        input.addEventFilter(InputMethodEvent.INPUT_METHOD_TEXT_CHANGED, event -> {
            boolean hasComposed = event.getComposed() != null && !event.getComposed().isEmpty();
            boolean hasCommitted = event.getCommitted() != null && !event.getCommitted().isEmpty();
            if (hasComposed) {
                composing = true;
            } else if (hasCommitted) {
                Platform.runLater(() -> composing = false);
            } else {
                composing = false;             // 组词被取消（如 Esc）
            }
        });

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
        attach.setTooltip(new Tooltip("添加图片/文件（路径会插入输入框，模型自动识别）"));
        attach.setOnAction(event -> openFileChooser());

        commandButton.getStyleClass().add("round-button");
        commandButton.setTooltip(new Tooltip("核心能力（/ 或 Ctrl+K）"));
        commandButton.setOnAction(event -> openPalette());

        // 默认开启：Enter 发送是聊天客户端的肌肉记忆；关掉就回到 Enter 换行 + Ctrl+Enter 发送
        updateSendHint();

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

        palette.setOnClose(input::requestFocus);        // Esc 关闭后焦点还给输入框
        palette.setOnExecute(this::executeCommand);
        getChildren().add(1, palette);                  // 输入卡片上方，打开时把 hint 往下推
    }

    /** 注入主窗口，供附件文件选择器使用（Launcher 装配前调用）。 */
    public void setStage(Stage stage) {
        this.stage = stage;
    }

    /**
     * 打开附件选择器：把选中的文件路径插进输入框。
     *
     * <p>核心的 {@code ImageAttachmentDetector} 从文本里的裸路径识别图片并自动附到请求，
     * 桌面端不需要自己管理附件模型——选文件这件事的终点就是「把路径放进输入框」。
     * 多选时逐条插入；路径里的空格无需转义（检测器会按最小可用路径重组）。
     */
    private void openFileChooser() {
        if (stage == null) {
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setTitle("选择要添加的图片或文件");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(
                "图片与常用文件", "*.png", "*.jpg", "*.jpeg", "*.gif", "*.webp", "*.bmp", "*.*"));
        List<File> picked = chooser.showOpenMultipleDialog(stage);
        if (picked == null || picked.isEmpty()) {
            return;
        }
        StringBuilder sb = new StringBuilder(input.getText() == null ? "" : input.getText());
        for (File file : picked) {
            if (sb.length() > 0 && !sb.toString().endsWith("\n")) {
                sb.append(' ');
            }
            sb.append(file.getAbsolutePath());
        }
        input.setText(sb.toString());
        input.requestFocus();
        input.positionCaret(input.getLength());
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
        sendButton.setTooltip(new Tooltip(enterToSend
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
        return isSendKey(code, controlDown, shiftDown, enterToSend, false);
    }

    /**
     * 带输入法组词状态的发送判定。
     *
     * <p>组词中（{@code composing=true}）的 Enter 是输入法用来确认候选字的，不能当发送——
     * 否则拼音打到一半就把半句话发了出去。Ctrl+Enter 是显式发送意图，即使组词中也放行。
     */
    static boolean isSendKey(KeyCode code, boolean controlDown, boolean shiftDown, boolean enterToSend,
                             boolean composing) {
        if (code != KeyCode.ENTER) {
            return false;
        }
        if (composing) {
            return controlDown;
        }
        return controlDown || (enterToSend && !shiftDown);
    }

    /** 「回车发送」当前是否开启（冒烟用）。 */
    public boolean isEnterToSend() {
        return enterToSend;
    }

    /**
     * 由设置页应用「回车发送」偏好（就地生效，不重建输入区）。
     * 持久化由调用方（DesktopLauncher）负责，这里只管行为与提示。
     */
    public void setEnterToSend(boolean value) {
        this.enterToSend = value;
        updateSendHint();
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
