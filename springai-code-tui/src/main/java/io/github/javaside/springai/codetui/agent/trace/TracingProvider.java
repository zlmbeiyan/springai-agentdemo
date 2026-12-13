package io.github.javaside.springai.codetui.agent.trace;

import io.github.javaside.springai.codetui.agent.llm.LlmProvider;
import io.github.javaside.springai.codetui.agent.llm.ModelOption;
import io.github.javaside.springai.codetui.agent.media.ModelCapabilities;
import io.github.javaside.springai.codetui.agent.thinking.ThinkingCapabilities;
import io.github.javaside.springai.codetui.agent.thinking.ThinkingConfig;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.ChatOptions;

import java.util.List;
import java.util.Objects;

/**
 * {@link LlmProvider} 装饰器：把 {@link #chatModel()} 包成 {@link TracingChatModel}。
 *
 * <p>形状照抄 {@code UsageRecordingProvider}：主 agent / 子 agent / 摘要三条路径都经
 * {@code registry.*().chatModel()}，包在 provider 层就能一处覆盖全部。
 *
 * <p>缓存是必须的：{@code chatModel()} 的契约是单例，每次 new 一个包装会让
 * {@code ChatClient} 持有不同实例、追踪重复打点。
 */
public final class TracingProvider implements LlmProvider {

    private final LlmProvider inner;
    private final TraceRecorder recorder;
    private volatile ChatModel traced;

    public TracingProvider(LlmProvider inner, TraceRecorder recorder) {
        this.inner = Objects.requireNonNull(inner, "inner 不可为 null");
        this.recorder = Objects.requireNonNull(recorder, "recorder 不可为 null");
    }

    @Override
    public String id() {
        return inner.id();
    }

    @Override
    public boolean available() {
        return inner.available();
    }

    @Override
    public ChatModel chatModel() {
        ChatModel model = traced;
        if (model == null) {
            model = new TracingChatModel(inner.chatModel(), recorder);
            traced = model;
        }
        return model;
    }

    @Override
    public ChatOptions options(String modelId) {
        return inner.options(modelId);
    }

    @Override
    public ThinkingCapabilities thinkingCapabilities(String modelId) {
        return inner.thinkingCapabilities(modelId);
    }

    @Override
    public ChatOptions options(String modelId, ThinkingConfig config) {
        return inner.options(modelId, config);
    }

    @Override
    public List<ModelOption> models() {
        return inner.models();
    }

    @Override
    public String defaultModel() {
        return inner.defaultModel();
    }

    @Override
    public ModelCapabilities capabilities(String modelId) {
        return inner.capabilities(modelId);
    }
}
