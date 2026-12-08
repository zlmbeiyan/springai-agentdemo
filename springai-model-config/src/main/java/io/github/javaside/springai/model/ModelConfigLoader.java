package io.github.javaside.springai.model;

import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从 YAML 加载 {@link ModelConfig}。
 *
 * <p><b>为什么不用 Spring Boot 的 {@code application.yml}</b>：core / agent 刻意不依赖 Spring Boot。
 * 这里用 SnakeYAML 直接解析，既能保留「纯 Java」的教学前提，又说明了一个事实——
 * Spring Boot 只是替你做了「找文件 + 绑对象」，核心解析能力本身就是独立可用的。
 *
 * <p><b>配置文件查找顺序</b>（前面的优先）：
 * <ol>
 *   <li>{@code -Dmodel.config=<路径>} 或环境变量 {@code MODEL_CONFIG}</li>
 *   <li>工作目录下的 {@code model-config.yml} / {@code model-config.yaml}</li>
 *   <li>jar 同目录下的同名文件</li>
 *   <li>classpath 内置的 {@code model-config.yml}（打包在 jar 里的默认值）</li>
 * </ol>
 * 这样发布后想改配置，把文件放到工作目录或 jar 旁边即可，不必重新打包。
 *
 * <p><b>占位符</b>：值里写 {@code ${DEEPSEEK_API_KEY}} 或 {@code ${VAR:默认值}}，
 * 加载时从环境变量取值——密钥不必明文写进仓库。
 */
public final class ModelConfigLoader {

    private static final String DEFAULT_RESOURCE = "model-config.yml";
    private static final String[] FILE_NAMES = {"model-config.yml", "model-config.yaml"};
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([^}:]+)(?::([^}]*))?}");

    private ModelConfigLoader() {
    }

    /** 按约定顺序找到配置并解析；任何格式/缺失问题都抛带中文说明的 {@link IllegalStateException}。 */
    public static ModelConfig load() {
        Loaded loaded = locate();
        System.out.println("模型配置：读取 " + loaded.description());
        try (InputStream in = loaded.stream()) {
            return parse(in);
        } catch (IOException e) {
            throw new IllegalStateException("读取模型配置失败：" + e.getMessage(), e);
        }
    }

    private static ModelConfig parse(InputStream in) {
        Object rootObj = new Yaml().load(in);
        if (!(rootObj instanceof Map<?, ?> root)) {
            throw new IllegalStateException(DEFAULT_RESOURCE + " 格式不对：顶层应为映射（key: value）");
        }

        String active = resolve(text(root.get("active")));
        if (active.isEmpty()) {
            throw new IllegalStateException(DEFAULT_RESOURCE + " 缺少 active：请填 models 里的一个名字");
        }
        if (!(root.get("models") instanceof Map<?, ?> modelsNode) || modelsNode.isEmpty()) {
            throw new IllegalStateException(DEFAULT_RESOURCE + " 缺少 models，或 models 为空");
        }

        Map<String, ModelConfig.ModelEntry> models = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : modelsNode.entrySet()) {
            String name = String.valueOf(e.getKey());
            if (!(e.getValue() instanceof Map<?, ?> node)) {
                throw new IllegalStateException("models." + name + " 应为映射（包含 type/base-url/model 等字段）");
            }
            models.put(name, new ModelConfig.ModelEntry(
                    name,
                    text(node.get("type")).toLowerCase(),
                    resolve(text(node.get("base-url"))),
                    resolve(text(node.get("api-key"))),
                    resolve(text(node.get("model"))),
                    decimal(node.get("temperature"))));
        }

        ModelConfig config = new ModelConfig(active, models, parseEmbedding(root.get("embedding")));
        if (config.activeEntry() == null) {
            throw new IllegalStateException("active=" + active + " 不在 models 中；可用：" + config.available());
        }
        return config;
    }

    /** embedding 段可选；缺失时全部留空，向量模型使用库内置默认地址。 */
    private static ModelConfig.Embedding parseEmbedding(Object node) {
        if (!(node instanceof Map<?, ?> map)) {
            return ModelConfig.Embedding.DEFAULTS;
        }
        return new ModelConfig.Embedding(
                resolve(text(map.get("model-resource"))),
                resolve(text(map.get("tokenizer-resource"))),
                resolve(text(map.get("cache-dir"))));
    }

    /** 找到实际使用的配置文件；返回流与一段可读的来源描述（打印给用户看）。 */
    private static Loaded locate() {
        String explicit = firstNonBlank(System.getProperty("model.config"), System.getenv("MODEL_CONFIG"));
        if (explicit != null) {
            Path path = Paths.get(explicit);
            if (!Files.isRegularFile(path)) {
                throw new IllegalStateException("MODEL_CONFIG 指定的文件不存在：" + path.toAbsolutePath());
            }
            return new Loaded(open(path), path.toAbsolutePath().toString());
        }

        for (String name : FILE_NAMES) {
            Path path = Paths.get(name);
            if (Files.isRegularFile(path)) {
                return new Loaded(open(path), path.toAbsolutePath().toString());
            }
        }

        Path jarDir = jarDirectory();
        if (jarDir != null) {
            for (String name : FILE_NAMES) {
                Path path = jarDir.resolve(name);
                if (Files.isRegularFile(path)) {
                    return new Loaded(open(path), path.toString());
                }
            }
        }

        InputStream bundled = ModelConfigLoader.class.getClassLoader().getResourceAsStream(DEFAULT_RESOURCE);
        if (bundled == null) {
            throw new IllegalStateException("找不到模型配置：请在工作目录或 jar 同目录放 " + DEFAULT_RESOURCE
                    + "，或用 MODEL_CONFIG 指定路径");
        }
        return new Loaded(bundled, "jar 内置 " + DEFAULT_RESOURCE);
    }

    /** 解析 {@code ${VAR}} / {@code ${VAR:默认值}}；环境变量缺失时用默认值（没有默认值则为空串）。 */
    private static String resolve(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        Matcher matcher = PLACEHOLDER.matcher(value);
        StringBuilder sb = new StringBuilder();
        boolean found = false;
        while (matcher.find()) {
            found = true;
            String envValue = System.getenv(matcher.group(1));
            String replacement = (envValue == null || envValue.isBlank())
                    ? (matcher.group(2) == null ? "" : matcher.group(2))
                    : envValue.trim();
            matcher.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        if (!found) {
            return value;
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static double decimal(Object value) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        try {
            return value == null ? 0.7 : Double.parseDouble(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return 0.7;
        }
    }

    private static InputStream open(Path path) {
        try {
            return Files.newInputStream(path);
        } catch (IOException e) {
            throw new IllegalStateException("打开配置文件失败：" + path + "（" + e.getMessage() + "）", e);
        }
    }

    private static Path jarDirectory() {
        try {
            URI uri = ModelConfigLoader.class.getProtectionDomain().getCodeSource().getLocation().toURI();
            Path location = Paths.get(uri);
            return Files.isDirectory(location) ? location : location.getParent();
        } catch (Exception e) {
            return null;
        }
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return null;
    }

    private record Loaded(InputStream stream, String description) {
    }
}
