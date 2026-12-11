package io.github.javaside.springai.codetui.desktop.view;

import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.Priority;
import io.github.javaside.springai.codetui.agent.session.ContextStats;
import io.github.javaside.springai.codetui.agent.session.TokenUsageAccumulator;

/**
 * 状态行：一行小字，位于输入区上方。
 *
 * <p>只在文本真的变化时才 {@code setText}：{@code AnimationTimer} 每帧都会调用
 * {@link #update(String)}，无条件设置会触发无谓的布局失效。
 */
public final class StatusBarPane extends HBox {

    private final Label label = new Label("就绪");
    private final Label usage = new Label("◉ 用量 --");
    private String last;

    public StatusBarPane() {
        getStyleClass().add("statusbar");
        setAlignment(Pos.CENTER_LEFT);
        label.getStyleClass().add("status-text");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        usage.getStyleClass().add("usage-pill");
        usage.setTooltip(new Tooltip("上下文与缓存用量"));
        getChildren().addAll(label, spacer, usage);
        last = label.getText();
    }

    public void update(String text) {
        if (text == null || text.equals(last)) {
            return;
        }
        last = text;
        label.setText(text);
    }

    /** 更新紧凑用量指示；悬停可查看上下文分项。 */
    public void updateUsage(ContextStats stats, int turns, long totalElapsedNanos, long elapsedNanos, double outputRate,
                            TokenUsageAccumulator.Snapshot usageTotal) {
        if (stats == null) return;
        long window = Math.max(0, stats.contextWindow());
        int percent = window == 0 ? 0 : (int) Math.min(100, stats.estimatedTokens() * 100 / window);
        String current = "◉ " + turns + " 轮 · 总 "
                + String.format(java.util.Locale.ROOT, "%.1f", totalElapsedNanos / 1_000_000_000.0)
                + " 秒 · 本轮 " + String.format(java.util.Locale.ROOT, "%.1f", elapsedNanos / 1_000_000_000.0)
                + " 秒 · " + String.format(java.util.Locale.ROOT, "%.1f", outputRate) + " tok/s · 用量 "
                + compact(usageTotal.promptTokens() + usageTotal.completionTokens()) + " tok · 缓存命中 "
                + (stats.cacheHitPercent() == null ? "--" : stats.cacheHitPercent() + "%") + " · 上下文 " + percent + "%";
        usage.setText(current);
        Integer cachePercent = stats.cacheHitPercent();
        usage.setTooltip(new Tooltip("本轮上下文\n估算输入：" + String.format("%,d", stats.estimatedTokens())
                + " tok\n事件：" + stats.events() + "（用户 " + stats.userEvents() + " / 助手 "
                + stats.assistantEvents() + " / 工具 " + stats.toolEvents() + "）\n窗口占用：" + percent
                + "%（" + String.format("%,d", window) + " tok）\n计费输入："
                + String.format("%,d", stats.billedInputTokens()) + " tok\n缓存命中："
                + (cachePercent == null ? "暂无数据" : cachePercent + "%")));
    }

    private static String compact(long value) {
        if (value >= 1000) return String.format(java.util.Locale.ROOT, "%.1fk", value / 1000.0);
        return Long.toString(value);
    }
}
