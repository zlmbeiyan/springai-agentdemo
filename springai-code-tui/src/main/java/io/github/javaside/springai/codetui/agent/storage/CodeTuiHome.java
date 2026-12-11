package io.github.javaside.springai.codetui.agent.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * 运行时状态的落盘位置：一律在<b>用户目录</b> {@code ~/.codetui}，不再写进项目根。
 *
 * <p><b>为什么搬</b>：会话、记忆、附件这些是「这台机器上这个项目的使用痕迹」，
 * 不是项目源码的一部分。放在 {@code <root>/.codetui} 会污染工作区（进 git 状态、被工具扫到、
 * 换台机器就丢），而用户级目录天然跟着人走。
 *
 * <p><b>按项目分区</b>：{@code ~/.codetui/sessions/<项目键>/}。会话文件里<b>不记录</b>所属项目
 * （{@code FileSessionRepository.PersistedSession} 没有 projectPath 字段），所以「哪个项目的会话」
 * 完全由目录表达；混在一起会让侧栏列出别的项目的对话、甚至把别的项目的上下文续到当前工作区。
 *
 * <p><b>什么留在这里、什么留在项目里</b>：这里只收<b>运行时状态</b>。
 * {@code permissions.json} / {@code mcp.json} / {@code hooks.json} / 项目级 skills、agents
 * 仍是项目配置——它们随仓库分发（clone 别人的仓库时那些 deny 规则本来就在保护你），
 * 搬走会改变安全语义。
 *
 * <p><b>老数据迁移</b>：{@link #ensureProjectState(Path)} 会把旧的 {@code <root>/.codetui} 里的
 * 状态复制过来（只复制、不删除），因此升级后历史对话不会凭空消失。
 */
public final class CodeTuiHome {

    private static final Logger log = LoggerFactory.getLogger(CodeTuiHome.class);

    /** 覆盖用户级根目录（排查与测试用）：{@code -Dcodetui.home=<path>}。 */
    public static final String HOME_PROPERTY = "codetui.home";

    private static final String SESSIONS = "sessions";
    private static final String MEMORY = "memory";
    private static final String ARTIFACTS = "artifacts";

    /** 用户级根目录：{@code ~/.codetui}（每次实时读属性，便于测试替换）。 */
    public static Path root() {
        String override = System.getProperty(HOME_PROPERTY);
        if (override != null && !override.isBlank()) {
            return Path.of(override.trim()).toAbsolutePath().normalize();
        }
        return Path.of(System.getProperty("user.home"), ".codetui").toAbsolutePath().normalize();
    }

    /** 会话目录：{@code ~/.codetui/sessions/<项目键>}。 */
    public static Path sessions(Path projectRoot) {
        return root().resolve(SESSIONS).resolve(projectKey(projectRoot));
    }

    /** 记忆目录：{@code ~/.codetui/memory/<项目键>}。 */
    public static Path memory(Path projectRoot) {
        return root().resolve(MEMORY).resolve(projectKey(projectRoot));
    }

    /** 附件/媒体外置目录：{@code ~/.codetui/artifacts/<项目键>}。 */
    public static Path artifacts(Path projectRoot) {
        return root().resolve(ARTIFACTS).resolve(projectKey(projectRoot));
    }

    /** 上次使用的模型：{@code ~/.codetui/model.json}（用户偏好，跨项目共用）。 */
    public static Path modelFile() {
        return root().resolve("model.json");
    }

    /** 思考强度配置：{@code ~/.codetui/thinking.json}（用户偏好，跨项目共用）。 */
    public static Path thinkingFile() {
        return root().resolve("thinking.json");
    }

    /** 桌面端旁挂数据根：{@code ~/.codetui/desktop}。 */
    public static Path desktop() {
        return root().resolve("desktop");
    }

    /**
     * 项目键：目录名 + 绝对路径哈希前 8 位。
     *
     * <p>只取目录名会撞车（{@code ~/a/demo} 与 {@code ~/b/demo}），只用哈希又没法肉眼辨认；
     * 两者拼起来既唯一又看得出是哪个项目。哈希用 SHA-256 前 8 个十六进制字符——
     * 这里只求稳定与低碰撞，不涉及安全。
     */
    public static String projectKey(Path projectRoot) {
        if (projectRoot == null) {
            return "default";
        }
        Path absolute = projectRoot.toAbsolutePath().normalize();
        String name = absolute.getFileName() == null ? "root" : absolute.getFileName().toString();
        String safe = name.replaceAll("[^A-Za-z0-9._-]", "_");
        if (safe.isBlank()) {
            safe = "root";
        }
        return safe.toLowerCase(Locale.ROOT) + "-" + shortHash(absolute.toString());
    }

    /**
     * 首次使用时把旧位置 {@code <root>/.codetui} 里的状态复制到用户目录。
     *
     * <p><b>只复制、不删除</b>：迁移出错时旧数据还在，用户最坏也只是多占一点磁盘。
     * <b>已存在就不覆盖</b>：用户可能已经在新的位置产生了新数据，覆盖等于把新的抹掉。
     * 整个过程失败只记日志，绝不阻断启动——状态文件丢了顶多少一段历史，程序还得能用。
     */
    public static void ensureProjectState(Path projectRoot) {
        if (projectRoot == null) {
            return;
        }
        Path legacy = projectRoot.toAbsolutePath().normalize().resolve(".codetui");
        if (!Files.isDirectory(legacy)) {
            return;
        }
        try {
            copyTree(legacy.resolve(SESSIONS), sessions(projectRoot), false);
            copyTree(legacy.resolve(MEMORY), memory(projectRoot), true);
            copyTree(legacy.resolve(ARTIFACTS), artifacts(projectRoot), true);
            copyFile(legacy.resolve("model.json"), modelFile());
            copyFile(legacy.resolve("thinking.json"), thinkingFile());
        } catch (RuntimeException e) {
            log.warn("旧状态目录迁移失败（{}），继续使用新位置", e.toString());
        }
    }

    /** 复制目录内容；{@code recursive} 决定是否连子目录一起复制。目标已存在且有内容则跳过。 */
    private static void copyTree(Path from, Path to, boolean recursive) {
        if (!Files.isDirectory(from) || hasContent(to)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(from)) {
            List<Path> sources = paths
                    .filter(path -> recursive || Files.isRegularFile(path))
                    .filter(Files::isRegularFile)
                    .toList();
            for (Path source : sources) {
                Path target = to.resolve(from.relativize(source).toString());
                copyFile(source, target);
            }
            if (!sources.isEmpty()) {
                log.info("已把旧状态迁移到用户目录：{} → {}（{} 个文件）", from, to, sources.size());
            }
        } catch (IOException | RuntimeException e) {
            log.warn("迁移目录失败（{} → {}）：{}", from, to, e.toString());
        }
    }

    private static void copyFile(Path from, Path to) {
        if (!Files.isRegularFile(from) || Files.exists(to)) {
            return;
        }
        try {
            Path parent = to.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.copy(from, to);
            log.info("已把旧状态文件迁移到用户目录：{} → {}", from, to);
        } catch (IOException | RuntimeException e) {
            log.warn("迁移文件失败（{} → {}）：{}", from, to, e.toString());
        }
    }

    private static boolean hasContent(Path dir) {
        if (!Files.isDirectory(dir)) {
            return false;
        }
        try (Stream<Path> paths = Files.list(dir)) {
            return paths.findAny().isPresent();
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static String shortHash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 4);
        } catch (NoSuchAlgorithmException e) {
            // 每个 JVM 都必须有 SHA-256；真没有就退到路径长度，至少保证不抛
            return Integer.toHexString(value.hashCode());
        }
    }

    /** 仅测试用：把目录清空（不删目录本身）。 */
    static void clearForTest(Path dir) {
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // 测试清理失败不影响断言
                }
            });
        } catch (IOException ignored) {
            // 同上
        }
    }

    private CodeTuiHome() {
    }
}
