package io.github.javaside.springai.codetui;

import io.github.javaside.springai.codetui.agent.llm.LlmProvider;
import io.github.javaside.springai.codetui.agent.llm.ModelOption;
import io.github.javaside.springai.codetui.agent.session.TokenUsageAccumulator;
import io.github.javaside.springai.codetui.agent.trace.TraceRecorder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * 装配链路的钉子：{@code wrap(...)} 里必须真的包上追踪装饰器。
 *
 * <p>这条用例防的是「装饰器写好了、装配时忘了接」——那是追踪功能最常见的失效方式：
 * 编译通过、面板也能打开，只是永远空的。
 */
class TraceWiringTest {

    @Test
    @DisplayName("wrap 装配链里包含追踪装饰器：一次模型调用就能在记录器里看到事件")
    void wrapChainIncludesTracing() {
        TraceRecorder recorder = new TraceRecorder(100);
        recorder.startTurn(1L);
        LlmProvider wrapped = CodeTuiApplication.wrap(new TestProvider(new StubChatModel()),
                new TokenUsageAccumulator(), Duration.ofSeconds(5), recorder);

        wrapped.chatModel().call(new Prompt("hi"));

        assertFalse(recorder.snapshot().events().isEmpty(),
                "装配链里没有 TracingProvider，追踪面板将永远看不到模型请求");
    }

    private static final class StubChatModel implements ChatModel {
        @Override
        public ChatResponse call(Prompt prompt) {
            return new ChatResponse(List.of(new Generation(new AssistantMessage("ok"))));
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.just(call(prompt));
        }

        @Override
        public ChatOptions getOptions() {
            return ChatOptions.builder().model("deepseek-flash").build();
        }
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
