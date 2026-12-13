package io.github.javaside.springai.codetui.desktop.view;

import io.github.javaside.springai.codetui.agent.trace.TraceEvent;
import io.github.javaside.springai.codetui.agent.trace.TraceStage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 追踪卡片的一行文字：时间 · 阶段 · 耗时 · 类#方法。
 *
 * <p>固定时区断言，不依赖跑测试的机器在哪个时区。
 */
class TraceRowTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static final long AT_10_23_41_203 = LocalDateTime.of(2026, 12, 14, 10, 23, 41, 203_000_000)
            .atZone(ZONE).toInstant().toEpochMilli();

    @Test
    @DisplayName("带跨度的事件：时间 · 阶段 · 耗时 · 类#方法")
    void formatsSpan() {
        TraceEvent event = new TraceEvent(3, TraceStage.MODEL_REQUEST, "TracingChatModel#stream",
                "deepseek-flash · 12 条消息", "", "", AT_10_23_41_203, 312_000_000L, TraceEvent.OK);

        assertEquals("10:23:41.203 · 模型请求 · 312 ms · TracingChatModel#stream",
                TraceRow.format(event, ZONE));
    }

    @Test
    @DisplayName("瞬时事件耗时显示 —，不写成 0 ms")
    void formatsInstant() {
        TraceEvent event = new TraceEvent(1, TraceStage.INPUT, "TracingAgentListener#onUserMessage",
                "用户输入", "你好", "", AT_10_23_41_203, 0L, TraceEvent.OK);

        String line = TraceRow.format(event, ZONE);

        assertEquals("10:23:41.203 · 输入 · — · TracingAgentListener#onUserMessage", line,
                "0 ms 会让初学者以为「这一步没花时间」，而它本来就没有跨度");
    }

    @Test
    @DisplayName("失败事件带 ✗ 标记，一眼能看出哪步挂了")
    void marksFailure() {
        TraceEvent event = new TraceEvent(2, TraceStage.TOOL, "TracingAgentListener#onToolFinished",
                "工具 Bash 失败", "", "exit 1", AT_10_23_41_203, 1_500_000_000L, TraceEvent.FAIL);

        String line = TraceRow.format(event, ZONE);

        assertTrue(line.contains("✗"), "失败必须有可见标记：" + line);
        assertTrue(line.contains("1500 ms"), "耗时照常显示：" + line);
    }

    @Test
    @DisplayName("毫秒向下取整，不四舍五入成下一秒")
    void durationTruncates() {
        TraceEvent event = new TraceEvent(1, TraceStage.TOOL, "a#b", "x", "", "",
                AT_10_23_41_203, 999_999_999L, TraceEvent.OK);

        String line = TraceRow.format(event, ZONE);

        assertTrue(line.contains("999 ms"), "999_999_999ns 是 999.99ms，不能进位成 1000：" + line);
    }
}
