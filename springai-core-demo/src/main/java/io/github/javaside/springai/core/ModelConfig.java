package io.github.javaside.springai.core;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 模型配置，对应 {@code model-config.yml} 的结构。
 *
 * <p>{@code models} 是一个「名字 → 模型」的注册表：加一个新平台只需要在 YAML 里加一条，
 * 代码不用动。{@link #active} 指向注册表里的哪个名字，就决定了本次运行用哪个模型。
 *
 * @param active 当前启用的模型名（{@code models} 的 key）
 * @param models 模型注册表，保持 YAML 中的书写顺序
 */
public record ModelConfig(String active, Map<String, ModelEntry> models) {

    public ModelConfig {
        models = models == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(models));
    }

    /** 当前启用的条目；名字不存在时返回 {@code null}，由调用方给出友好报错。 */
    public ModelEntry activeEntry() {
        return models.get(active);
    }

    /** 已配置的模型名，拼成一行用于报错提示。 */
    public String available() {
        return String.join(", ", models.keySet());
    }

    /**
     * 单个模型条目。
     *
     * <p>不同 {@link #type} 只用到各自的字段：
     * <ul>
     *   <li>{@code ollama}：{@link #baseUrl} + {@link #model}</li>
     *   <li>{@code deepseek}：{@link #baseUrl} + {@link #apiKey} + {@link #model}</li>
     *   <li>{@code openai}：{@link #baseUrl} + {@link #apiKey} + {@link #model}（千问等兼容模式同此）</li>
     * </ul>
     *
     * @param name        条目名（YAML 里的 key），仅用于报错时指认
     * @param type        客户端类型：{@code ollama} / {@code deepseek} / {@code openai}
     * @param baseUrl     服务地址；留空时按 type 取默认值
     * @param apiKey      密钥；{@code ${ENV}} 占位符已在加载阶段解析
     * @param model       模型名（如 qwen3:4b、deepseek-chat、qwen3.7-plus）
     * @param temperature 采样温度；缺省 0.7
     */
    public record ModelEntry(String name, String type, String baseUrl, String apiKey,
                             String model, double temperature) {
    }
}
