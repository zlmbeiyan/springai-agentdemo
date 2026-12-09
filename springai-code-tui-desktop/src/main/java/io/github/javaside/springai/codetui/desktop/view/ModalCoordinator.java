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
import javafx.stage.Window;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 模态协调器：每帧取队首请求，弹对应对话框，应答后移除。
 *
 * <p><b>三条纪律</b>（对应 {@code AgentListener} 的 javadoc 与 spec 事实 #8/#9）：
 * <ol>
 *   <li>不在回调里阻塞——这里只从队列取，工具线程早已 park 在一次性应答口上；</li>
 *   <li>应答恰好一次——统一走 {@code bridge.answerModal}，它内部有已应答集合；</li>
 *   <li>对话框被 X 关闭也必须应答——否则请求留在队列，下一帧再弹，用户永远关不掉。</li>
 * </ol>
 *
 * <p>{@code showAndWait} 会嵌套事件循环，{@code AnimationTimer} 仍会触发；{@link ModalGate}
 * 保证重入时不会叠出第二个对话框。
 */
public final class ModalCoordinator {

    private final DesktopSessionBridge bridge;
    private final Window owner;
    private final ModalGate gate = new ModalGate();

    public ModalCoordinator(DesktopSessionBridge bridge, Window owner) {
        this.bridge = bridge;
        this.owner = owner;
    }

    /** 每帧调用（FX 线程）。无待处理请求时立即返回。 */
    public void poll() {
        ModalRequest next = bridge.nextModal();
        if (!gate.tryAcquire(next)) {
            return;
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
                bridge.answerModal(next, ModalRequest::cancel);
            }
        } finally {
            gate.release();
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

        // 点 X 关闭返回 empty：必须落到 CANCEL，否则请求留在队列反复弹窗
        ButtonType result = dialog.showAndWait().orElse(cancelTurn);
        PermissionOutcome outcome = result == allowOnce ? PermissionOutcome.ALLOW_ONCE
                : result == allowSession ? PermissionOutcome.ALLOW_SESSION
                : result == allowAlways ? PermissionOutcome.ALLOW_ALWAYS
                : result == deny ? PermissionOutcome.DENY
                : PermissionOutcome.CANCEL;

        bridge.answerModal(request, r -> ((PermissionRequest) r).responder().respond(outcome));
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
        ButtonType result = dialog.showAndWait().orElse(cancel);

        if (result == submit) {
            Map<String, String> answers = new LinkedHashMap<>();
            for (int i = 0; i < questions.size(); i++) {
                answers.put(questions.get(i).question(), readers.get(i).get());
            }
            bridge.answerModal(request, r -> ((AskRequest) r).responder().answer(answers));
        } else {
            bridge.answerModal(request, r -> ((AskRequest) r).responder().cancel());
        }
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

        ButtonType result = dialog.showAndWait().orElse(cancel);
        PlanOutcome outcome = result == approveAccept ? PlanOutcome.APPROVE_ACCEPT_EDITS
                : result == approveDefault ? PlanOutcome.APPROVE_DEFAULT
                : result == keepPlanning ? PlanOutcome.KEEP_PLANNING
                : PlanOutcome.CANCEL;
        String text = outcome == PlanOutcome.KEEP_PLANNING ? feedback.getText() : "";

        bridge.answerModal(request, r -> ((PlanRequest) r).responder().respond(outcome, text));
    }

    private Dialog<ButtonType> baseDialog(String title) {
        Dialog<ButtonType> dialog = new Dialog<>();
        if (owner != null) {
            dialog.initOwner(owner);
            dialog.initModality(Modality.WINDOW_MODAL);
        }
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
