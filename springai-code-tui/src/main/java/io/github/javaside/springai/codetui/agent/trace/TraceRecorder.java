package io.github.javaside.springai.codetui.agent.trace;

import java.util.ArrayList;
import java.util.List;

/**
 * 回合级追踪记录器：接住各处打点，按写入顺序编号，回合结束由 UI 取走快照。
 *
 * <p><b>线程安全</b>：模型增量在 reactor 线程写、工具与回合事件在 agent 线程写，
 * 所以全部方法 {@code synchronized}；快照返回不可变列表，UI 渲染期间不会被后台改动。
 *
 * <p><b>上限</b>：单回合最多 {@value #DEFAULT_LIMIT} 条。超了就丢弃后续事件并补一条
 * {@link TraceStage#NOTE} 提示——静默少数据比没有追踪更误导人。
 *
 * <p><b>追踪失败不能影响对话</b>：这里只做内存追加，不做 IO、不抛异常。
 */
public final class TraceRecorder {

    public static final int DEFAULT_LIMIT = 2000;

    private final int limit;
    private final List<TraceEvent> events = new ArrayList<>();
    private long turnId = -1L;
    private long seq;
    private boolean truncated;

    public TraceRecorder() {
        this(DEFAULT_LIMIT);
    }

    public TraceRecorder(int limit) {
        this.limit = Math.max(1, limit);
    }

    /** 新回合：清空上一回合的事件，序号重新从 1 开始。 */
    public synchronized void startTurn(long turnId) {
        this.turnId = turnId;
        events.clear();
        seq = 0L;
        truncated = false;
    }

    /** 记一条事件；序号由记录器统一分配，调用方传进来的 seq 会被忽略。 */
    public synchronized void add(TraceEvent event) {
        if (event == null) {
            return;
        }
        if (events.size() >= limit) {
            if (!truncated) {
                truncated = true;
                events.add(new TraceEvent(++seq, TraceStage.NOTE, "TraceRecorder#add",
                        "事件过多，本回合后续 " + "事件已截断（上限 " + limit + " 条）",
                        "", "", System.currentTimeMillis(), 0L, TraceEvent.FAIL));
            }
            return;
        }
        events.add(event.withSeq(++seq));
    }

    /** 当前回合的快照（不可变）。 */
    public synchronized TurnTrace snapshot() {
        return new TurnTrace(turnId, events);
    }

    public synchronized long turnId() {
        return turnId;
    }
}
