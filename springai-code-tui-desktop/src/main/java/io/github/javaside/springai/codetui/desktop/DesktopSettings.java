package io.github.javaside.springai.codetui.desktop;

import io.github.javaside.springai.codetui.agent.storage.CodeTuiHome;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 桌面端的模型配置：把「界面里填的 key」落到一个与 {@code config.env} 同格式的文件，
 * 并与进程环境变量合并成装配用的 env 表。
 *
 * <p><b>为什么单独一个文件而不是复用 {@code ~/.codetui/config.env}</b>：那个文件是 TUI 启动脚本
 * 逐行解析的，用户可能手写了大段注释和调优项。桌面端每保存一次就整份重写，会把这些内容吃掉。
 * 分成两份、各写各的，谁也不毁谁；装配时再合并。
 *
 * <p><b>优先级：设置文件 &gt; 环境变量</b>。用户刚在面板里改的值必须立刻生效——若反过来，
 * 「系统里有个旧的 OPENAI_API_KEY，面板里改了却不生效」会非常难解释。设置文件里的空值不参与
 * 合并（面板清空某项 = 回落到环境变量，而不是把变量抹成空串）。
 *
 * <p>格式沿用 {@code config.env} 的约定：每行 {@code KEY=VALUE}，{@code #} 开头为注释，
 * 值不加引号。这样用户直接拿编辑器改也能被正确读回。
 */
public final class DesktopSettings {

    private static final Logger log = LoggerFactory.getLogger(DesktopSettings.class);

    /**
     * 一家 provider 在设置面板里的三个可配置项，与 {@code createProviderRegistry} 的读取一一对应。
     *
     * @param modelsHint 该家内置模型清单的示例，只用于输入框占位提示——
     *                   实测有用户把 DeepSeek 的模型名填进了通义千问的清单里，直接 401。
     */
    public record Provider(String id, String label, String keyVar, String baseUrlVar, String modelsVar,
                           String modelsHint) {
    }

    /**
     * 与 {@code CodeTuiApplication.createProviderRegistry} 同步维护：新增 provider 时两处都要加，
     * 否则那家在面板里根本没有输入框，用户只能去改环境变量。
     */
    public static final List<Provider> PROVIDERS = List.of(
            new Provider("deepseek", "DeepSeek", "DEEPSEEK_API_KEY", "DEEPSEEK_BASE_URL", "DEEPSEEK_MODELS",
                    "deepseek-v4-pro,deepseek-flash"),
            new Provider("zhipu", "智谱 GLM", "ZHIPU_API_KEY", "ZHIPU_BASE_URL", "ZHIPU_MODELS",
                    "glm-5.4,glm-5.3,glm-5.3-flash"),
            new Provider("qwen", "通义千问", "DASHSCOPE_API_KEY", "DASHSCOPE_BASE_URL", "DASHSCOPE_MODELS",
                    "qwen3.7-max,qwen3.7-plus,qwen3.6-flash"),
            new Provider("anthropic", "Anthropic", "ANTHROPIC_API_KEY", "ANTHROPIC_BASE_URL", "ANTHROPIC_MODELS",
                    "claude-opus-5-5,claude-sonnet-5-5,claude-haiku-5-5"),
            new Provider("openai", "OpenAI", "OPENAI_API_KEY", "OPENAI_BASE_URL", "OPENAI_MODELS",
                    "gpt-6.2-sol,gpt-6.1-sol,gpt-5.6-luna"),
            new Provider("opencode-go", "OpenCode Go", "OPENCODE_GO_API_KEY",
                    "OPENCODE_GO_BASE_URL", "OPENCODE_GO_MODELS",
                    "deepseek-v4-pro,glm-5.2,kimi-k2.7-code"));

    private DesktopSettings() {
    }

    /**
     * 默认位置：{@code ~/.codetui/desktop-settings.env}（与 TUI 的 config.env 同目录、不同文件）。
     *
     * <p>走 {@link CodeTuiHome#root()} 而不是自己拼 {@code user.home}：这样 {@code -Dcodetui.home}
     * 能一次性把所有用户级状态挪走（排查、便携安装、测试隔离都靠它）。
     */
    public static Path defaultFile() {
        return CodeTuiHome.root().resolve("desktop-settings.env");
    }

    /**
     * 读设置文件。文件不存在、读不动、行格式坏，一律降级为「该项没有」——
     * 配置问题不该让程序起不来，用户还能在面板里重新填。
     */
    public static Map<String, String> load(Path file) {
        Map<String, String> values = new LinkedHashMap<>();
        if (file == null || !Files.isRegularFile(file)) {
            return values;
        }
        List<String> lines;
        try {
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warn("读取桌面端设置失败（{}）：{}", file, e.toString());
            return values;
        }
        for (String raw : lines) {
            // 首行可能带 UTF-8 BOM（编辑器、PowerShell 的 Set-Content 都会写 BOM）。不剥掉的话
            // 第一个键名会变成 "\uFEFFDEEPSEEK_API_KEY"，整份配置静默失效——
            // 实测：文件里明明有 key，程序仍提示「未检测到任何可用模型的 key」。
            String noBom = raw.startsWith("\uFEFF") ? raw.substring(1) : raw;
            String line = noBom.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = line.substring(0, eq).trim();
            String value = line.substring(eq + 1).trim();
            if (!key.isEmpty() && !value.isEmpty()) {
                values.put(key, value);
            }
        }
        return values;
    }

    /**
     * 整份重写设置文件（只写非空项）。
     *
     * <p>先写临时文件再原子改名：面板保存时进程被杀，不能留下半份文件让下次启动读到
     * 一半 key 一半空——那种状态比「没配」更难排查。
     *
     * @return 写盘是否成功；失败只记日志，本次会话仍按内存里的值走
     */
    public static boolean save(Path file, Map<String, String> values) {
        StringBuilder out = new StringBuilder();
        out.append("# springai-code-tui 桌面端设置（由「设置」面板写入，可直接编辑）\n");
        out.append("# 每行 KEY=VALUE；# 开头为注释；值不加引号。与 TUI 的 config.env 同格式。\n");
        for (Provider provider : PROVIDERS) {
            List<String> rows = new ArrayList<>();
            for (String var : List.of(provider.keyVar(), provider.baseUrlVar(), provider.modelsVar())) {
                String value = values.get(var);
                if (value != null && !value.isBlank()) {
                    rows.add(var + "=" + value.trim());
                }
            }
            if (rows.isEmpty()) {
                continue;
            }
            out.append('\n').append("# ── ").append(provider.label()).append(" ──\n");
            for (String row : rows) {
                out.append(row).append('\n');
            }
        }
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, out.toString(), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException e) {
            log.warn("写入桌面端设置失败（{}）：{}", file, e.toString());
            return false;
        }
    }

    /** 合并后的装配环境：进程环境变量打底，设置文件里非空项覆盖。 */
    public static Map<String, String> effective(Map<String, String> fromFile) {
        return merge(System.getenv(), fromFile);
    }

    /**
     * 合并规则的纯函数版本（供单测——{@code System.getenv} 在进程内无法注入）。
     *
     * <p>空值不参与覆盖：面板里清空一项，语义是「回到环境变量的值」，而不是把变量抹成空串。
     */
    static Map<String, String> merge(Map<String, String> base, Map<String, String> overrides) {
        Map<String, String> merged = new HashMap<>(base);
        for (Map.Entry<String, String> entry : overrides.entrySet()) {
            if (entry.getValue() != null && !entry.getValue().isBlank()) {
                merged.put(entry.getKey(), entry.getValue().trim());
            }
        }
        return merged;
    }

    /**
     * 是否至少有一家的 key 可用。
     *
     * <p>空白值按未配置处理：{@code KEY=   } 这种在配置文件里很常见，非空判断会把它们当成
     * 「配了」，然后 provider 带着空 key 起一个必然 401 的客户端。
     */
    public static boolean hasAnyKey(Map<String, String> env) {
        for (Provider provider : PROVIDERS) {
            String key = env.get(provider.keyVar());
            if (key != null && !key.isBlank()) {
                return true;
            }
        }
        return false;
    }
}
