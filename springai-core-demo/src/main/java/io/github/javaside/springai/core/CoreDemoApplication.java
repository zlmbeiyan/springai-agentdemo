package io.github.javaside.springai.core;

import io.github.javaside.springai.core.demo.ChatDemo;
import io.github.javaside.springai.core.demo.Demo;
import io.github.javaside.springai.core.demo.EmbeddingDemo;
import io.github.javaside.springai.core.demo.PromptTemplateDemo;
import io.github.javaside.springai.core.demo.RagAdvisorDemo;
import io.github.javaside.springai.core.demo.RagDemo;
import io.github.javaside.springai.core.demo.StreamDemo;
import io.github.javaside.springai.core.demo.StructuredOutputDemo;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.transformers.TransformersEmbeddingModel;

import java.util.List;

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
        // 1) 对话模型：读 model-config.yml，按 active 选本机 Ollama / DeepSeek / 千问等 OpenAI 兼容 API。
        //    换模型只改配置文件，下面第 2 步起的接线完全一样——这就是“模型与 API 解耦”。
        ChatModel chatModel;
        try {
            chatModel = ChatModelFactory.create();
        } catch (IllegalStateException e) {
            System.out.println("❌ 模型初始化失败：" + e.getMessage());
            return;
        }

        // 2) ChatClient：推荐的高层对话入口，这里加一个默认系统提示词
        ChatClient chatClient = ChatClient.builder(chatModel)
                .defaultSystem("你是一个乐于助人的中文 AI 助手，回答尽量简洁清晰。")
                .build();

        // 3) 本地向量模型：new 出来后必须调用 afterPropertiesSet() 触发模型加载（首次会下载 ONNX 文件）
        TransformersEmbeddingModel embeddingModel = new TransformersEmbeddingModel();
        embeddingModel.afterPropertiesSet();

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
