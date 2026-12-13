package io.github.javaside.springai.codetui.agent.trace;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 追踪记录器：序号、快照隔离、事件上限、回合跨度。
 *
 * <p>记录器同时被 reactor 线程（模型增量）与 agent 线程（工具回调）写入，
 * 这里用「两个线程各写 500 条」把线程安全与序号唯一性一起钉住。
 */
class TraceRecorderTest {

    @Test
    @DisplayName("同一回合内按写入顺序编号，快照拿到的是不可变副本")
    void snapshotKeepsOrderAndIsImmutable() {
        TraceRecorder recorder = new TraceRecorder(100);
        recorder.startTurn(7L);

        // 时间戳写死：这条用例要断言「跨度 = 首尾墙钟差」，用真实 now 会让断言随执行时刻漂移
        recorder.add(new TraceEvent(0, TraceStage.INPUT, "TracingAgentListener#onUserMessage",
                "你好", "你好", "", 1_000L, 0L, TraceEvent.OK));
        recorder.add(TraceEvent.span(TraceStage.MODEL_REQUEST, "TracingChatModel#stream",
                "deepseek-flash · 12 条消息", "12 条消息", "3 段增量", 1_000L, 250_000_000L, "ok"));

        TurnTrace trace = recorder.snapshot();

        assertEquals(7L, trace.turnId());
        assertEquals(2, trace.events().size());
        assertEquals(1L, trace.events().get(0).seq());
        assertEquals(TraceStage.INPUT, trace.events().get(0).stage());
        assertEquals(2L, trace.events().get(1).seq());
        assertEquals(250L, trace.totalMillis(), "回合跨度按首尾墙钟算，不是把各段耗时相加");
        assertThrows(UnsupportedOperationException.class, () -> trace.events().clear(),
                "快照必须是不可变列表，面板渲染时不能被后台追加改掉");
    }

    @Test
    @DisplayName("超过上限后丢弃后续事件，并留一条截断提示（不能静默少数据）")
    void dropsEventsBeyondLimit() {
        TraceRecorder recorder = new TraceRecorder(3);
        recorder.startTurn(1L);
        for (int i = 0; i < 10; i++) {
            recorder.add(TraceEvent.instant(TraceStage.TOOL, "Tool#" + i, "第 " + i + " 次"));
        }

        TurnTrace trace = recorder.snapshot();

        assertEquals(4, trace.events().size(), "3 条上限 + 1 条截断提示");
        assertTrue(trace.events().get(3).summary().contains("截断"),
                "最后一条要说明被截断：" + trace.events().get(3).summary());
    }

    @Test
    @DisplayName("新回合清空上一回合的事件与序号")
    void startTurnResets() {
        TraceRecorder recorder = new TraceRecorder(100);
        recorder.startTurn(1L);
        recorder.add(TraceEvent.instant(TraceStage.INPUT, "a#b", "旧回合"));

        recorder.startTurn(2L);
        recorder.add(TraceEvent.instant(TraceStage.INPUT, "a#b", "新回合"));

        TurnTrace trace = recorder.snapshot();
        assertEquals(2L, trace.turnId());
        assertEquals(1, trace.events().size());
        assertEquals(1L, trace.events().get(0).seq(), "序号按回合重新从 1 开始");
    }

    @Test
    @DisplayName("并发写入不丢事件、序号不重复")
    void concurrentWritesAreSafe() throws Exception {
        TraceRecorder recorder = new TraceRecorder(2000);
        recorder.startTurn(1L);
        Runnable writer = () -> {
            for (int i = 0; i < 500; i++) {
                recorder.add(TraceEvent.instant(TraceStage.TOOL, "Tool#x", "并发"));
            }
        };
        Thread a = new Thread(writer);
        Thread b = new Thread(writer);
        a.start();
        b.start();
        a.join();
        b.join();

        TurnTrace trace = recorder.snapshot();
        assertEquals(1000, trace.events().size());
        assertEquals(1000, trace.events().stream().map(TraceEvent::seq).distinct().count(),
                "序号必须唯一，否则时间线排序会乱");
    }

    @Test
    @DisplayName("按阶段计数：面板顶部的「模型 2 次 / 工具 3 次」靠它")
    void countsByStage() {
        TraceRecorder recorder = new TraceRecorder(100);
        recorder.startTurn(1L);
        recorder.add(TraceEvent.instant(TraceStage.MODEL_REQUEST, "a#b", "1"));
        recorder.add(TraceEvent.instant(TraceStage.MODEL_REQUEST, "a#b", "2"));
        recorder.add(TraceEvent.instant(TraceStage.TOOL, "a#b", "3"));

        TurnTrace trace = recorder.snapshot();
        assertEquals(2, trace.count(TraceStage.MODEL_REQUEST));
        assertEquals(1, trace.count(TraceStage.TOOL));
        assertEquals(0, trace.count(TraceStage.ERROR));
    }
}
