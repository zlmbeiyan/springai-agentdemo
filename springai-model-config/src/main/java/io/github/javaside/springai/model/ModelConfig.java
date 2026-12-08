package io.github.javaside.springai.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 模型配置，对应 {@code model-config.yml} 的结构。
 *
 * <p>{@code models} 是一个「名字 → 模型」的注册表：加一个新平台只需要在 YAML 里加一条，
 * 代码不用动。{@link #active} 指向注册表里的哪个名字，就决定了本次运行用哪个模型。
 *
 * <p>本类被 {@code springai-core-demo} 与 {@code springai-agent-demo} 共用。
 *
 * @param active    当前启用的对话模型名（{@code models} 的 key）
 * @param models    对话模型注册表，保持 YAML 中的书写顺序
 * @param embedding 本地向量模型的资源设置（可为空，表示用库内置默认地址）
 */
public record ModelConfig(String active, Map<String, ModelEntry> models, Embedding embedding) {

    public ModelConfig {
        models = models == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(models));
        embedding = embedding == null ? Embedding.DEFAULTS : embedding;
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
     * 单个对话模型条目。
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

    /**
     * 本地向量模型（ONNX）的资源设置。
     *
     * <p>三个字段都留空时，{@code TransformersEmbeddingModel} 使用库内置的 GitHub 地址，
     * 首次运行需要联网下载约 90MB。网络受限时可改为本地文件（{@code file:/D:/models/...}）
     * 或可达镜像；{@code cacheDir} 固定缓存目录，避免每次启动都重新下载。
     *
     * @param modelResource     ONNX 模型位置（URL / file: / classpath:）
     * @param tokenizerResource 分词器 JSON 位置（URL / file: / classpath:）
     * @param cacheDir          缓存目录；留空则用临时目录
     */
    public record Embedding(String modelResource, String tokenizerResource, String cacheDir) {

        /** 三个字段全空的默认值；供调用方在缺省配置时使用。 */
        public static final Embedding DEFAULTS = new Embedding("", "", "");
    }
}
