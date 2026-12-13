package io.github.javaside.springai.codetui.desktop.trace;

import io.github.javaside.springai.codetui.agent.storage.CodeTuiHome;
import io.github.javaside.springai.codetui.agent.trace.TraceEvent;
import io.github.javaside.springai.codetui.agent.trace.TraceStage;
import io.github.javaside.springai.codetui.agent.trace.TurnTrace;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 追踪存档：JSONL 往返、回合排序、坏行隔离、写失败不外抛。
 *
 * <p>坏行隔离是这里的红线：追踪文件是旁挂数据，一行写坏（版本升级、磁盘截断）
 * 不能让整份历史读不出来——那会让面板显示「没有追踪」，用户以为功能没生效。
 */
class TraceStoreTest {

    @Test
    @DisplayName("保存后读回：字段与顺序完整，引号/反斜杠/换行不破坏 JSONL")
    void saveThenLoadRoundTrip() {
        TraceEvent tricky = TraceEvent.span(TraceStage.TOOL, "TracingAgentListener#onToolFinished",
                "引号\"与反斜杠\\与换行\n结束", "in\tput", "out\rput", 1_000L, 12_000_000L, TraceEvent.FAIL);
        TraceEvent simple = TraceEvent.point(TraceStage.INPUT, "TracingAgentListener#onUserMessage",
                "用户输入", "你好", "");

        TraceStore.save("s1", new TurnTrace(1L, List.of(simple, tricky)));

        List<TurnTrace> loaded = TraceStore.load("s1");
        assertEquals(1, loaded.size());
        TurnTrace trace = loaded.get(0);
        assertEquals(1L, trace.turnId());
        assertEquals(2, trace.events().size(), "行数必须与事件数一致：" + trace.events());

        TraceEvent restored = trace.events().get(1);
        assertEquals(TraceStage.TOOL, restored.stage());
        assertEquals("引号\"与反斜杠\\与换行\n结束", restored.summary(), "转义必须能往返");
        assertEquals("in\tput", restored.input());
        assertEquals("out\rput", restored.output());
        assertEquals(1_000L, restored.startMillis());
        assertEquals(12_000_000L, restored.durationNanos());
        assertTrue(restored.failed(), "状态也要能往返");
    }

    @Test
    @DisplayName("按 turnId 数值升序读回，不是文件名字典序")
    void loadSortsByTurnId() {
        TraceStore.save("s1", new TurnTrace(10L, List.of(event("十"))));
        TraceStore.save("s1", new TurnTrace(2L, List.of(event("二"))));

        assertEquals(List.of(2L, 10L),
                TraceStore.load("s1").stream().map(TurnTrace::turnId).toList(),
                "字典序会把 10 排在 2 前面");
    }

    @Test
    @DisplayName("坏行跳过，好行照读（一行坏掉不能拖垮整份历史）")
    void badLinesAreSkipped() throws IOException {
        Path dir = CodeTuiHome.desktop().resolve("trace").resolve("s1");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("1.jsonl"), """
                {"seq":1,"stage":"INPUT","classMethod":"a#b","summary":"好的","input":"","output":"","startMillis":1,"durationNanos":0,"status":"ok"}
                这一行不是 JSON
                {"seq":2,"stage":"NOT_A_STAGE","classMethod":"a#b","summary":"坏阶段","input":"","output":"","startMillis":2,"durationNanos":0,"status":"ok"}
                """, StandardCharsets.UTF_8);

        List<TurnTrace> loaded = TraceStore.load("s1");

        assertEquals(1, loaded.size());
        assertEquals(1, loaded.get(0).events().size(), "只保留能解析的那一行：" + loaded.get(0).events());
        assertEquals("好的", loaded.get(0).events().get(0).summary());
    }

    @Test
    @DisplayName("空回合不落盘（打开面板时不该出现一堆空回合）")
    void emptyTraceIsNotPersisted() {
        TraceStore.save("s1", TurnTrace.empty());

        assertTrue(TraceStore.load("s1").isEmpty());
    }

    @Test
    @DisplayName("写盘失败只记日志，绝不抛给调用方")
    void saveFailureIsSwallowed() {
        assertDoesNotThrow(() -> TraceStore.save("bad\u0000id", new TurnTrace(1L, List.of(event("x")))),
                "追踪失败不能影响对话，连异常都不该冒出来");
    }

    @Test
    @DisplayName("没有存档时读回空列表，不抛")
    void loadMissingSessionReturnsEmpty() {
        assertTrue(TraceStore.load("never-existed").isEmpty());
    }

    private static TraceEvent event(String summary) {
        return TraceEvent.point(TraceStage.INPUT, "a#b", summary, "", "");
    }
}
