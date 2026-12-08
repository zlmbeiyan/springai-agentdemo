package io.github.javaside.springai.model;

import com.openai.client.okhttp.OpenAIOkHttpClient;
import com.openai.client.okhttp.OpenAIOkHttpClientAsync;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.deepseek.DeepSeekChatModel;
import org.springframework.ai.deepseek.DeepSeekChatOptions;
import org.springframework.ai.deepseek.api.DeepSeekApi;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;

/**
 * 对话模型工厂：按 {@code model-config.yml} 里的 {@code active} 创建对应模型。
 *
 * <p><b>为什么这么设计</b>：模型创建是各示例 {@code main} 里唯一随部署环境分叉的一步。
 * 把它掰出去以后，{@code main} 剩下的事——建 {@code ChatClient}、组装示例列表——对所有模型完全相同。
 * 这正是 Spring AI 的核心卖点：业务代码面对 {@link ChatModel} 抽象，换模型不用改业务代码。
 *
 * <p>本类被 {@code springai-core-demo} 与 {@code springai-agent-demo} 共用。
 *
 * <p><b>三种客户端类型</b>（YAML 里的 {@code type}）：
 * <ul>
 *   <li>{@code ollama}：本机 Ollama，无需 key；</li>
 *   <li>{@code deepseek}：DeepSeek 原生客户端；</li>
 *   <li>{@code openai}：任意 OpenAI 兼容端点——千问（DashScope 兼容模式）、OpenAI、自建网关都走这里。</li>
 * </ul>
 * 想接一家新平台，只需在 YAML 的 {@code models} 下加一条并把 {@code active} 指过去，代码零改动。
 *
 * <p>环境变量 {@code MODEL_PROVIDER} 可临时覆盖 YAML 里的 {@code active}，方便切换而不改文件。
 */
public final class ChatModelFactory {

    private static final String TYPE_OLLAMA = "ollama";
    private static final String TYPE_DEEPSEEK = "deepseek";
    private static final String TYPE_OPENAI = "openai";

    private ChatModelFactory() {
    }

    /** 按已加载的配置创建对话模型；配置问题抛 {@link IllegalStateException}（消息为中文，便于直接展示）。 */
    public static ChatModel create(ModelConfig config) {
        String active = activeName(config);
        ModelConfig.ModelEntry entry = config.models().get(active);
        if (entry == null) {
            throw new IllegalStateException("active=" + active + " 不在 models 中；可用：" + config.available());
        }

        System.out.println("对话模型：" + active + "（type=" + entry.type() + "，model=" + entry.model() + "）\n");
        return switch (entry.type()) {
            case TYPE_OLLAMA -> ollama(entry);
            case TYPE_DEEPSEEK -> deepSeek(entry);
            case TYPE_OPENAI -> openAiCompatible(entry);
            default -> throw new IllegalStateException("不支持的 type=" + entry.type()
                    + "；可用：ollama / deepseek / openai（千问等兼容模式用 openai）");
        };
    }

    /** YAML 的 active 可被 {@code MODEL_PROVIDER} 环境变量临时覆盖。 */
    private static String activeName(ModelConfig config) {
        String override = System.getenv("MODEL_PROVIDER");
        if (override != null && !override.isBlank()) {
            String name = override.trim();
            System.out.println("MODEL_PROVIDER 覆盖配置 active=" + config.active() + " → " + name);
            return name;
        }
        return config.active();
    }

    private static ChatModel ollama(ModelConfig.ModelEntry entry) {
        return OllamaChatModel.builder()
                .ollamaApi(OllamaApi.builder()
                        .baseUrl(defaultIfBlank(entry.baseUrl(), "http://localhost:11434"))
                        .build())
                .options(OllamaChatOptions.builder()
                        .model(requireModel(entry))
                        .temperature(entry.temperature())
                        .build())
                .build();
    }

    private static ChatModel deepSeek(ModelConfig.ModelEntry entry) {
        return DeepSeekChatModel.builder()
                .deepSeekApi(DeepSeekApi.builder()
                        .apiKey(requireApiKey(entry))
                        .baseUrl(defaultIfBlank(entry.baseUrl(), "https://api.deepseek.com"))
                        .build())
                .options(DeepSeekChatOptions.builder()
                        .model(requireModel(entry))
                        .temperature(entry.temperature())
                        .build())
                .build();
    }

    private static ChatModel openAiCompatible(ModelConfig.ModelEntry entry) {
        String apiKey = requireApiKey(entry);
        String baseUrl = defaultIfBlank(entry.baseUrl(), "https://api.openai.com/v1");
        // 同步 client 供 call()，异步 client 供 stream()；只建一个的话另一半通道会在运行时崩。
        return OpenAiChatModel.builder()
                .openAiClient(OpenAIOkHttpClient.builder().apiKey(apiKey).baseUrl(baseUrl).build())
                .openAiClientAsync(OpenAIOkHttpClientAsync.builder().apiKey(apiKey).baseUrl(baseUrl).build())
                .options(OpenAiChatOptions.builder()
                        .model(requireModel(entry))
                        .temperature(entry.temperature())
                        .build())
                .build();
    }

    private static String requireModel(ModelConfig.ModelEntry entry) {
        if (entry.model().isBlank()) {
            throw new IllegalStateException("模型 " + entry.name() + " 缺少 model：请在 model-config.yml 里填模型名");
        }
        return entry.model();
    }

    private static String requireApiKey(ModelConfig.ModelEntry entry) {
        if (entry.apiKey().isBlank()) {
            throw new IllegalStateException("模型 " + entry.name() + " 缺少 api-key：填密钥，或用 ${环境变量名} 指向环境变量");
        }
        return entry.apiKey();
    }

    private static String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
