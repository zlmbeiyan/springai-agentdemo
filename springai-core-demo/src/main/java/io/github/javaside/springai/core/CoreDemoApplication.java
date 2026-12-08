package io.github.javaside.springai.core;

import io.github.javaside.springai.core.demo.ChatDemo;
import io.github.javaside.springai.core.demo.Demo;
import io.github.javaside.springai.core.demo.EmbeddingDemo;
import io.github.javaside.springai.core.demo.PromptTemplateDemo;
import io.github.javaside.springai.core.demo.RagAdvisorDemo;
import io.github.javaside.springai.core.demo.RagDemo;
import io.github.javaside.springai.core.demo.StreamDemo;
import io.github.javaside.springai.core.demo.StructuredOutputDemo;
import io.github.javaside.springai.model.ChatModelFactory;
import io.github.javaside.springai.model.ModelConfig;
import io.github.javaside.springai.model.ModelConfigLoader;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;

import java.util.List;
import java.util.function.Supplier;

/**
 * springai-core-demo 入口 —— 纯 Java，不依赖 Spring Boot。
 *
 * <p>这就是一个普通的 {@code main} 方法。注意看：下面这些对象（ChatModel、ChatClient、
 * EmbeddingModel）全是我们【自己手动 new / build 出来】的。
 *
 * <p>★ 学习重点：这一整段“手动接线”的代码，在 springai-boot-demo 里会【全部消失】——
 *   因为 Spring Boot 的 starter 会自动配置好这些 Bean。对比两个模块，你就能彻底理解
 *   “自动配置（auto-configuration）到底替你做了什么”。
 */
public class CoreDemoApplication {

    public static void main(String[] args) throws Exception {
        // 1) 读配置 + 建对话模型：active 决定用本机 Ollama / DeepSeek / 千问等 OpenAI 兼容 API。
        //    换模型只改配置文件，下面第 2 步起的接线完全一样——这就是“模型与 API 解耦”。
        ModelConfig config;
        ChatModel chatModel;
        try {
            config = ModelConfigLoader.load();
            chatModel = ChatModelFactory.create(config);
        } catch (IllegalStateException e) {
            System.out.println("❌ 模型初始化失败：" + e.getMessage());
            return;
        }

        // 2) ChatClient：推荐的高层对话入口，这里加一个默认系统提示词
        ChatClient chatClient = ChatClient.builder(chatModel)
                .defaultSystem("你是一个乐于助人的中文 AI 助手，回答尽量简洁清晰。")
                .build();

        // 3) 本地向量模型：懒加载。只有示例 5/6/7 真正用到时才下载 ONNX，
        //    聊天示例不受网络影响；资源位置可在 model-config.yml 的 embedding 段覆盖。
        Supplier<EmbeddingModel> embeddingModel = new EmbeddingModelProvider(config.embedding());

        // 4) 手动把示例装进列表（以前这一步是 Spring 自动收集的）
        List<Demo> demos = List.of(
                new ChatDemo(chatClient),
                new PromptTemplateDemo(chatClient),
                new StreamDemo(chatClient),
                new StructuredOutputDemo(chatClient),
                new EmbeddingDemo(embeddingModel),
                new RagDemo(chatClient, embeddingModel),
                new RagAdvisorDemo(chatClient, embeddingModel)
        );

        new ConsoleMenu("Spring AI 核心能力示例（原始 API）", demos).run();
    }
}
