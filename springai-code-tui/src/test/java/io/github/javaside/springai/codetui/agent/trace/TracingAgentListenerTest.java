package io.github.javaside.springai.codetui.agent.trace;

import io.github.javaside.springai.codetui.agent.seam.AskRequest;
import io.github.javaside.springai.codetui.agent.seam.OptionSpec;
import io.github.javaside.springai.codetui.agent.seam.PermissionRequest;
import io.github.javaside.springai.codetui.agent.seam.PlanRequest;
import io.github.javaside.springai.codetui.agent.seam.QuestionSpec;
import io.github.javaside.springai.codetui.agent.seam.StubListener;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 追踪监听器装饰器：一边转发、一边打点。
 *
 * <p>两条硬约束各有一组用例钉住：
 * <ul>
 *   <li><b>不得改变对话行为</b>——所有回调原样到达 delegate，审批回调更不得替用户应答；</li>
 *   <li><b>不得逐 token 落事件</b>——思考只在 flush 点聚合成一条。</li>
 * </ul>
 */
class TracingAgentListenerTest {

    @Test
    @DisplayName("所有回调都原样转发给 delegate（装饰器不改对话行为）")
    void forwardsEveryCallback() {
        Recorder delegate = new Recorder();
        TracingAgentListener listener = new TracingAgentListener(delegate, new TraceRecorder(100));

        listener.onTurnStarted(3L);
        listener.onUserMessage(3L, "你好");
        listener.onAssistantToken(3L, "嗨");
        listener.onReasoningToken(3L, "想");
        listener.onToolStarted(3L, "Read", "{}");
        listener.onToolFinished(3L, "Read", "ok", true);
        listener.onSubagentStarted(3L, "t1", "explore", "找代码");
        listener.onSubagentFinished(3L, "t1", "找到了");
        listener.onTodoUpdated(3L, List.of("- 一"));
        listener.onRetryScheduled(3L, 1, 3, 500L, "503");
        listener.onTurnComplete(3L);
        listener.onCompactionStarted("auto");
        listener.onCompactionFinished(12, 3400);
        listener.onCompactionFailed("摘要失败");

        assertEquals(List.of(
                "turnStarted:3",
                "userMessage:你好",
                "assistant:嗨",
                "reasoning:想",
                "toolStarted:Read",
                "toolFinished:Read:ok",
                "subagentStarted:explore",
                "subagentFinished:t1:找到了",
                "todo:1",
                "retry:1/3",
                "turnComplete:3",
                "compactionStarted:auto",
                "compactionFinished:12/3400",
                "compactionFailed:摘要失败"), delegate.calls,
                "漏转发或改参数都会让对话行为和追踪之前不一致");
    }

    @Test
    @DisplayName("带 taskId / modelLabel 的重载原样转发，不降级成无 taskId 版本")
    void taskScopedCallbacksAreNotDowngraded() {
        Recorder delegate = new Recorder();
        TracingAgentListener listener = new TracingAgentListener(delegate, new TraceRecorder(100));

        listener.onToolStarted(1L, "task-7", "Read", "{}");
        listener.onToolFinished(1L, "task-7", "Read", "ok", true);
        listener.onSubagentStarted(1L, "task-7", "explore", "找代码", "openai:gpt-5.6-sol");
        listener.onSubagentFinished(1L, "task-7", "找到了", true);
        listener.onTodoUpdated(1L, "task-7", List.of("- 一"));
        listener.onBackgroundTaskStarted("bg-1", "explore", "后台", "openai:gpt-5.6-sol");

        assertEquals(List.of(
                "toolStartedScoped:task-7:Read",
                "toolFinishedScoped:task-7:Read:ok",
                "subagentStartedScoped:task-7:openai:gpt-5.6-sol",
                "subagentFinishedScoped:task-7:true",
                "todoScoped:task-7:1",
                "bgStartedScoped:bg-1:openai:gpt-5.6-sol"), delegate.calls,
                "降级成无 taskId 版本会让 ConversationState 的覆写永远不被调用，"
                        + "子 agent 的工具与委派在 UI 上失去归属");
    }

    @Test
    @DisplayName("审批请求原样转发，且装饰器绝不替用户应答")
    void permissionRequestIsForwardedWithoutAnswering() {
        Recorder delegate = new Recorder();
        TracingAgentListener listener = new TracingAgentListener(delegate, new TraceRecorder(100));
        AtomicInteger answers = new AtomicInteger();
        PermissionRequest request = new PermissionRequest(1L, null, "Bash", "rm -rf build",
                "{\"command\":\"rm -rf build\"}", "删除命令", null,
                outcome -> answers.incrementAndGet());

        listener.onPermissionRequested(1L, request);

        assertSame(request, delegate.permission, "必须转发同一个请求对象，不能重新包一层");
        assertEquals(0, answers.get(),
                "装饰器一旦调用接口默认实现（DENY）就会把用户真实选择挤掉，工具线程拿到的是拒绝");
    }

    @Test
    @DisplayName("计划审批同样只转发、不应答")
    void planRequestIsForwardedWithoutAnswering() {
        Recorder delegate = new Recorder();
        TracingAgentListener listener = new TracingAgentListener(delegate, new TraceRecorder(100));
        AtomicInteger answers = new AtomicInteger();
        PlanRequest request = new PlanRequest(1L, "1. 改 A\n2. 改 B", (outcome, text) -> answers.incrementAndGet());

        listener.onPlanSubmitted(1L, request);

        assertSame(request, delegate.plan, "必须转发同一个请求对象");
        assertEquals(0, answers.get(), "默认实现会立刻 KEEP_PLANNING，一次性的应答口就被消费掉了");
    }

    @Test
    @DisplayName("问询请求同样只转发、不应答")
    void questionRequestIsForwardedWithoutAnswering() {
        Recorder delegate = new Recorder();
        TracingAgentListener listener = new TracingAgentListener(delegate, new TraceRecorder(100));
        AtomicInteger answers = new AtomicInteger();
        AskRequest request = new AskRequest(1L,
                List.of(new QuestionSpec("用哪个？", "框架",
                        List.of(new OptionSpec("A", "甲"), new OptionSpec("B", "乙")), false)),
                new io.github.javaside.springai.codetui.agent.seam.AskResponder() {
                    @Override public void answer(Map<String, String> answers1) { answers.incrementAndGet(); }
                    @Override public void cancel() { answers.incrementAndGet(); }
                });

        listener.onQuestionAsked(1L, request);

        assertSame(request, delegate.ask, "必须转发同一个请求对象");
        assertEquals(0, answers.get());
    }

    @Test
    @DisplayName("用户原话落一条 INPUT 事件，带原文摘要")
    void userMessageRecordsInputEvent() {
        TraceRecorder recorder = new TraceRecorder(100);
        TracingAgentListener listener = new TracingAgentListener(new Recorder(), recorder);

        listener.onTurnStarted(1L);
        listener.onUserMessage(1L, "介绍下自己");

        TurnTrace trace = recorder.snapshot();
        assertEquals(1, trace.events().size());
        TraceEvent event = trace.events().get(0);
        assertEquals(TraceStage.INPUT, event.stage());
        assertEquals("介绍下自己", event.input(), "初学者要看到自己那句话进了系统");
        assertTrue(event.classMethod().contains("onUserMessage"), "要标明采集点：" + event.classMethod());
    }

    @Test
    @DisplayName("工具只在结束时出一条 span，耗时来自真实 nanoTime")
    void toolSpanCarriesNameInputOutputAndDuration() throws Exception {
        TraceRecorder recorder = new TraceRecorder(100);
        TracingAgentListener listener = new TracingAgentListener(new Recorder(), recorder);

        listener.onTurnStarted(1L);
        listener.onToolStarted(1L, "Read", "{\"path\":\"pom.xml\"}");
        Thread.sleep(12L);
        listener.onToolFinished(1L, "Read", "1.2 KB", true);

        TurnTrace trace = recorder.snapshot();
        assertEquals(1, trace.events().size(), "开始只记时刻，结束时才出 span");
        TraceEvent event = trace.events().get(0);
        assertEquals(TraceStage.TOOL, event.stage());
        assertTrue(event.summary().contains("Read"), "摘要要带工具名：" + event.summary());
        assertEquals("{\"path\":\"pom.xml\"}", event.input());
        assertEquals("1.2 KB", event.output());
        assertTrue(event.durationMillis() >= 5,
                "耗时必须是真实测得的（睡 12ms 后至少 5ms），实际 " + event.durationMillis() + "ms");
    }

    @Test
    @DisplayName("工具失败时 span 状态是 fail")
    void failedToolSpanIsMarked() {
        TraceRecorder recorder = new TraceRecorder(100);
        TracingAgentListener listener = new TracingAgentListener(new Recorder(), recorder);

        listener.onTurnStarted(1L);
        listener.onToolStarted(1L, "Bash", "{\"command\":\"false\"}");
        listener.onToolFinished(1L, "Bash", "exit 1", false);

        TraceEvent event = recorder.snapshot().events().get(0);
        assertTrue(event.failed(), "失败要在时间线上看得见，状态：" + event.status());
    }

    @Test
    @DisplayName("思考逐 token 不落事件，flush 时聚合成一条并带字数")
    void reasoningTokensAggregateIntoOneEvent() {
        TraceRecorder recorder = new TraceRecorder(100);
        TracingAgentListener listener = new TracingAgentListener(new Recorder(), recorder);

        listener.onTurnStarted(1L);
        listener.onReasoningToken(1L, "先看看");
        listener.onReasoningToken(1L, "目录结构");
        listener.onAssistantToken(1L, "你好");
        listener.onAssistantToken(1L, "，我是");

        TurnTrace trace = recorder.snapshot();
        assertEquals(1, trace.events().size(), "正文逐 token 不落事件，思考只聚合一条，实际：" + trace.events());
        TraceEvent event = trace.events().get(0);
        assertEquals(TraceStage.REASONING, event.stage());
        assertTrue(event.summary().contains("7"), "3+4=7 个字，摘要要报字数：" + event.summary());
        assertEquals("先看看目录结构", event.output(), "思考正文也要记下来，面板展开能看");
    }

    @Test
    @DisplayName("超长思考截到 MAX_DETAIL 并写明只保留了前多少字符")
    void oversizedReasoningIsCappedWithNote() {
        TraceRecorder recorder = new TraceRecorder(100);
        TracingAgentListener listener = new TracingAgentListener(new Recorder(), recorder);
        String huge = "思".repeat(TraceText.MAX_DETAIL + 5000);

        listener.onTurnStarted(1L);
        listener.onReasoningToken(1L, huge);
        listener.onAssistantToken(1L, "答");

        TraceEvent event = recorder.snapshot().events().get(0);
        assertTrue(event.output().length() <= TraceText.MAX_DETAIL,
                "单字段不能超过上限，实际 " + event.output().length());
        assertTrue(event.output().contains("思考过长，只保留前"), "要说明这是节选：" + event.output().substring(Math.max(0, event.output().length() - 40)));
        assertTrue(event.output().startsWith("思思思"), "保留的是前段内容");
        assertTrue(event.summary().contains(String.valueOf(huge.length())),
                "摘要报的是真实总字数，不是截断后的：" + event.summary());
    }

    @Test
    @DisplayName("工具入参与输出超过 2048 字符时完整保留（详情档 32K）")
    void toolDetailsAreNotCutAt2048() {
        TraceRecorder recorder = new TraceRecorder(100);
        TracingAgentListener listener = new TracingAgentListener(new Recorder(), recorder);
        String body = "文件内容".repeat(1500);   // 6000 字符

        listener.onTurnStarted(1L);
        listener.onToolStarted(1L, "Read", "{\"path\":\"big.txt\"}");
        listener.onToolFinished(1L, "Read", body, true);

        TraceEvent event = recorder.snapshot().events().get(0);
        assertEquals(body, event.output(), "工具拿到了什么要能看全，不能停在 2048");
    }

    @Test
    @DisplayName("工具开始前先 flush 思考，保证时间线顺序正确")
    void toolStartFlushesPendingReasoning() {
        TraceRecorder recorder = new TraceRecorder(100);
        TracingAgentListener listener = new TracingAgentListener(new Recorder(), recorder);

        listener.onTurnStarted(1L);
        listener.onReasoningToken(1L, "我要读文件");
        listener.onToolStarted(1L, "Read", "{}");
        listener.onToolFinished(1L, "Read", "ok", true);

        TurnTrace trace = recorder.snapshot();
        assertEquals(TraceStage.REASONING, trace.events().get(0).stage(),
                "思考必须在工具之前：实际顺序 " + trace.events());
        assertEquals(TraceStage.TOOL, trace.events().get(1).stage());
    }

    @Test
    @DisplayName("新回合清空记录器")
    void turnStartedResetsRecorder() {
        TraceRecorder recorder = new TraceRecorder(100);
        TracingAgentListener listener = new TracingAgentListener(new Recorder(), recorder);

        listener.onTurnStarted(1L);
        listener.onUserMessage(1L, "旧回合");
        listener.onTurnStarted(2L);

        TurnTrace trace = recorder.snapshot();
        assertEquals(2L, trace.turnId());
        assertTrue(trace.events().isEmpty(), "上一回合的事件不能串到新回合：" + trace.events());
    }

    @Test
    @DisplayName("异常落一条 ERROR 事件，带原因")
    void errorRecordsErrorEvent() {
        TraceRecorder recorder = new TraceRecorder(100);
        TracingAgentListener listener = new TracingAgentListener(new Recorder(), recorder);

        listener.onTurnStarted(1L);
        listener.onError(1L, new IllegalStateException("模型超时"));

        TraceEvent event = recorder.snapshot().events().get(0);
        assertEquals(TraceStage.ERROR, event.stage());
        assertTrue(event.summary().contains("模型超时"), "要能看到失败原因：" + event.summary());
        assertTrue(event.failed());
    }

    @Test
    @DisplayName("压缩开始/完成出一条 COMPACT span，失败单出一条")
    void compactionRecordsSpanAndFailure() {
        TraceRecorder recorder = new TraceRecorder(100);
        TracingAgentListener listener = new TracingAgentListener(new Recorder(), recorder);

        listener.onCompactionStarted("auto");
        listener.onCompactionFinished(12, 3400);
        listener.onCompactionFailed("摘要服务 503");

        List<TraceEvent> events = recorder.snapshot().events();
        assertEquals(2, events.size(), "开始只记时刻，结束时出一条：" + events);
        assertEquals(TraceStage.COMPACT, events.get(0).stage());
        assertTrue(events.get(0).summary().contains("12"), "摘要要带移除条数：" + events.get(0).summary());
        assertEquals(TraceStage.COMPACT, events.get(1).stage());
        assertTrue(events.get(1).failed());
        assertTrue(events.get(1).summary().contains("503"));
    }

    @Test
    @DisplayName("回合结束落一条 RESPONSE，带总耗时")
    void turnCompleteRecordsResponseWithTotalDuration() throws Exception {
        TraceRecorder recorder = new TraceRecorder(100);
        TracingAgentListener listener = new TracingAgentListener(new Recorder(), recorder);

        listener.onTurnStarted(1L);
        listener.onUserMessage(1L, "你好");
        Thread.sleep(10L);
        listener.onTurnComplete(1L);

        List<TraceEvent> events = recorder.snapshot().events();
        assertEquals(TraceStage.RESPONSE, events.get(events.size() - 1).stage(),
                "收尾事件必须在最后：" + events);
        assertTrue(events.get(events.size() - 1).summary().contains("ms"),
                "初学者最关心这一回合花了多久：" + events.get(events.size() - 1).summary());
    }

    @Test
    @DisplayName("重试安排落一条 RETRY 事件")
    void retryRecordsEvent() {
        TraceRecorder recorder = new TraceRecorder(100);
        TracingAgentListener listener = new TracingAgentListener(new Recorder(), recorder);

        listener.onTurnStarted(1L);
        listener.onRetryScheduled(1L, 2, 3, 800L, "503 Service Unavailable");

        TraceEvent event = recorder.snapshot().events().get(0);
        assertEquals(TraceStage.RETRY, event.stage());
        assertTrue(event.summary().contains("2/3"), "要看出第几次重试：" + event.summary());
    }

    @Test
    @DisplayName("没有配对的 onToolFinished 时不出事件，也不能抛")
    void toolFinishedWithoutStartIsHarmless() {
        TraceRecorder recorder = new TraceRecorder(100);
        TracingAgentListener listener = new TracingAgentListener(new Recorder(), recorder);

        listener.onTurnStarted(1L);
        listener.onToolFinished(1L, "Read", "ok", true);

        assertTrue(recorder.snapshot().events().isEmpty(), "追踪不许因为缺配对就炸掉对话");
    }

    /** 记录收到的回调，验证装饰器转发。 */
    private static final class Recorder extends StubListener {
        private final List<String> calls = new ArrayList<>();
        private PermissionRequest permission;
        private PlanRequest plan;
        private AskRequest ask;

        @Override public void onTurnStarted(long turnId) { calls.add("turnStarted:" + turnId); }
        @Override public void onUserMessage(long turnId, String text) { calls.add("userMessage:" + text); }
        @Override public void onAssistantToken(long turnId, String token) { calls.add("assistant:" + token); }
        @Override public void onReasoningToken(long turnId, String token) { calls.add("reasoning:" + token); }
        @Override public void onToolStarted(long turnId, String toolName, String input) {
            calls.add("toolStarted:" + toolName);
        }
        @Override public void onToolFinished(long turnId, String toolName, String output, boolean ok) {
            calls.add("toolFinished:" + toolName + ":" + output);
        }
        @Override public void onSubagentStarted(long turnId, String taskId, String agentName, String description) {
            calls.add("subagentStarted:" + agentName);
        }
        @Override public void onSubagentFinished(long turnId, String taskId, String finalText) {
            calls.add("subagentFinished:" + taskId + ":" + finalText);
        }
        @Override public void onTodoUpdated(long turnId, List<String> todoLines) { calls.add("todo:" + todoLines.size()); }
        @Override public void onRetryScheduled(long turnId, int attempt, int maxAttempts, long backoffMs, String reason) {
            calls.add("retry:" + attempt + "/" + maxAttempts);
        }
        @Override public void onTurnComplete(long turnId) { calls.add("turnComplete:" + turnId); }
        @Override public void onCompactionStarted(String reason) { calls.add("compactionStarted:" + reason); }
        @Override public void onCompactionFinished(int eventsRemoved, int tokensSaved) {
            calls.add("compactionFinished:" + eventsRemoved + "/" + tokensSaved);
        }
        @Override public void onCompactionFailed(String message) { calls.add("compactionFailed:" + message); }
        @Override public void onPermissionRequested(long turnId, PermissionRequest request) { permission = request; }
        @Override public void onPlanSubmitted(long turnId, PlanRequest request) { plan = request; }
        @Override public void onQuestionAsked(long turnId, AskRequest request) { ask = request; }

        // 带 taskId / modelLabel 的重载：只有装饰器原样转发，这些覆写才会被调用
        @Override public void onToolStarted(long turnId, String taskId, String toolName, String input) {
            calls.add("toolStartedScoped:" + taskId + ":" + toolName);
        }
        @Override public void onToolFinished(long turnId, String taskId, String toolName, String output, boolean ok) {
            calls.add("toolFinishedScoped:" + taskId + ":" + toolName + ":" + output);
        }
        @Override public void onSubagentStarted(long turnId, String taskId, String agentName,
                                               String description, String modelLabel) {
            calls.add("subagentStartedScoped:" + taskId + ":" + modelLabel);
        }
        @Override public void onSubagentFinished(long turnId, String taskId, String finalText, boolean ok) {
            calls.add("subagentFinishedScoped:" + taskId + ":" + ok);
        }
        @Override public void onTodoUpdated(long turnId, String taskId, List<String> todoLines) {
            calls.add("todoScoped:" + taskId + ":" + todoLines.size());
        }
        @Override public void onBackgroundTaskStarted(String taskId, String agentName,
                                                     String description, String modelLabel) {
            calls.add("bgStartedScoped:" + taskId + ":" + modelLabel);
        }
    }
}
