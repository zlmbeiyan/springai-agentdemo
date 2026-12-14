package io.github.javaside.springai.codetui.desktop.view;

import io.github.javaside.springai.codetui.agent.trace.TraceEvent;
import io.github.javaside.springai.codetui.agent.trace.TraceStage;
import io.github.javaside.springai.codetui.agent.trace.TurnTrace;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.List;

/**
 * 右侧执行追踪面板：只显示**当前查看的那一轮**（turn）的时间线。
 *
 * <p>刻意不做回合下拉：追踪按钮挂在每条用户消息右侧，点哪条看哪条，一一对应。
 * 数据来源只有两处：回合结束时 {@code DesktopController} 推来的快照（{@link #show}），
 * 以及点追踪按钮时从磁盘取的那个回合。面板自己不采集——采集全在核心的
 * {@code TraceRecorder} 上，UI 只负责展示。
 */
public final class TracePanel extends VBox {

    private final Label summary = new Label();
    private final VBox cards = new VBox(6);
    private final Label empty = new Label();

    private Runnable onClose = () -> { };

    public TracePanel() {
        getStyleClass().add("trace-panel");
        setPrefWidth(390);
        setMinWidth(320);
        setSpacing(10);
        setPadding(new Insets(12, 14, 12, 14));

        Label title = new Label("⏱ 执行追踪");
        title.getStyleClass().add("trace-title");

        Button close = new Button("✕");
        close.getStyleClass().add("trace-close");
        close.setTooltip(new Tooltip("关闭追踪面板"));
        close.setOnAction(event -> onClose.run());

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox header = new HBox(8, title, spacer, close);
        header.setAlignment(Pos.CENTER_LEFT);

        summary.getStyleClass().add("trace-summary");
        summary.setWrapText(true);

        empty.setText("点用户消息右侧的 ⏱ 查看该轮执行过程");
        empty.getStyleClass().add("trace-empty");
        empty.setWrapText(true);
        empty.setAlignment(Pos.CENTER);
        VBox.setVgrow(empty, Priority.ALWAYS);

        cards.getStyleClass().add("trace-cards");

        ScrollPane scroll = new ScrollPane();
        scroll.setFitToWidth(true);
        scroll.getStyleClass().add("trace-scroll");
        VBox.setVgrow(scroll, Priority.ALWAYS);

        getChildren().addAll(header, summary, scroll);
        show(null);
    }

    /** 面板右上角 ✕ 的回调（由 Launcher 隐藏面板并清高亮）。 */
    public void setOnClose(Runnable onClose) {
        this.onClose = onClose == null ? () -> { } : onClose;
    }

    /** 显示一份回合快照；null/empty 显示空态。 */
    public void show(TurnTrace trace) {
        cards.getChildren().clear();
        if (trace == null || trace.isEmpty()) {
            summary.setText("尚无追踪数据");
            summary.getStyleClass().remove("trace-summary-filled");
            scrollHolder().setContent(empty);
            return;
        }
        summary.setText("起始 " + startClock(trace) + "  ·  " + trace.totalMillis() + " ms  ·  模型 "
                + trace.count(TraceStage.MODEL_REQUEST) + " 次  ·  工具 "
                + trace.count(TraceStage.TOOL) + " 次  ·  " + trace.events().size() + " 条事件");
        if (!summary.getStyleClass().contains("trace-summary-filled")) {
            summary.getStyleClass().add("trace-summary-filled");
        }
        for (TraceEvent event : ordered(trace)) {
            cards.getChildren().add(card(event));
        }
        scrollHolder().setContent(cards);
    }

    /** 复用同一个 ScrollPane 容器；构造时它是第三个 child。 */
    private ScrollPane scrollHolder() {
        return (ScrollPane) getChildren().get(2);
    }

    /**
     * 回合的起始时刻（{@code HH:mm:ss}）。
     *
     * <p>汇总条不能印 {@code trace.turnId()}：存档按 traceId 命名，从磁盘读回来的 turnId
     * 就是那串毫秒时间戳编码（十几位数字），用户看到的是「回合 1765824000123」。
     * 起始时刻既能区分回合，又能和对话里「本轮 · … · 14:23」那行对上。
     */
    private static String startClock(TurnTrace trace) {
        long first = trace.events().stream().mapToLong(TraceEvent::startMillis).min().orElse(0L);
        if (first <= 0L) {
            return "--:--";
        }
        return java.time.Instant.ofEpochMilli(first)
                .atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"));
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

    /**
     * 一张事件卡：头行（时间 · 阶段 · 耗时 · 采集点）、摘要、详情（入/出）。
     *
     * <p>摘要与详情都可能很长（模型请求带整段上下文、回复与工具输出可到 32K），默认折叠成
     * {@code TraceCardText} 的预览；有任一段被裁过就整卡可点，点一下展开全文、再点收起。
     * 没有内容被裁的卡片不加展开入口——点不动也不会误导。
     */
    private static VBox card(TraceEvent event) {
        Label head = new Label(TraceRow.format(event));
        head.setWrapText(true);

        String fullSummary = event.summary() == null ? "" : event.summary();
        String fullDetail = detailOf(event);
        TraceCardText.Preview sumPreview = TraceCardText.preview(fullSummary);
        TraceCardText.Preview detPreview = TraceCardText.preview(fullDetail);

        VBox box = new VBox(3, head);
        box.getStyleClass().add("trace-card");
        box.getStyleClass().add(traceStageClass(event.stage()));

        Label sumLabel = new Label();
        sumLabel.setWrapText(true);
        sumLabel.getStyleClass().add("trace-card-summary");
        if (!fullSummary.isEmpty()) {
            sumLabel.setText(sumPreview.text());
            box.getChildren().add(sumLabel);
        }

        Label detailLabel = new Label();
        detailLabel.setWrapText(true);
        detailLabel.getStyleClass().add("trace-detail");
        if (!fullDetail.isEmpty()) {
            detailLabel.setText(detPreview.text());
            box.getChildren().add(detailLabel);
        }

        if (!sumPreview.clipped() && !detPreview.clipped()) {
            return box;
        }
        Label hint = new Label("▸ 点击展开详情");
        hint.getStyleClass().add("trace-hint");
        box.getChildren().add(hint);
        box.getStyleClass().add("trace-card-expandable");

        boolean[] expanded = {false};
        box.setOnMouseClicked(click -> {
            expanded[0] = !expanded[0];
            if (expanded[0]) {
                if (!fullSummary.isEmpty()) {
                    sumLabel.setText(fullSummary);
                }
                if (!fullDetail.isEmpty()) {
                    detailLabel.setText(fullDetail);
                }
                hint.setText("▾ 点击收起");
                if (!box.getStyleClass().contains("expanded")) {
                    box.getStyleClass().add("expanded");
                }
            } else {
                if (!fullSummary.isEmpty()) {
                    sumLabel.setText(sumPreview.text());
                }
                if (!fullDetail.isEmpty()) {
                    detailLabel.setText(detPreview.text());
                }
                hint.setText("▸ 点击展开详情");
                box.getStyleClass().remove("expanded");
            }
        });
        return box;
    }

    private static String traceStageClass(TraceStage stage) {
        return switch (stage) {
            case MODEL_REQUEST, FIRST_TOKEN, REASONING -> "trace-stage-model";
            case TOOL, APPROVAL -> "trace-stage-tool";
            case RESPONSE -> "trace-stage-output";
            case ERROR -> "trace-stage-error";
            default -> "trace-stage-other";
        };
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
