package io.github.javaside.springai.codetui.desktop;

import io.github.javaside.springai.codetui.agent.state.ConversationState.Status;

import java.util.ArrayList;
import java.util.List;

/**
 * 状态行文本：把 {@code ConversationState} 的若干查询合成一行可读文字。
 *
 * <p>纯函数、不碰 JavaFX——状态行是用户判断「是不是卡住了」的唯一依据，
 * 每条分支都必须能被单测钉死（尤其是「配额等待过期后必须消失」）。
 *
 * <p>配额等待用<b>向下取整</b>的秒数：剩余 12.4s 显示 12s，最后 1 秒内显示 1s，
 * 不会出现「还剩 0s」这种让人以为卡死的文案。
 */
public final class StatusText {

    private StatusText() {
    }

    public static String format(Status status, String activeTool, String retryLabel,
                                Long quotaWaitDeadline, boolean compacting,
                                int backgroundRunning, long nowMillis) {
        String base = switch (status == null ? Status.IDLE : status) {
            case IDLE -> "就绪";
            case THINKING -> "思考中…";
            case RUNNING_TOOL -> isBlank(activeTool) ? "运行工具…" : "运行 " + activeTool + "…";
            case RETRYING -> isBlank(retryLabel) ? "重试中…" : "重试中（" + retryLabel + "）";
        };

        List<String> extras = new ArrayList<>();
        if (compacting) {
            extras.add("压缩上下文…");
        }
        if (quotaWaitDeadline != null) {
            long remainMillis = quotaWaitDeadline - nowMillis;
            if (remainMillis > 0) {
                extras.add("配额等待 " + Math.max(1, remainMillis / 1000) + "s");
            }
        }
        if (backgroundRunning > 0) {
            extras.add(backgroundRunning + " 个后台任务");
        }
        return extras.isEmpty() ? base : base + " · " + String.join(" · ", extras);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
