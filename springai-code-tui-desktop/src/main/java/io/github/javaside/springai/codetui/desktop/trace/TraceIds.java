package io.github.javaside.springai.codetui.desktop.trace;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 追踪回合的稳定 ID：跨重启唯一、单调递增，用作追踪存档文件名。
 *
 * <p><b>为什么不用进程内 turnId</b>：turnId 是 {@code CodingAgent} 的进程内计数器，
 * JVM 重启归零，新回合会写出与旧文件同名的 {@code 1.jsonl} 直接覆盖历史追踪。
 *
 * <p><b>为什么不用 UUID</b>：存档键与气泡 {@code data-turn-id} 都是 {@code long}，
 * 换 String 要改 {@code TraceStore}、{@code TraceToggle} 与渲染器整条链路；时间戳编码已够唯一。
 *
 * <p><b>编码</b>：{@code 毫秒 * 1000 + 进程内序号 % 1000}。毫秒基数只增不减（除非系统时钟回拨），
 * 保证重启后新号大于旧号；后缀保证同一毫秒内的多个回合不撞。long 足够装下（毫秒 * 1000 远未溢出）。
 */
public final class TraceIds {

    private static final AtomicLong SEQ = new AtomicLong();

    private TraceIds() {
    }

    /** 取下一个追踪 ID（生产路径；时钟用 {@link System#currentTimeMillis()}）。 */
    public static long next() {
        return next(System.currentTimeMillis());
    }

    /**
     * 这个号是不是本类生成的（时间戳编码），而非早期版本按进程内 turnId 取的小号。
     *
     * <p>用得着是因为两代命名方案的号会撞：早期存档叫 {@code 1.jsonl}、{@code 2.jsonl}，
     * 本进程的新回合 turnId 也从 1 开始，回放配对时若不区分，新气泡会指到旧文件上。
     * 下界取 2001 年的毫秒数 ×1000——任何真实的「毫秒 ×1000」都不可能低于它，两代号段不重叠。
     */
    public static boolean isTraceId(long id) {
        return id >= 1_000_000_000_000L;
    }

    /** 包内可测的重载：注入时间基准，验证「重启后更大」「同毫秒不撞」。 */
    static long next(long nowMillis) {
        long suffix = Math.floorMod(SEQ.getAndIncrement(), 1000L);
        return nowMillis * 1000L + suffix;
    }
}
