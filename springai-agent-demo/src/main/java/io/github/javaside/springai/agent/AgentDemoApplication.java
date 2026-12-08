package io.github.javaside.springai.agent;

import io.github.javaside.springai.agent.demo.ChatMemoryDemo;
import io.github.javaside.springai.agent.demo.Demo;
import io.github.javaside.springai.agent.demo.MultiStepAgentDemo;
import io.github.javaside.springai.agent.demo.SessionBasicsDemo;
import io.github.javaside.springai.agent.demo.SessionCompactionDemo;
import io.github.javaside.springai.agent.demo.SessionCustomEventDemo;
import io.github.javaside.springai.agent.demo.SessionEventFilterDemo;
import io.github.javaside.springai.agent.demo.SessionMemoryDemo;
import io.github.javaside.springai.agent.demo.SessionRecallDemo;
import io.github.javaside.springai.agent.demo.SkillToolDemo;
import io.github.javaside.springai.agent.demo.TodoWriteToolDemo;
import io.github.javaside.springai.agent.demo.ToolCallingDemo;
import io.github.javaside.springai.agent.demo.ToolMemoryAdvisorDemo;
import io.github.javaside.springai.agent.demo.ToolSearchDemo;
import io.github.javaside.springai.model.ChatModelFactory;
import io.github.javaside.springai.model.ModelConfig;
import io.github.javaside.springai.model.ModelConfigLoader;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;

import java.util.List;

/**
 * springai-agent-demo 入口 —— 纯 Java，不依赖 Spring Boot。
 *
 * <p>和 core 一样，ChatModel / ChatClient 都由我们手动创建；用哪个模型由 {@code model-config.yml} 决定。
 * （MCP 示例因为配置较重、最能体现 Spring Boot 的便利，已迁到 springai-boot-demo。）
 */
public class AgentDemoApplication {

    public static void main(String[] args) {
        // 和 core 共用同一套加载方式：active 指向哪个就建哪个（本机 Ollama / DeepSeek / 千问…）。
        ModelConfig config;
        ChatModel chatModel;
        try {
            config = ModelConfigLoader.load();
            chatModel = ChatModelFactory.create(config);
        } catch (IllegalStateException e) {
            System.out.println("❌ 模型初始化失败：" + e.getMessage());
            return;
        }

        new ConsoleMenu("Spring AI 智能体（Agent）示例（原始 API）", demos(buildChatClient(chatModel))).run();
    }

    /**
     * 所有示例共享的 ChatClient。会话 advisors 不挂在这里：会话记忆 advisor 要求每个请求都带会话 id，
     * 缺了会直接抛异常，所以由各个会话示例按请求传入（见 {@code SessionDemoSupport}）。
     */
    static ChatClient buildChatClient(ChatModel chatModel) {
        return ChatClient.builder(chatModel)
                .defaultSystem("你是一个会使用工具的中文 AI 助手。需要外部信息时请调用合适的工具，再据此回答。")
                .build();
    }

    /**
     * 全部示例，按菜单顺序排列（与各自的 {@code order()} 一致）。示例 3 / 4 / 8 是不调模型的会话课，无参构造。
     */
    static List<Demo> demos(ChatClient chatClient) {
        return List.of(
                new ToolCallingDemo(chatClient),
                new ChatMemoryDemo(chatClient),
                new SessionBasicsDemo(),
                new SessionEventFilterDemo(),
                new SessionMemoryDemo(chatClient),
                new SessionCompactionDemo(chatClient),
                new SessionRecallDemo(chatClient),
                new SessionCustomEventDemo(),
                new MultiStepAgentDemo(chatClient),
                new ToolMemoryAdvisorDemo(chatClient),
                new ToolSearchDemo(chatClient),
                new SkillToolDemo(chatClient),
                new TodoWriteToolDemo(chatClient)
        );
    }
}
