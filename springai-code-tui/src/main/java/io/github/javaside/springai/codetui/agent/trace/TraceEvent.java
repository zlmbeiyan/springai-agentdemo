package io.github.javaside.springai.codetui.agent.trace;

/**
 * 时间线上的一步。
 *
 * @param seq         回合内序号（从 1 开始，按发生顺序递增）
 * @param stage       阶段（中文标签见 {@link TraceStage}）
 * @param classMethod {@code 类#方法}——「程序内部到底调了谁」的答案
 * @param summary     给初学者看的一句话（已截断到摘要档）
 * @param input       入参内容（已截断到详情档，见 {@link TraceText}）
 * @param output      输出内容（已截断到详情档）
 * @param startMillis 墙钟起点（用于显示与排序；毫秒足够，纳秒只用来算跨度）
 * @param durationNanos 真实跨度（{@code System.nanoTime} 差值），瞬时事件为 0
 * @param status      {@link #OK} / {@link #FAIL} / {@link #RUNNING}
 */
public record TraceEvent(long seq, TraceStage stage, String classMethod, String summary,
                         String input, String output, long startMillis, long durationNanos,
                         String status) {

    public static final String OK = "ok";
    public static final String FAIL = "fail";
    public static final String RUNNING = "running";

    /** 瞬时事件（没有跨度）：此刻发生了一件事。 */
    public static TraceEvent instant(TraceStage stage, String classMethod, String summary) {
        return new TraceEvent(0, stage, classMethod, summary, "", "", System.currentTimeMillis(),
                0L, OK);
    }

    /** 带跨度的事件：开始时刻 + 用时。 */
    public static TraceEvent span(TraceStage stage, String classMethod, String summary,
                                  String input, String output, long startMillis, long durationNanos,
                                  String status) {
        return new TraceEvent(0, stage, classMethod, TraceText.truncate(summary),
                TraceText.truncateDetail(input), TraceText.truncateDetail(output), startMillis, durationNanos,
                status == null ? OK : status);
    }

    /**
     * 瞬时事件，但带入参/输出摘要。
     *
     * <p>{@link #instant} 把入参写死成空串，只够记「发生了一件事」；用户原话、审批目标
     * 这类内容必须跟着事件走，否则时间线上只剩阶段名，看不出这一步到底在等什么。
     */
    public static TraceEvent point(TraceStage stage, String classMethod, String summary,
                                   String input, String output) {
        return point(stage, classMethod, summary, input, output, OK);
    }

    public static TraceEvent point(TraceStage stage, String classMethod, String summary,
                                   String input, String output, String status) {
        return new TraceEvent(0, stage, classMethod, TraceText.truncate(summary),
                TraceText.truncateDetail(input), TraceText.truncateDetail(output), System.currentTimeMillis(),
                0L, status == null ? OK : status);
    }

    /** 同一事件换一个序号（记录器统一编号）。 */
    TraceEvent withSeq(long newSeq) {
        return new TraceEvent(newSeq, stage, classMethod, summary, input, output, startMillis,
                durationNanos, status);
    }

    public long durationMillis() {
        return durationNanos / 1_000_000L;
    }

    /** 结束时刻（墙钟毫秒），用于算回合总跨度。 */
    public long endMillis() {
        return startMillis + durationMillis();
    }

    public boolean failed() {
        return FAIL.equals(status);
    }
}
