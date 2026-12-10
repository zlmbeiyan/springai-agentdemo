package io.github.javaside.springai.codetui.desktop.view;

import io.github.javaside.springai.codetui.agent.seam.AskRequest;
import io.github.javaside.springai.codetui.agent.seam.ModalRequest;
import io.github.javaside.springai.codetui.agent.seam.OptionSpec;
import io.github.javaside.springai.codetui.agent.seam.PermissionOutcome;
import io.github.javaside.springai.codetui.agent.seam.PermissionRequest;
import io.github.javaside.springai.codetui.agent.seam.PlanOutcome;
import io.github.javaside.springai.codetui.agent.seam.PlanRequest;
import io.github.javaside.springai.codetui.agent.seam.QuestionSpec;
import io.github.javaside.springai.codetui.desktop.DesktopSessionBridge;
import io.github.javaside.springai.codetui.desktop.ModalGate;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 模态协调器：每帧取队首请求，弹对应对话框，应答后移除。
 *
 * <p><b>为什么用 {@code show()} 而不是 {@code showAndWait()}</b>：{@link #poll()} 由
 * {@code AnimationTimer.handle} 每帧调用，处在 JavaFX 的 pulse 里。{@code showAndWait()}
 * 在动画/布局处理期间被禁止，会抛 {@code IllegalStateException}，于是出现这条死循环：
 * 弹窗失败 → 请求没被应答 → 留在队列 → 下一帧再弹 → 再抛。实测后果是 FX 线程 30 秒烧在
 * {@code StyleManager.findMatchingStyles}（每帧重建一次对话框并重新算样式），
 * 而工具线程 park 在 {@code PermissionCallback.askThenAct} 上永远等不到应答——
 * 界面表现为「一直思考中、点不动」。
 *
 * <p>现在改成异步：{@code show()} 立即返回，关闭时在 {@code setOnHidden} 里应答；
 * 弹窗过程若抛异常，按「取消」应答，绝不让回合挂在等应答上。
 *
 * <p><b>三条纪律</b>（对应 {@code AgentListener} 的 javadoc 与 spec 事实 #8/#9）：
 * <ol>
 *   <li>不在回调里阻塞——工具线程早已 park 在一次性应答口上；</li>
 *   <li>应答恰好一次——统一走 {@code bridge.answerModal}，它内部有已应答集合；</li>
 *   <li>对话框被 X 关闭也必须应答——否则请求留在队列，下一帧再弹，用户永远关不掉。</li>
 * </ol>
 */
public final class ModalCoordinator {

    private static final Logger log = LoggerFactory.getLogger(ModalCoordinator.class);

    private final DesktopSessionBridge bridge;
    private final Window owner;

    /** 一次只展示一个请求：对话框是异步的，未关闭前不能再取队，否则同一请求会叠出多个窗口。 */
    private final ModalGate gate = new ModalGate();

    public ModalCoordinator(DesktopSessionBridge bridge, Window owner) {
        this.bridge = bridge;
        this.owner = owner;
    }

    /** 每帧调用（FX 线程）。无待处理请求、或已有一个对话框在等用户操作时立即返回。 */
    public void poll() {
        ModalRequest next = bridge.nextModal();
        if (!gate.tryAcquire(next)) {
            return;                          // next 为 null，或已有对话框在展示
        }
        try {
            if (next instanceof PermissionRequest permission) {
                showPermission(permission);
            } else if (next instanceof AskRequest ask) {
                showAsk(ask);
            } else if (next instanceof PlanRequest plan) {
                showPlan(plan);
            } else {
                // 未知实现：按取消处理，避免队列被一条无法展示的请求永久堵住
                gate.release();
                bridge.answerModal(next, ModalRequest::cancel);
            }
        } catch (RuntimeException e) {
            // 弹窗本身失败不能把回合挂死：直接按取消应答，让 agent 走「换个做法」分支
            gate.release();
            log.warn("弹窗失败，已按取消应答（{}）", e.toString());
            bridge.answerModal(next, ModalRequest::cancel);
        }
    }

    private void showPermission(PermissionRequest request) {
        ButtonType allowOnce = new ButtonType("允许一次", ButtonBar.ButtonData.OK_DONE);
        ButtonType allowSession = new ButtonType("本会话允许", ButtonBar.ButtonData.OK_DONE);
        ButtonType allowAlways = new ButtonType("永久允许", ButtonBar.ButtonData.OK_DONE);
        ButtonType deny = new ButtonType("拒绝（换个做法）", ButtonBar.ButtonData.NO);
        ButtonType cancelTurn = new ButtonType("取消回合", ButtonBar.ButtonData.CANCEL_CLOSE);

        Dialog<ButtonType> dialog = baseDialog("需要审批：" + request.toolName());
        dialog.getDialogPane().getButtonTypes().addAll(allowOnce, allowSession, allowAlways, deny, cancelTurn);
        dialog.getDialogPane().setContent(readOnlyText(describePermission(request), 12));

        showAsync(dialog, cancelTurn, result -> {
            PermissionOutcome outcome = result == allowOnce ? PermissionOutcome.ALLOW_ONCE
                    : result == allowSession ? PermissionOutcome.ALLOW_SESSION
                    : result == allowAlways ? PermissionOutcome.ALLOW_ALWAYS
                    : result == deny ? PermissionOutcome.DENY
                    : PermissionOutcome.CANCEL;
            bridge.answerModal(request, r -> ((PermissionRequest) r).responder().respond(outcome));
        });
    }

    private String describePermission(PermissionRequest request) {
        StringBuilder body = new StringBuilder();
        if (request.taskId() != null) {
            body.append("来自子 agent：").append(request.taskId()).append('\n');
        }
        if (request.reason() != null && !request.reason().isBlank()) {
            body.append("原因：").append(request.reason()).append('\n');
        }
        body.append("目标：").append(request.target() == null ? "" : request.target());
        if (request.rawInput() != null && !request.rawInput().isBlank()) {
            body.append("\n\n入参：\n").append(request.rawInput());
        }
        return body.toString();
    }

    private void showAsk(AskRequest request) {
        ButtonType submit = new ButtonType("提交", ButtonBar.ButtonData.OK_DONE);
        ButtonType cancel = new ButtonType("取消", ButtonBar.ButtonData.CANCEL_CLOSE);

        Dialog<ButtonType> dialog = baseDialog("模型提问");
        dialog.getDialogPane().getButtonTypes().addAll(submit, cancel);

        List<QuestionSpec> questions = request.questions();
        List<Supplier<String>> readers = new ArrayList<>();
        VBox box = new VBox(12);

        for (QuestionSpec question : questions) {
            Label title = new Label(question.question());
            title.setWrapText(true);
            box.getChildren().add(title);

            if (question.multiSelect()) {
                List<CheckBox> boxes = new ArrayList<>();
                for (OptionSpec option : question.options()) {
                    CheckBox checkBox = new CheckBox(labelOf(option));
                    checkBox.setUserData(option.label());
                    boxes.add(checkBox);
                    box.getChildren().add(checkBox);
                }
                readers.add(() -> {
                    List<String> picked = new ArrayList<>();
                    for (CheckBox checkBox : boxes) {
                        if (checkBox.isSelected()) {
                            picked.add(String.valueOf(checkBox.getUserData()));
                        }
                    }
                    return String.join(",", picked);
                });
            } else {
                ComboBox<OptionSpec> combo = new ComboBox<>();
                combo.getItems().addAll(question.options());
                combo.getSelectionModel().selectFirst();
                combo.setConverter(new javafx.util.StringConverter<>() {
                    @Override
                    public String toString(OptionSpec option) {
                        return option == null ? "" : labelOf(option);
                    }

                    @Override
                    public OptionSpec fromString(String string) {
                        return null;                 // 只读下拉，不需要反向转换
                    }
                });
                box.getChildren().add(combo);
                readers.add(() -> {
                    OptionSpec selected = combo.getValue();
                    return selected == null ? "" : selected.label();
                });
            }
        }

        dialog.getDialogPane().setContent(box);

        // 读数必须在对话框关闭后做：show() 是异步的，这里拿到的才是用户的最终选择
        showAsync(dialog, cancel, result -> {
            if (result == submit) {
                Map<String, String> answers = new LinkedHashMap<>();
                for (int i = 0; i < questions.size(); i++) {
                    answers.put(questions.get(i).question(), readers.get(i).get());
                }
                bridge.answerModal(request, r -> ((AskRequest) r).responder().answer(answers));
            } else {
                bridge.answerModal(request, r -> ((AskRequest) r).responder().cancel());
            }
        });
    }

    private void showPlan(PlanRequest request) {
        ButtonType approveAccept = new ButtonType("批准（自动接受编辑）", ButtonBar.ButtonData.OK_DONE);
        ButtonType approveDefault = new ButtonType("批准（逐个确认）", ButtonBar.ButtonData.OK_DONE);
        ButtonType keepPlanning = new ButtonType("继续完善", ButtonBar.ButtonData.OTHER);
        ButtonType cancel = new ButtonType("取消", ButtonBar.ButtonData.CANCEL_CLOSE);

        Dialog<ButtonType> dialog = baseDialog("计划审批");
        dialog.getDialogPane().getButtonTypes().addAll(approveAccept, approveDefault, keepPlanning, cancel);

        TextArea plan = readOnlyText(request.plan(), 18);
        TextArea feedback = new TextArea();
        feedback.setPromptText("选择「继续完善」时填写反馈（可留空）");
        feedback.setPrefRowCount(3);
        feedback.setWrapText(true);

        VBox box = new VBox(8, plan, new Label("反馈："), feedback);
        dialog.getDialogPane().setContent(box);

        showAsync(dialog, cancel, result -> {
            PlanOutcome outcome = result == approveAccept ? PlanOutcome.APPROVE_ACCEPT_EDITS
                    : result == approveDefault ? PlanOutcome.APPROVE_DEFAULT
                    : result == keepPlanning ? PlanOutcome.KEEP_PLANNING
                    : PlanOutcome.CANCEL;
            String text = outcome == PlanOutcome.KEEP_PLANNING ? feedback.getText() : "";
            bridge.answerModal(request, r -> ((PlanRequest) r).responder().respond(outcome, text));
        });
    }

    /**
     * 异步展示：{@code show()} 立即返回，关闭后在 {@code onHidden} 里取结果并应答。
     *
     * <p>{@code getResult()} 为 null 表示用户点 X 关掉的，此时必须落到 fallback（CANCEL），
     * 否则请求留在队列里反复弹窗。
     */
    private void showAsync(Dialog<ButtonType> dialog, ButtonType fallback, Consumer<ButtonType> onResult) {
        dialog.setOnHidden(event -> {
            gate.release();
            ButtonType result = dialog.getResult();
            onResult.accept(result == null ? fallback : result);
        });
        dialog.show();
        // 置顶：审批请求被挡住时界面看起来就是「卡死」。Dialog 自身在 JavaFX 17 上没有
        // setAlwaysOnTop（该 API 只到 Window/Stage），只能等 show() 建出 Stage 后再设。
        if (dialog.getDialogPane().getScene() != null
                && dialog.getDialogPane().getScene().getWindow() instanceof Stage stage) {
            stage.setAlwaysOnTop(true);
        }
    }

    private Dialog<ButtonType> baseDialog(String title) {
        Dialog<ButtonType> dialog = new Dialog<>();
        if (owner != null) {
            dialog.initOwner(owner);
        }
        // 不锁主窗口：弹窗万一跑到副屏或被其他窗口盖住，用户至少还能点主窗口的「停止」
        dialog.initModality(Modality.NONE);
        dialog.setTitle(title);
        dialog.setResizable(true);
        return dialog;
    }

    private static TextArea readOnlyText(String text, int rows) {
        TextArea area = new TextArea(text == null ? "" : text);
        area.setEditable(false);
        area.setWrapText(true);
        area.setPrefRowCount(rows);
        area.setPrefColumnCount(70);
        return area;
    }

    private static String labelOf(OptionSpec option) {
        String description = option.description();
        return description == null || description.isBlank()
                ? option.label()
                : option.label() + " — " + description;
    }
}
