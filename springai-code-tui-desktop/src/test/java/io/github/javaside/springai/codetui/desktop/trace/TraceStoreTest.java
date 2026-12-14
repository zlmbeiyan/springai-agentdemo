package io.github.javaside.springai.codetui.desktop.trace;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.javaside.springai.codetui.agent.storage.CodeTuiHome;
import io.github.javaside.springai.codetui.agent.trace.TraceEvent;
import io.github.javaside.springai.codetui.agent.trace.TraceStage;
import io.github.javaside.springai.codetui.agent.trace.TurnTrace;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 追踪存档：JSONL 往返、回合排序、坏行隔离、写失败不外抛、旧档迁移。
 *
 * <p>坏行隔离是这里的红线：追踪文件是旁挂数据，一行写坏（版本升级、磁盘截断）
 * 不能让整份历史读不出来——那会让面板显示「没有追踪」，用户以为功能没生效。
 *
 * <p>文件名一律是 traceId（{@link TraceIds} 生成的十几位时间戳编码）；早期版本按进程内
 * turnId 命名的 {@code 1.jsonl} 会在读取时迁移，见 {@link TraceStore#load(String)}。
 */
class TraceStoreTest {

    @Test
    @DisplayName("保存后读回：字段与顺序完整，引号/反斜杠/换行不破坏 JSONL")
    void saveThenLoadRoundTrip() {
        long id = 1_700_000_000_001L;
        TraceEvent tricky = TraceEvent.span(TraceStage.TOOL, "TracingAgentListener#onToolFinished",
                "引号\"与反斜杠\\与换行\n结束", "in\tput", "out\rput", 1_000L, 12_000_000L, TraceEvent.FAIL);
        TraceEvent simple = TraceEvent.point(TraceStage.INPUT, "TracingAgentListener#onUserMessage",
                "用户输入", "你好", "");

        TraceStore.save("s1", new TurnTrace(1L, List.of(simple, tricky)), id);

        List<TurnTrace> loaded = TraceStore.load("s1");
        assertEquals(1, loaded.size());
        TurnTrace trace = loaded.get(0);
        assertEquals(id, trace.turnId(), "读回来的回合号就是文件名里的 traceId");
        assertEquals(2, trace.events().size(), "行数必须与事件数一致：" + trace.events());

        TraceEvent restored = trace.events().get(1);
        assertEquals(TraceStage.TOOL, restored.stage());
        assertEquals("引号\"与反斜杠\\与换行\n结束", restored.summary(), "转义必须能往返");
        assertEquals("in\tput", restored.input());
        assertEquals("out\rput", restored.output());
        assertEquals(1_000L, restored.startMillis());
        assertEquals(12_000_000L, restored.durationNanos());
        assertTrue(restored.failed(), "状态也要能往返");
        assertEquals("你好", TraceStore.userText(trace), "配对要用的用户原话取自 INPUT 事件");
    }

    @Test
    @DisplayName("按 turnId 数值升序读回，不是文件名字典序")
    void loadSortsByTurnId() {
        TraceStore.save("s1", new TurnTrace(1L, List.of(event("十"))), 1_700_000_000_010L);
        TraceStore.save("s1", new TurnTrace(2L, List.of(event("二"))), 1_700_000_000_002L);

        assertEquals(List.of(1_700_000_000_002L, 1_700_000_000_010L),
                TraceStore.load("s1").stream().map(TurnTrace::turnId).toList(),
                "字典序会把 10 排在 2 前面");
    }

    @Test
    @DisplayName("坏行跳过，好行照读（一行坏掉不能拖垮整份历史）")
    void badLinesAreSkipped() throws IOException {
        Path dir = CodeTuiHome.desktop().resolve("trace").resolve("s1");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("1700000000003.jsonl"), """
                {"seq":1,"stage":"INPUT","classMethod":"a#b","summary":"好的","input":"","output":"","startMillis":1,"durationNanos":0,"status":"ok"}
                这一行不是 JSON
                {"seq":2,"stage":"NOT_A_STAGE","classMethod":"a#b","summary":"坏阶段","input":"","output":"","startMillis":2,"durationNanos":0,"status":"ok"}
                """, StandardCharsets.UTF_8);

        List<TurnTrace> loaded = TraceStore.load("s1");
        TurnTrace trace = loaded.stream().filter(t -> t.turnId() == 1_700_000_000_003L).findFirst().orElseThrow();

        assertEquals(1, trace.events().size(), "只保留能解析的那一行：" + trace.events());
        assertEquals("好的", trace.events().get(0).summary());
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
        assertDoesNotThrow(() -> TraceStore.save("bad\u0000id", new TurnTrace(1L, List.of(event("x"))),
                        1_700_000_000_009L),
                "追踪失败不能影响对话，连异常都不该冒出来");
    }

    @Test
    @DisplayName("没有存档时读回空列表，不抛")
    void loadMissingSessionReturnsEmpty() {
        assertTrue(TraceStore.load("never-existed").isEmpty());
    }

    @Test
    @DisplayName("超长字段读回不炸栈：回归 StackOverflowError")
    void parsesLongFieldWithoutStackOverflow() {
        // 真实存档里 input/output 允许到 32K。旧实现用正则
        // "(?:\"((?:[^\"\\\\]|\\\\.)*)\")" 解析，长串上回溯是指数级、且 Java 正则回溯吃调用栈，
        // 于是一次 load 就抛 StackOverflowError —— 表现是「切会话后历史一片空白」。
        StringBuilder big = new StringBuilder(30_000);
        for (int i = 0; i < 3_000; i++) {
            big.append("引号\"与反斜杠\\与中文");
        }
        String payload = big.toString();
        TraceEvent event = new TraceEvent(1, TraceStage.TOOL, "a#b", "s", payload, "", 1L, 0L, TraceEvent.OK);

        TraceStore.save("s-long", new TurnTrace(1L, List.of(event)), 1_700_000_000_100L);

        List<TurnTrace> loaded = TraceStore.load("s-long");
        assertEquals(1, loaded.size(), "长字段不能让整份存档读不出来");
        assertEquals(payload, loaded.get(0).events().get(0).input(), "转义往返必须完整");
    }

    @Test
    @DisplayName("loadLatest 只取 turnId 最大的回合（点追踪按钮只看当前这一轮）")
    void loadLatestReturnsHighestTurnId() {
        String session = "s-latest";
        TraceStore.save(session, new TurnTrace(2L, List.of(event("二"))), 1_700_000_000_002L);
        TraceStore.save(session, new TurnTrace(10L, List.of(event("十"))), 1_700_000_000_010L);

        var latest = TraceStore.loadLatest(session).orElseThrow();

        assertEquals(1_700_000_000_010L, latest.turnId(), "数值最大才是最新，字典序会把 2 当最新");
        assertEquals("十", latest.events().get(0).summary());
    }

    @Test
    @DisplayName("save 用显式 traceId 命名：跨重启不复用旧号即不覆盖")
    void saveUsesExplicitTraceId() {
        String session = "s-trace-id";
        TraceStore.save(session, new TurnTrace(1L, List.of(event("旧"))), 1_700_000_005_000L);
        TraceStore.save(session, new TurnTrace(2L, List.of(event("新"))), 1_700_000_009_000L);

        var first = TraceStore.loadTurn(session, 1_700_000_005_000L).orElseThrow();
        var second = TraceStore.loadTurn(session, 1_700_000_009_000L).orElseThrow();
        assertEquals("旧", first.events().get(0).summary(), "旧回合按 traceId 读回");
        assertEquals("新", second.events().get(0).summary(), "新回合按 traceId 读回");
        assertTrue(TraceStore.loadTurn(session, 1L).isEmpty(), "不再用内部 turnId 命名");
    }

    @Test
    @DisplayName("loadTurn 只读指定回合：命中/不存在/坏行不影响其它回合")
    void loadTurnReadsOnlyRequestedTurn() {
        String session = "s-turn";
        TraceStore.save(session, new TurnTrace(3L, List.of(event("三"))), 1_700_000_000_003L);
        TraceStore.save(session, new TurnTrace(7L, List.of(event("七"))), 1_700_000_000_007L);

        var found = TraceStore.loadTurn(session, 1_700_000_000_007L).orElseThrow();
        assertEquals(1_700_000_000_007L, found.turnId());
        assertEquals("七", found.events().get(0).summary());
        assertTrue(TraceStore.loadTurn(session, 99L).isEmpty(), "不存在的回合返回 empty");
    }

    @Test
    @DisplayName("没有存档时 loadLatest 返回 empty，不抛")
    void loadLatestMissingReturnsEmpty() {
        assertTrue(TraceStore.loadLatest("never-existed-latest").isEmpty());
        TraceStore.save("s-latest-empty", TurnTrace.empty());
        assertTrue(TraceStore.loadLatest("s-latest-empty").isEmpty(), "空回合不落盘，也不该被当最新");
    }

    @Test
    @DisplayName("早期按 turnId 命名的存档迁移成 traceId：内容不变、旧名消失")
    void legacyFilesAreMigratedToTraceIds() {
        String session = "s-legacy-migrate-" + UUID.randomUUID();
        // 老版本用 trace.turnId() 命名，写出来就是 1.jsonl
        TraceStore.save(session, new TurnTrace(1L, List.of(TraceEvent.point(TraceStage.INPUT,
                "TracingAgentListener#onUserMessage", "用户输入", "介绍下自己", ""))));

        List<TurnTrace> loaded = TraceStore.load(session);

        assertEquals(1, loaded.size());
        long id = loaded.get(0).turnId();
        Path dir = CodeTuiHome.desktop().resolve("trace").resolve(session);
        assertTrue(TraceIds.isTraceId(id), "迁移后必须是 traceId 号，否则又会和本回合的 turnId 撞");
        assertTrue(Files.exists(dir.resolve(id + ".jsonl")), "新名字下应该有文件");
        assertFalse(Files.exists(dir.resolve("1.jsonl")), "旧名要删掉，否则下次读取还会再迁一遍");
        assertEquals("介绍下自己", TraceStore.userText(loaded.get(0)), "事件内容原样保留");
    }

    @Test
    @DisplayName("迁不出 traceId 的老档不展示：键会与本回合 turnId 撞号（并如实 WARN）")
    void legacyFileWithoutTimestampIsHidden() throws IOException {
        String session = "s-legacy-broken-" + UUID.randomUUID();
        Path dir = CodeTuiHome.desktop().resolve("trace").resolve(session);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("1.jsonl"), """
                {"seq":1,"stage":"INPUT","classMethod":"a#b","summary":"用户输入","input":"你好","output":"","startMillis":0,"durationNanos":0,"status":"ok"}
                """, StandardCharsets.UTF_8);

        Logger logger = (Logger) LoggerFactory.getLogger(TraceStore.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertTrue(TraceStore.load(session).isEmpty(), "没有时间戳就迁不出 traceId，宁可不显示");
            assertTrue(Files.exists(dir.resolve("1.jsonl")), "不能删用户数据");

            assertEquals(1, appender.list.size(), "这种情况必须留一条日志，别静默吞掉：" + appender.list);
            assertTrue(appender.list.get(0).getFormattedMessage().contains("跳过迁移"),
                    "日志要说清是「跳过迁移」：" + appender.list.get(0).getFormattedMessage());
        } finally {
            logger.detachAppender(appender);
        }
    }

    private static TraceEvent event(String summary) {
        return TraceEvent.point(TraceStage.INPUT, "a#b", summary, "", "");
    }
}
