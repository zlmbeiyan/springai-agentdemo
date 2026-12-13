package io.github.javaside.springai.codetui.desktop.view;

import io.github.javaside.springai.codetui.agent.trace.TraceEvent;
import io.github.javaside.springai.codetui.agent.trace.TraceStage;
import io.github.javaside.springai.codetui.agent.trace.TurnTrace;
import javafx.geometry.Insets;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;

/**
 * 右侧执行追踪面板：回合选择 + 汇总 + 时间线卡片。
 *
 * <p>数据来源只有两处：回合结束时 {@code DesktopController} 推来一份快照（{@link #offer}），
 * 换会话时从磁盘整批读回（{@link #setTurns}）。面板自己不采集——采集全在核心的
 * {@code TraceRecorder} 上，UI 只负责展示。
 */
public final class TracePanel extends VBox {

    private final Label summary = new Label("暂无追踪");
    private final ComboBox<Long> turnPicker = new ComboBox<>();
    private final VBox cards = new VBox(6);
    private final List<TurnTrace> turns = new ArrayList<>();

    public TracePanel() {
        getStyleClass().add("trace-panel");
        setPrefWidth(380);
        setMinWidth(300);
        setSpacing(8);
        setPadding(new Insets(10));

        Label title = new Label("⏱ 执行追踪");
        title.getStyleClass().add("topbar-title");

        turnPicker.setVisibleRowCount(10);
        turnPicker.setOnAction(event -> renderSelected());

        ScrollPane scroll = new ScrollPane(cards);
        scroll.setFitToWidth(true);
        VBox.setVgrow(scroll, Priority.ALWAYS);

        getChildren().addAll(title, turnPicker, summary, scroll);
        renderSelected();
    }

    /** 追加或刷新一个回合（同 turnId 覆盖），并切到该回合。 */
    public void offer(TurnTrace trace) {
        if (trace == null || trace.isEmpty()) {
            return;
        }
        for (int i = 0; i < turns.size(); i++) {
            if (turns.get(i).turnId() == trace.turnId()) {
                turns.set(i, trace);
                refreshPicker(trace.turnId());
                return;
            }
        }
        turns.add(trace);
        refreshPicker(trace.turnId());
    }

    /** 换会话：整批替换，并显示最新回合。 */
    public void setTurns(List<TurnTrace> loaded) {
        turns.clear();
        if (loaded != null) {
            turns.addAll(loaded);
        }
        refreshPicker(turns.isEmpty() ? null : turns.get(turns.size() - 1).turnId());
    }

    private void refreshPicker(Long selected) {
        turnPicker.getItems().setAll(turns.stream().map(TurnTrace::turnId).toList());
        if (selected != null) {
            turnPicker.getSelectionModel().select(selected);
        } else if (!turns.isEmpty()) {
            turnPicker.getSelectionModel().selectLast();
        }
        renderSelected();
    }

    private void renderSelected() {
        cards.getChildren().clear();
        Long selected = turnPicker.getSelectionModel().getSelectedItem();
        TurnTrace trace = selected == null ? null : turns.stream()
                .filter(turn -> turn.turnId() == selected)
                .findFirst()
                .orElse(null);
        if (trace == null) {
            summary.setText("暂无追踪");
            return;
        }
        summary.setText("回合 " + trace.turnId() + " · " + trace.totalMillis() + " ms · 模型 "
                + trace.count(TraceStage.MODEL_REQUEST) + " 次 · 工具 "
                + trace.count(TraceStage.TOOL) + " 次");
        for (TraceEvent event : ordered(trace)) {
            cards.getChildren().add(card(event));
        }
    }

    /**
     * 按发生时刻稳定排序，而不是按记录顺序。
     *
     * <p>{@code MODEL_REQUEST} 要等流终止才知道耗时，是事后补记的——记录顺序里它会排在
     * 自己触发的 {@code FIRST_TOKEN} 之后。不排序的时间线会把「模型答完」画在「首 token」前面。
     * {@code Stream.sorted} 是稳定排序，同一毫秒内的事件仍保持记录顺序。
     */
    private static List<TraceEvent> ordered(TurnTrace trace) {
        return trace.events().stream()
                .sorted(java.util.Comparator.comparingLong(TraceEvent::startMillis))
                .toList();
    }

    private static VBox card(TraceEvent event) {
        Label line = new Label(TraceRow.format(event));
        line.setWrapText(true);
        VBox box = new VBox(2, line);
        box.getStyleClass().add("trace-card");
        String detail = detailOf(event);
        if (!detail.isEmpty()) {
            Label extra = new Label(detail);
            extra.setWrapText(true);
            extra.getStyleClass().add("trace-detail");
            box.getChildren().add(extra);
        }
        return box;
    }

    private static String detailOf(TraceEvent event) {
        StringBuilder sb = new StringBuilder();
        if (!event.input().isEmpty()) {
            sb.append("入：").append(event.input());
        }
        if (!event.output().isEmpty()) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append("出：").append(event.output());
        }
        return sb.toString();
    }
}
