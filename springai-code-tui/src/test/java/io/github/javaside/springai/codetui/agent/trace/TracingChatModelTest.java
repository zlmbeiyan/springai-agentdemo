package io.github.javaside.springai.codetui.agent.trace;

import io.github.javaside.springai.codetui.agent.llm.LlmProvider;
import io.github.javaside.springai.codetui.agent.llm.ModelOption;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 模型调用装饰器：请求摘要、TTFT、异常收口、options 转发。
 *
 * <p>这些断言都直接对应「初学者在时间线上能看到什么」，以及两个已知踩坑点
 * （漏转发 options 会 ClassCastException；doFinally 收口会晚于下游完成）。
 */
class TracingChatModelTest {

    @Test
    @DisplayName("流式记一条 MODEL_REQUEST（模型名 / 消息数 / 耗时）与一条 FIRST_TOKEN")
    void streamRecordsModelRequestAndFirstToken() {
        TraceRecorder recorder = new TraceRecorder(100);
        recorder.startTurn(1L);
        ChatModel model = new StubChatModel(Flux.just(chunk("你"), chunk("好")), chunk("ok"));
        TracingChatModel tracing = new TracingChatModel(model, recorder);

        List<ChatResponse> received = tracing.stream(prompt()).collectList().block();

        assertEquals(2, received.size(), "装饰器不得吞掉下游数据");
        List<TraceEvent> events = recorder.snapshot().events();
        assertEquals(2, events.size(), "一次流式只出两条事件（不逐 chunk 记）：" + events);

        TraceEvent request = find(events, TraceStage.MODEL_REQUEST);
        assertTrue(request.summary().contains("deepseek-flash"), "要看到用的哪个模型：" + request.summary());
        assertTrue(request.summary().contains("1 条消息"), "要看到上下文大小：" + request.summary());
        assertTrue(request.summary().contains("2 段增量"), "要看到实际收到几段：" + request.summary());

        TraceEvent firstToken = find(events, TraceStage.FIRST_TOKEN);
        assertTrue(firstToken.summary().contains("ms"), "TTFT 必须带毫秒数：" + firstToken.summary());
    }

    @Test
    @DisplayName("多个增量只产生一条 FIRST_TOKEN")
    void firstTokenRecordedOnce() {
        TraceRecorder recorder = new TraceRecorder(100);
        recorder.startTurn(1L);
        ChatModel model = new StubChatModel(
                Flux.just(chunk("1"), chunk("2"), chunk("3"), chunk("4")), chunk("ok"));
        TracingChatModel tracing = new TracingChatModel(model, recorder);

        tracing.stream(prompt()).blockLast();

        assertEquals(1, recorder.snapshot().count(TraceStage.FIRST_TOKEN),
                "逐 chunk 记 TTFT 等于把时间线淹掉：" + recorder.snapshot().events());
    }

    @Test
    @DisplayName("TTFT 用真实耗时，不是写死的 0")
    void firstTokenMeasuresRealTtft() {
        TraceRecorder recorder = new TraceRecorder(100);
        recorder.startTurn(1L);
        ChatModel model = new StubChatModel(
                Flux.just(chunk("你")).delayElements(Duration.ofMillis(30)), chunk("ok"));
        TracingChatModel tracing = new TracingChatModel(model, recorder);

        tracing.stream(prompt()).blockLast();

        TraceEvent firstToken = find(recorder.snapshot().events(), TraceStage.FIRST_TOKEN);
        assertTrue(firstToken.durationMillis() >= 10,
                "首个增量延迟 30ms，TTFT 至少 10ms，实际 " + firstToken.durationMillis() + "ms");
    }

    @Test
    @DisplayName("流式异常时 MODEL_REQUEST 标 fail 并带原因，异常仍向下游传播")
    void streamErrorIsRecordedAsFailure() {
        TraceRecorder recorder = new TraceRecorder(100);
        recorder.startTurn(1L);
        ChatModel model = new StubChatModel(
                Flux.concat(Flux.just(chunk("半")), Flux.error(new IllegalStateException("503"))),
                chunk("ok"));
        TracingChatModel tracing = new TracingChatModel(model, recorder);

        assertThrows(IllegalStateException.class, () -> tracing.stream(prompt()).blockLast());

        TraceEvent request = find(recorder.snapshot().events(), TraceStage.MODEL_REQUEST);
        assertTrue(request.failed(), "失败要在时间线上看得见，状态：" + request.status());
        assertTrue(request.summary().contains("503"), "要能看到失败原因：" + request.summary());
    }

    @Test
    @DisplayName("同步调用记一条 MODEL_REQUEST：回复进 output，用量进 summary")
    void callRecordsModelRequestWithUsage() {
        TraceRecorder recorder = new TraceRecorder(100);
        recorder.startTurn(1L);
        ChatModel model = new StubChatModel(Flux.just(chunk("x")), withUsage(chunk("这是回复"), 100, 20));
        TracingChatModel tracing = new TracingChatModel(model, recorder);

        tracing.call(prompt());

        List<TraceEvent> events = recorder.snapshot().events();
        assertEquals(1, events.size(), "同步调用只有一条：" + events);
        TraceEvent request = events.get(0);
        assertEquals(TraceStage.MODEL_REQUEST, request.stage());
        assertTrue(request.summary().contains("in 100 / out 20"), "用量要在摘要里看得到：" + request.summary());
        assertEquals("这是回复", request.output(), "output 要放模型回复正文，不再被用量占用");
    }

    @Test
    @DisplayName("输入记完整上下文：system + 历史 + 本问，不止最后一条")
    void recordsWholePromptAsInput() {
        TraceRecorder recorder = new TraceRecorder(100);
        recorder.startTurn(1L);
        TracingChatModel tracing = new TracingChatModel(
                new StubChatModel(Flux.just(chunk("好")), chunk("好")), recorder);
        Prompt prompt = new Prompt(List.of(
                new SystemMessage("你是编码助手"),
                new UserMessage("第一问"),
                new AssistantMessage("第一答"),
                new UserMessage("第二问")),
                ChatOptions.builder().model("deepseek-flash").build());

        tracing.call(prompt);

        String input = find(recorder.snapshot().events(), TraceStage.MODEL_REQUEST).input();
        assertTrue(input.contains("你是编码助手"), "system 提示也是「输入了什么」的一部分：" + input);
        assertTrue(input.contains("第一问") && input.contains("第一答"), "历史上下文要能看见：" + input);
        assertTrue(input.contains("第二问"), "本次提问要在：" + input);
        assertTrue(input.contains("[4/4] USER"), "带位置编号便于对照：" + input);
    }

    @Test
    @DisplayName("输入里附带工具往返：assistant 的 tool_call 与 tool 的响应")
    void recordsToolRoundTripInPrompt() {
        TraceRecorder recorder = new TraceRecorder(100);
        recorder.startTurn(1L);
        TracingChatModel tracing = new TracingChatModel(
                new StubChatModel(Flux.just(chunk("好")), chunk("好")), recorder);
        Prompt prompt = new Prompt(List.of(
                AssistantMessage.builder()
                        .content("")
                        .toolCalls(List.of(new AssistantMessage.ToolCall("c1", "function", "Read",
                                "{\"path\":\"a.txt\"}")))
                        .build(),
                ToolResponseMessage.builder()
                        .responses(List.of(new ToolResponseMessage.ToolResponse("c1", "Read", "文件内容-ABC")))
                        .build(),
                new UserMessage("继续")),
                ChatOptions.builder().model("deepseek-flash").build());

        tracing.call(prompt);

        String input = find(recorder.snapshot().events(), TraceStage.MODEL_REQUEST).input();
        assertTrue(input.contains("[tool_call] Read {\"path\":\"a.txt\"}"), "模型发起的工具调用要在：" + input);
        assertTrue(input.contains("[tool_response] Read → 文件内容-ABC"), "工具返回给模型的内容要在：" + input);
    }

    @Test
    @DisplayName("流式把各段增量拼成完整回复写进 output")
    void streamRecordsConcatenatedReply() {
        TraceRecorder recorder = new TraceRecorder(100);
        recorder.startTurn(1L);
        TracingChatModel tracing = new TracingChatModel(
                new StubChatModel(Flux.just(chunk("你"), chunk("好"), chunk("，世界")), chunk("ok")), recorder);

        tracing.stream(prompt()).blockLast();

        TraceEvent request = find(recorder.snapshot().events(), TraceStage.MODEL_REQUEST);
        assertEquals("你好，世界", request.output(), "模型回复要完整留下，而不是只有 token 数");
        assertTrue(request.input().contains("介绍下自己"), "输入也要在：" + request.input());
    }

    @Test
    @DisplayName("流式中途失败：保留已经吐出来的半截回复，并标 fail")
    void streamFailureKeepsPartialReply() {
        TraceRecorder recorder = new TraceRecorder(100);
        recorder.startTurn(1L);
        TracingChatModel tracing = new TracingChatModel(
                new StubChatModel(Flux.concat(Flux.just(chunk("半截")), Flux.error(new IllegalStateException("503"))),
                        chunk("ok")), recorder);

        assertThrows(IllegalStateException.class, () -> tracing.stream(prompt()).blockLast());

        TraceEvent request = find(recorder.snapshot().events(), TraceStage.MODEL_REQUEST);
        assertTrue(request.failed());
        assertEquals("半截", request.output(), "失败前已收到的内容也要能看");
    }

    @Test
    @DisplayName("模型只回了 tool_calls（正文为空）：output 列出调用了哪些工具")
    void callRecordsToolCallsWhenReplyIsEmpty() {
        TraceRecorder recorder = new TraceRecorder(100);
        recorder.startTurn(1L);
        ChatResponse toolOnly = new ChatResponse(List.of(new Generation(
                AssistantMessage.builder()
                        .content("")
                        .toolCalls(List.of(new AssistantMessage.ToolCall("c1", "function", "Read",
                                "{\"path\":\"a.txt\"}")))
                        .build())));
        TracingChatModel tracing = new TracingChatModel(
                new StubChatModel(Flux.just(chunk("x")), toolOnly), recorder);

        tracing.call(prompt());

        String output = find(recorder.snapshot().events(), TraceStage.MODEL_REQUEST).output();
        assertTrue(output.contains("[调用工具] Read {\"path\":\"a.txt\"}"),
                "这一步不是「没回复」，而是模型决定调工具：" + output);
    }

    @Test
    @DisplayName("必须转发 getOptions / getDefaultOptions，否则 provider 强转家族 options 会 ClassCastException")
    void forwardsOptions() {
        ChatOptions options = ChatOptions.builder().model("glm-5.3-flash").build();
        ChatModel model = new StubChatModel(Flux.just(chunk("x")), chunk("ok"), options);
        TracingChatModel tracing = new TracingChatModel(model, new TraceRecorder(100));

        assertSame(options, tracing.getOptions(), "ChatClient 从 getOptions() 取基础 options 再 mutate");
        assertSame(options, tracing.getDefaultOptions());
    }

    @Test
    @DisplayName("TracingProvider 幂等包装 chatModel，其余方法原样委托")
    void providerWrapsChatModelIdempotently() {
        ChatModel delegate = new StubChatModel(Flux.just(chunk("x")), chunk("ok"));
        TracingProvider provider = new TracingProvider(new TestProvider(delegate), new TraceRecorder(100));

        ChatModel first = provider.chatModel();
        assertTrue(first instanceof TracingChatModel, "chatModel() 必须被包上追踪");
        assertSame(first, provider.chatModel(), "chatModel() 契约是单例，重复包装会重复打点");
        assertEquals("deepseek", provider.id());
        assertTrue(provider.available());
    }

    // ── 桩 ──

    private static Prompt prompt() {
        return new Prompt(List.of(new UserMessage("介绍下自己")),
                ChatOptions.builder().model("deepseek-flash").build());
    }

    private static ChatResponse chunk(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }

    private static ChatResponse withUsage(ChatResponse response, int promptTokens, int completionTokens) {
        return new ChatResponse(response.getResults(),
                ChatResponseMetadata.builder()
                        .usage(new DefaultUsage(promptTokens, completionTokens, promptTokens + completionTokens))
                        .build());
    }

    private static TraceEvent find(List<TraceEvent> events, TraceStage stage) {
        return events.stream().filter(e -> e.stage() == stage).findFirst()
                .orElseThrow(() -> new AssertionError("没有 " + stage + " 事件：" + events));
    }

    private static final class StubChatModel implements ChatModel {
        private final Flux<ChatResponse> stream;
        private final ChatResponse callResponse;
        private final ChatOptions options;

        StubChatModel(Flux<ChatResponse> stream, ChatResponse callResponse) {
            this(stream, callResponse, ChatOptions.builder().build());
        }

        StubChatModel(Flux<ChatResponse> stream, ChatResponse callResponse, ChatOptions options) {
            this.stream = stream;
            this.callResponse = callResponse;
            this.options = options;
        }

        @Override public ChatResponse call(Prompt prompt) { return callResponse; }
        @Override public Flux<ChatResponse> stream(Prompt prompt) { return stream; }
        @Override public ChatOptions getOptions() { return options; }
        @SuppressWarnings("removal") @Override public ChatOptions getDefaultOptions() { return options; }
    }

    private static final class TestProvider implements LlmProvider {
        private final ChatModel model;

        TestProvider(ChatModel model) {
            this.model = model;
        }

        @Override public String id() { return "deepseek"; }
        @Override public boolean available() { return true; }
        @Override public ChatModel chatModel() { return model; }
        @Override public ChatOptions options(String modelId) { return ChatOptions.builder().model(modelId).build(); }
        @Override public List<ModelOption> models() { return List.of(); }
        @Override public String defaultModel() { return "deepseek-flash"; }
    }
}
