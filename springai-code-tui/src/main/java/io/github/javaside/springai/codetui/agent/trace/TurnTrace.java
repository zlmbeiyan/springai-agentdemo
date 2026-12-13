package io.github.javaside.springai.codetui.agent.trace;

import java.util.List;

/**
 * 一个回合的完整链路（不可变快照）。
 *
 * @param turnId 回合号；还没开始过回合时为 -1
 * @param events 按发生顺序排列的事件
 */
public record TurnTrace(long turnId, List<TraceEvent> events) {

    public TurnTrace {
        events = List.copyOf(events);   // 快照必须冻结：面板渲染期间后台还会继续追加
    }

    public boolean isEmpty() {
        return events.isEmpty();
    }

    /**
     * 回合墙钟跨度：首条事件的开始 → 末条事件的结束。
     *
     * <p>不是把各段耗时相加——模型请求里套着思考、工具前还要等审批，累加会算出比真实耗时
     * 大好几倍的数字，对初学者是误导。
     */
    public long totalMillis() {
        if (events.isEmpty()) {
            return 0L;
        }
        long start = Long.MAX_VALUE;
        long end = Long.MIN_VALUE;
        for (TraceEvent event : events) {
            start = Math.min(start, event.startMillis());
            end = Math.max(end, event.endMillis());
        }
        return Math.max(0L, end - start);
    }

    public int count(TraceStage stage) {
        int n = 0;
        for (TraceEvent event : events) {
            if (event.stage() == stage) {
                n++;
            }
        }
        return n;
    }

    public static TurnTrace empty() {
        return new TurnTrace(-1L, List.of());
    }
}
