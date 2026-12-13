package io.github.javaside.springai.codetui.agent.trace;

import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 模型调用装饰器：记录「请求了什么、等了多久、多久开始说话、多少 token」。
 *
 * <p>包在 provider 的 {@code chatModel()} 外即可，<b>不需要动 {@code CodingAgent}</b>——
 * 与 {@code UsageRecordingChatModel} 同一个装配位置。
 *
 * <p>三个已知坑，照 {@code UsageRecordingChatModel} 的实测结论办：
 * <ul>
 *   <li><b>必须转发 {@link #getOptions()} / {@link #getDefaultOptions()}</b>：ChatClient 从这里取基础
 *       options 再 mutate，漏转发会落到裸 {@code DefaultChatOptions}，provider 强转家族 options 时
 *       ClassCastException。</li>
 *   <li><b>流式用 {@code doOnTerminate}/{@code doOnCancel} 收口</b>，不用 {@code doFinally}：
 *       后者是「先给下游完成信号再跑回调」，恰在此刻取快照会缺最后一笔。</li>
 *   <li><b>起点必须放在 {@code Flux.defer} 里</b>：装饰器方法返回时流还没被订阅，
 *       在方法体里取 {@code nanoTime} 会把「构造流」的时间也算进耗时。</li>
 * </ul>
 *
 * <p><b>顺序说明</b>：{@code FIRST_TOKEN} 在首个增量到达时立刻记录，而 {@code MODEL_REQUEST}
 * 要等流终止才知道总耗时，故记录顺序是「首 token → 模型请求」。面板按 {@code startMillis}
 * 排序渲染即可还原真实发生顺序（模型请求的起点更早）。
 */
public final class TracingChatModel implements ChatModel {

    private static final String SELF = "TracingChatModel#";

    private final ChatModel delegate;
    private final TraceRecorder recorder;

    public TracingChatModel(ChatModel delegate, TraceRecorder recorder) {
        this.delegate = Objects.requireNonNull(delegate, "delegate 不可为 null");
        this.recorder = Objects.requireNonNull(recorder, "recorder 不可为 null");
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        long startMillis = System.currentTimeMillis();
        long startNanos = System.nanoTime();
        try {
            ChatResponse response = delegate.call(prompt);
            recorder.add(TraceEvent.span(TraceStage.MODEL_REQUEST, SELF + "call",
                    requestSummary(prompt, "同步调用", 0), requestInput(prompt), usageSummary(response),
                    startMillis, elapsed(startNanos), TraceEvent.OK));
            return response;
        } catch (RuntimeException error) {
            recorder.add(TraceEvent.span(TraceStage.MODEL_REQUEST, SELF + "call",
                    "模型调用失败 · " + message(error), requestInput(prompt), "", startMillis,
                    elapsed(startNanos), TraceEvent.FAIL));
            throw error;
        }
    }

    @Override
    public Flux<ChatResponse> stream(Prompt prompt) {
        return Flux.defer(() -> {
            long startMillis = System.currentTimeMillis();
            long startNanos = System.nanoTime();
            AtomicBoolean firstSeen = new AtomicBoolean();
            AtomicInteger chunks = new AtomicInteger();
            AtomicReference<String> usage = new AtomicReference<>("");
            AtomicReference<String> failure = new AtomicReference<>();

            return delegate.stream(prompt)
                    .doOnNext(response -> {
                        chunks.incrementAndGet();
                        String seen = usageSummary(response);
                        if (!seen.isEmpty()) {
                            usage.set(seen);   // 流式 chunk 的 usage 是累计值，取最新的即可
                        }
                        if (firstSeen.compareAndSet(false, true)) {
                            recorder.add(TraceEvent.span(TraceStage.FIRST_TOKEN, SELF + "stream",
                                    "首个增量 · " + elapsed(startNanos) / 1_000_000L + " ms（TTFT）",
                                    "", "", startMillis, elapsed(startNanos), TraceEvent.OK));
                        }
                    })
                    .doOnError(error -> failure.set(message(error)))
                    .doOnTerminate(() -> {
                        String error = failure.get();
                        recorder.add(TraceEvent.span(TraceStage.MODEL_REQUEST, SELF + "stream",
                                error == null
                                        ? requestSummary(prompt, "流式", chunks.get())
                                        : "模型调用失败 · " + error,
                                requestInput(prompt), usage.get(), startMillis,
                                elapsed(startNanos), error == null ? TraceEvent.OK : TraceEvent.FAIL));
                    })
                    .doOnCancel(() -> recorder.add(TraceEvent.span(TraceStage.MODEL_REQUEST, SELF + "stream",
                            requestSummary(prompt, "流式（已取消）", chunks.get()),
                            requestInput(prompt), usage.get(), startMillis, elapsed(startNanos),
                            TraceEvent.OK)));
        });
    }

    /**
     * <b>必须</b>转发：ChatClient 构建请求时从这里取基础 options
     * （{@code DefaultChatClientUtils}: {@code getChatModel().getOptions().mutate()}）。
     */
    @Override
    public ChatOptions getOptions() {
        return delegate.getOptions();
    }

    @SuppressWarnings("removal")   // 2.0 起 deprecated，default 已委托 getOptions()；显式转发保险
    @Override
    public ChatOptions getDefaultOptions() {
        return delegate.getDefaultOptions();
    }

    // ── 摘要 ──

    private static String requestSummary(Prompt prompt, String kind, int chunks) {
        String head = modelOf(prompt) + " · " + prompt.getInstructions().size() + " 条消息 · " + kind;
        return chunks > 0 ? head + " · " + chunks + " 段增量" : head;
    }

    private static String modelOf(Prompt prompt) {
        ChatOptions options = prompt.getOptions();
        String model = options == null ? null : options.getModel();
        return model == null || model.isBlank() ? "默认模型" : model;
    }

    /** 入参摘要只留最后一条消息：完整上下文属于隐私红线，不进追踪。 */
    private static String requestInput(Prompt prompt) {
        List<Message> instructions = prompt.getInstructions();
        if (instructions.isEmpty()) {
            return "";
        }
        Message last = instructions.get(instructions.size() - 1);
        return last.getMessageType() + "：" + last.getText();
    }

    private static String usageSummary(ChatResponse response) {
        if (response == null || response.getMetadata() == null) {
            return "";
        }
        Usage usage = response.getMetadata().getUsage();
        if (usage == null) {
            return "";
        }
        Integer promptTokens = usage.getPromptTokens();
        Integer completionTokens = usage.getCompletionTokens();
        if (promptTokens == null && completionTokens == null) {
            return "";
        }
        return "in " + (promptTokens == null ? "?" : promptTokens)
                + " / out " + (completionTokens == null ? "?" : completionTokens);
    }

    private static String message(Throwable error) {
        if (error == null) {
            return "未知错误";
        }
        String text = error.getMessage();
        return text == null || text.isBlank() ? error.getClass().getSimpleName() : text;
    }

    private static long elapsed(long startNanos) {
        return Math.max(0L, System.nanoTime() - startNanos);
    }
}
