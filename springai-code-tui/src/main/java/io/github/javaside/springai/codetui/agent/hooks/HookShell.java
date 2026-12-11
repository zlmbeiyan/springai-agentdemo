package io.github.javaside.springai.codetui.agent.hooks;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 钩子命令的 shell 解析：把「一段命令字符串」翻成「可直接交给 {@link ProcessBuilder} 的 argv」。
 *
 * <p><b>为什么需要这个类</b>：钩子的命令是<b>一段 shell 片段</b>（比如
 * {@code prettier --write "$1"}），必须由某个解释器执行，不能直接当可执行文件跑。
 * 早先这里硬编码 {@code new ProcessBuilder("sh", "-c", cmd)}——在 macOS / Linux / CI 上都对，
 * 在 Windows 上则是另一种局面：{@code sh} 只有装了 Git for Windows 且把 bin 加进 PATH 才存在，
 * 干净机器上 {@code start()} 直接抛 {@link java.io.IOException}，钩子<b>永远静默不生效</b>
 * （{@link HookExecutor} 的「永不抛」契约会把它吞成一条 warn 日志）。
 *
 * <p><b>解析顺序</b>（每级只在上一级找不到时才往下走）：
 * <ol>
 *   <li>显式覆盖：系统属性 {@code codetui.hook.shell} &gt; 环境变量 {@code CODETUI_HOOK_SHELL}。
 *       值是解释器路径，按 {@code <解释器> -c <命令>} 执行；用于排查和特殊环境（如 WSL 的 bash）。</li>
 *   <li>Windows 上先找 {@code sh.exe} / {@code bash.exe}：PATH，再探 Git for Windows 的常见安装位置。
 *       找到就沿用 POSIX 语义——与 macOS/Linux 行为一致，用户的钩子脚本可以跨平台复用。</li>
 *   <li>都没有：Windows 退到 {@code cmd.exe /c}（{@code ComSpec}），其他系统退到 {@code sh -c}。</li>
 * </ol>
 *
 * <p><b>两条语义差异必须在文档里说清（退到 cmd 时）</b>：
 * <ul>
 *   <li>重定向写法不同：POSIX 的 {@code 2>&1} 在 cmd 下要写 {@code 2>&1}（同）但 {@code cmd >&2} 不可用，
 *       环境变量是 {@code %VAR%} 而非 {@code $VAR}；</li>
 *   <li>退出码来源不同：cmd 的「命令不存在」返回 1，POSIX shell 返回 127——
 *       依赖 {@code exitCode == 127} 判「找不到命令」的调用方在 cmd 下会拿到 1。</li>
 * </ul>
 * 退到 cmd 时会在启动阶段打一条 WARN，不让它成为静默行为。
 *
 * <p><b>只解析一次</b>：结果在类初始化时缓存。PATH 在进程生命周期内基本不变，
 * 而每次钩子都去扫 PATH 是白花 IO；需要换 shell 就重启进程（或改系统属性后重跑测试）。
 *
 * <p>包内可见：它属于 {@link HookExecutor} 的实现细节，不对外扩公共 API。
 */
final class HookShell {

    private static final Logger log = LoggerFactory.getLogger(HookShell.class);

    private static final String OVERRIDE_PROPERTY = "codetui.hook.shell";
    private static final String OVERRIDE_ENV = "CODETUI_HOOK_SHELL";

    /** POSIX 解释器名（按优先级）。{@code sh} 最保守：bash/zsh 的扩展语法不该默认被依赖。 */
    private static final List<String> POSIX_NAMES = List.of("sh", "bash");
    private static final List<String> POSIX_NAMES_WIN = List.of("sh.exe", "bash.exe");

    private static final Resolved RESOLVED = resolveOnce();

    private HookShell() {
    }

    /**
     * 解析结果。
     *
     * @param prefix 命令前要拼的 argv（如 {@code ["sh","-c"]}）；{@code prefix + [cmd]} 即完整命令行
     * @param posix  是否 POSIX shell 语义（决定退出码 127、{@code $VAR}、{@code >&2} 是否成立）
     * @param label  展示用名字（日志/错误信息里说清到底是哪个解释器跑的）
     */
    record Resolved(List<String> prefix, boolean posix, String label) {}

    /** 拼出完整 argv：{@code <prefix...> <command>}。 */
    static List<String> argv(String command) {
        List<String> argv = new ArrayList<>(RESOLVED.prefix());
        argv.add(command);
        return argv;
    }

    /** 是否 POSIX shell 语义——测试据此决定断言 127 还是 1。 */
    static boolean isPosix() {
        return RESOLVED.posix();
    }

    /** 当前解释器名字，仅用于日志与断言失败信息。 */
    static String label() {
        return RESOLVED.label();
    }

    private static Resolved resolveOnce() {
        try {
            Resolved override = fromOverride();
            if (override != null) return override;

            if (!isWindows()) {
                return new Resolved(List.of("sh", "-c"), true, "sh");
            }

            String posix = findFirst(POSIX_NAMES_WIN, gitBashDirs());
            if (posix != null) {
                log.debug("Windows 钩子解释器：{}（POSIX 语义）", posix);
                return new Resolved(List.of(posix, "-c"), true, posix);
            }

            String cmd = comSpec();
            log.warn("未找到 sh/bash（装 Git for Windows 并加入 PATH 可恢复 POSIX 语义），"
                    + "钩子改用 {} /c 执行：钩子命令需用 cmd 语法（%VAR%、不支持 >&2）", cmd);
            return new Resolved(List.of(cmd, "/c"), false, cmd);
        } catch (RuntimeException e) {
            // 解析本身不该拖垮钩子：退到最保守的可用方式
            log.warn("钩子 shell 解析失败，退回默认执行方式：{}", e.toString());
            return isWindows()
                    ? new Resolved(List.of("cmd.exe", "/c"), false, "cmd.exe")
                    : new Resolved(List.of("sh", "-c"), true, "sh");
        }
    }

    /** 显式覆盖：属性优先于环境变量（属性是排查手段，环境变量是环境配置，前者更贴近"本次任务"）。 */
    private static Resolved fromOverride() {
        String value = System.getProperty(OVERRIDE_PROPERTY);
        boolean fromProperty = value != null && !value.isBlank();
        if (!fromProperty) {
            value = System.getenv(OVERRIDE_ENV);
        }
        if (value == null || value.isBlank()) return null;

        String exe = value.trim();
        boolean posix = looksPosix(exe);
        // 覆盖值也可能是 cmd.exe：那它的「执行一段命令」开关是 /c 而不是 -c
        String execFlag = posix ? "-c" : "/c";
        log.warn("钩子解释器由 {} 覆盖为 {}（{} 语义，{} {} <命令>）",
                fromProperty ? "-D" + OVERRIDE_PROPERTY : OVERRIDE_ENV,
                exe, posix ? "POSIX" : "cmd", exe, execFlag);
        return new Resolved(List.of(exe, execFlag), posix, exe);
    }

    /**
     * 按名字判 POSIX 语义。{@code bash} / {@code zsh} / {@code dash} / {@code sh} 全以 {@code sh} 结尾，
     * 而 {@code cmd.exe} / {@code powershell.exe} 不是——用后缀判比枚举稳，也不怕带路径。
     */
    private static boolean looksPosix(String exe) {
        String name = exe.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        return name.endsWith("sh") || name.endsWith("sh.exe");
    }

    /** 在 PATH 与额外目录里找第一个存在的可执行文件；返回<b>绝对路径</b>，找不到返回 null。 */
    private static String findFirst(List<String> names, List<Path> extraDirs) {
        List<Path> dirs = new ArrayList<>(pathDirs());
        dirs.addAll(extraDirs);
        for (Path dir : dirs) {
            for (String name : names) {
                Path candidate = dir.resolve(name);
                if (Files.isRegularFile(candidate) && Files.isExecutable(candidate)) {
                    return candidate.toString();
                }
            }
        }
        return null;
    }

    /** PATH 里的目录。Windows 的 PATH 项可能带引号；空项（POSIX 下表示 cwd）跳过。 */
    private static List<Path> pathDirs() {
        String raw = System.getenv("PATH");
        if (raw == null || raw.isBlank()) return List.of();
        List<Path> dirs = new ArrayList<>();
        for (String entry : raw.split(File.pathSeparator)) {
            String s = entry.strip();
            if (s.startsWith("\"") && s.endsWith("\"") && s.length() > 1) {
                s = s.substring(1, s.length() - 1);
            }
            if (s.isEmpty()) continue;
            try {
                dirs.add(Path.of(s));
            } catch (RuntimeException ignored) {
                // 非法 PATH 项：跳过，不因为一条脏数据放弃整张 PATH
            }
        }
        return dirs;
    }

    /**
     * Git for Windows 的常见安装位置。<b>只补 PATH 之外的兜底</b>：
     * 用户装完 Git 通常不会把 {@code usr/bin} 加进 PATH，而 {@code bin} 里有 {@code bash.exe}。
     */
    private static List<Path> gitBashDirs() {
        List<Path> dirs = new ArrayList<>();
        addIfPresent(dirs, System.getenv("ProgramFiles"), "Git", "bin");
        addIfPresent(dirs, System.getenv("ProgramFiles"), "Git", "usr", "bin");
        addIfPresent(dirs, System.getenv("ProgramFiles(x86)"), "Git", "bin");
        addIfPresent(dirs, System.getenv("LOCALAPPDATA"), "Programs", "Git", "bin");
        return dirs;
    }

    private static void addIfPresent(List<Path> dirs, String base, String... more) {
        if (base == null || base.isBlank()) return;
        try {
            Path p = Path.of(base);
            for (String seg : more) p = p.resolve(seg);
            dirs.add(p);
        } catch (RuntimeException ignored) {
            // 环境变量里有非法路径字符：忽略
        }
    }

    /** Windows 的命令解释器：优先 {@code ComSpec}（系统权威值），它通常不在 PATH 上但一定存在。 */
    private static String comSpec() {
        String comSpec = System.getenv("ComSpec");
        return (comSpec == null || comSpec.isBlank()) ? "cmd.exe" : comSpec;
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
    }
}
