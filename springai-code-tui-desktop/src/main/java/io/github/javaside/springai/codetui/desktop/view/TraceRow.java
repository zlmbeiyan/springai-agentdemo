package io.github.javaside.springai.codetui.desktop.view;

import io.github.javaside.springai.codetui.agent.trace.TraceEvent;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * 把一条追踪事件格式化成时间线上的一行：{@code 10:23:41.203 · 模型请求 · 312 ms · 类#方法}。
 *
 * <p>纯函数，便于脱离 JavaFX 单测。瞬时事件（{@code durationNanos == 0}）显示 {@code —}
 * 而不是 {@code 0 ms}——后者会让初学者以为「这一步没花时间」，而它本来就没有跨度。
 */
public final class TraceRow {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

    public static String format(TraceEvent event) {
        return format(event, ZoneId.systemDefault());
    }

    /** 指定时区的重载：测试用它固定断言，不受跑测试的机器时区影响。 */
    public static String format(TraceEvent event, ZoneId zone) {
        String time = TIME.format(Instant.ofEpochMilli(event.startMillis()).atZone(zone));
        String stage = event.stage().label() + (event.failed() ? " ✗" : "");
        String duration = event.durationNanos() == 0L ? "—" : event.durationMillis() + " ms";
        return time + " · " + stage + " · " + duration + " · " + event.classMethod();
    }

    private TraceRow() {
    }
}
