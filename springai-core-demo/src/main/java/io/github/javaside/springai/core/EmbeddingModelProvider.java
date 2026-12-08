package io.github.javaside.springai.core;

import io.github.javaside.springai.model.ModelConfig;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.transformers.TransformersEmbeddingModel;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.function.Supplier;

/**
 * 本地向量模型的懒加载器。
 *
 * <p><b>为什么懒加载</b>：{@code TransformersEmbeddingModel.afterPropertiesSet()} 首次要从 GitHub
 * 下载约 90MB 的 ONNX 文件。如果 {@code main} 一启动就加载，网络不通会让整个程序在进入菜单前就崩掉——
 * 而示例 1~4 根本用不到向量模型。改成按需加载后，聊天示例始终可用，只有示例 5/6/7 才触发下载。
 *
 * <p>加载一次后缓存，多个示例共用同一个模型实例（重复 afterPropertiesSet 既慢又占内存）。
 *
 * <p>资源位置来自 {@code model-config.yml} 的 {@code embedding} 段；留空则用库内置默认地址。
 * 网络受限时可指向本地文件（{@code file:/D:/models/.../model.onnx}）或可达镜像。
 */
public final class EmbeddingModelProvider implements Supplier<EmbeddingModel> {

    /**
     * 默认缓存目录。库默认用 {@code Files.createTempDirectory("spring-ai-model-cache")}，
     * 每次启动都是新的随机目录，于是每次都要重新下载 90MB。固定在用户主目录下后，
     * 第一次下载、之后命中缓存直接复用；YAML 的 {@code embedding.cache-dir} 可覆盖。
     */
    private static final String DEFAULT_CACHE_DIR =
            Paths.get(System.getProperty("user.home"), ".spring-ai", "model-cache").toString();

    /**
     * 约定本地模型目录：把 model.onnx 与 tokenizer.json 放这里，YAML 留空时会自动优先使用，
     * 完全不联网。这样被墙的 raw.githubusercontent.com 也不再是问题。
     */
    private static final Path DEFAULT_LOCAL_DIR =
            Paths.get(System.getProperty("user.home"), ".spring-ai", "all-MiniLM-L6-v2");
    private static final String MODEL_FILE = "model.onnx";
    private static final String TOKENIZER_FILE = "tokenizer.json";

    private final ModelConfig.Embedding config;
    private volatile EmbeddingModel delegate;

    public EmbeddingModelProvider(ModelConfig.Embedding config) {
        this.config = config == null ? ModelConfig.Embedding.DEFAULTS : config;
    }

    @Override
    public EmbeddingModel get() {
        EmbeddingModel model = delegate;
        if (model == null) {
            synchronized (this) {
                model = delegate;
                if (model == null) {
                    model = create();
                    delegate = model;
                }
            }
        }
        return model;
    }

    private EmbeddingModel create() {
        TransformersEmbeddingModel model = new TransformersEmbeddingModel();

        // 优先本地文件：既绕开被墙的下载地址，也省掉 90MB 下载。
        // 约定目录里两个文件都在才自动启用；YAML 显式配置的资源优先级更高。
        boolean localPairPresent = Files.isRegularFile(DEFAULT_LOCAL_DIR.resolve(MODEL_FILE))
                && Files.isRegularFile(DEFAULT_LOCAL_DIR.resolve(TOKENIZER_FILE));
        String modelResource = firstNonBlank(config.modelResource(),
                localPairPresent ? DEFAULT_LOCAL_DIR.resolve(MODEL_FILE).toUri().toString() : null);
        String tokenizerResource = firstNonBlank(config.tokenizerResource(),
                localPairPresent ? DEFAULT_LOCAL_DIR.resolve(TOKENIZER_FILE).toUri().toString() : null);
        if (modelResource != null) {
            model.setModelResource(modelResource);
        }
        if (tokenizerResource != null) {
            model.setTokenizerResource(tokenizerResource);
        }
        if (localPairPresent && config.modelResource().isBlank() && config.tokenizerResource().isBlank()) {
            System.out.println("向量模型：使用本地文件 " + DEFAULT_LOCAL_DIR + "\n");
        }

        // 固定缓存目录：留空用默认（~/.spring-ai/model-cache），避免库默认的随机临时目录导致重复下载。
        model.setResourceCacheDirectory(
                config.cacheDir().isBlank() ? DEFAULT_CACHE_DIR : config.cacheDir());
        try {
            model.afterPropertiesSet();
        } catch (Exception e) {
            throw new IllegalStateException("本地向量模型加载失败：" + e.getMessage()
                    + "（首次需联网下载 ONNX；可在 model-config.yml 的 embedding 段配置本地文件或镜像）", e);
        }
        return model;
    }

    private static String firstNonBlank(String first, String fallback) {
        return first != null && !first.isBlank() ? first : fallback;
    }
}
