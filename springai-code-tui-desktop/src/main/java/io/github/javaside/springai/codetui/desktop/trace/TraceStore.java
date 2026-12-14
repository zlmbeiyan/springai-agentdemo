package io.github.javaside.springai.codetui.desktop.trace;

import io.github.javaside.springai.codetui.agent.storage.CodeTuiHome;
import io.github.javaside.springai.codetui.agent.trace.TraceEvent;
import io.github.javaside.springai.codetui.agent.trace.TraceStage;
import io.github.javaside.springai.codetui.agent.trace.TurnTrace;
import io.github.javaside.springai.codetui.desktop.render.JsonStrings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 追踪的旁挂存档：{@code ~/.codetui/desktop/trace/<sessionId>/<traceId>.jsonl}。
 *
 * <p>文件名是跨重启唯一的 traceId（{@link TraceIds}），不是进程内 turnId——后者重启归零，
 * 新回合会覆盖旧档。早期版本按 turnId 命名的老档在 {@link #load(String)} 时迁移。
 *
 * <p>与 {@code ReasoningLog} 同构（按会话分目录、按回合分文件），原因也一样：
 * 会话 JSON 的格式被压缩/分支/外部化多条路径共用，为一个旁挂功能改它不划算。
 *
 * <p><b>为什么是 JSONL 而不是纯文本</b>：一条事件有 9 个字段，纯文本要自定义分隔与转义，
 * 可读性还不如一行 JSON。这里手写序列化/解析——桌面端没有 Jackson 使用先例，
 * 为 9 个扁平字段引一层序列化器不划算。解析器只认本类写出的固定形状，
 * 认不出就跳过那一行。
 *
 * <p><b>失败纪律</b>：写盘失败只 WARN；读盘坏行只跳过。追踪是旁挂功能，
 * 任何时候都不该因为它让对话或历史打不开。
 */
public final class TraceStore {

    private static final Logger log = LoggerFactory.getLogger(TraceStore.class);

    private static final Pattern TURN_FILE = Pattern.compile("(\\d+)\\.jsonl");

    /** 保存一个回合；空回合不落盘（避免面板里出现一堆空条目）。 */
    public static void save(String sessionId, TurnTrace trace) {
        save(sessionId, trace, trace == null ? -1L : trace.turnId());
    }

    /**
     * 用显式 {@code traceId} 命名存档（生产路径）。
     *
     * <p>不能用 {@code trace.turnId()}：那是进程内计数器，重启归零会让新回合覆盖旧文件。
     * traceId 由 {@code TraceIds} 生成，跨重启唯一。
     */
    public static void save(String sessionId, TurnTrace trace, long traceId) {
        if (sessionId == null || sessionId.isBlank() || trace == null || trace.isEmpty() || traceId < 0L) {
            return;
        }
        try {
            Path dir = dirFor(sessionId);
            Files.createDirectories(dir);
            List<String> lines = new ArrayList<>(trace.events().size());
            for (TraceEvent event : trace.events()) {
                lines.add(toJson(event));
            }
            Files.write(dir.resolve(traceId + ".jsonl"), lines, StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            // 存档失败只是「下次打开面板看不到这一回合」，绝不能影响对话本身
            log.warn("追踪存档失败（{}）", e.toString());
        }
    }

    /** 读回该会话的全部回合，按 turnId 数值升序；坏行跳过。 */
    public static List<TurnTrace> load(String sessionId) {
        List<TurnTrace> traces = new ArrayList<>();
        if (sessionId == null || sessionId.isBlank()) {
            return traces;
        }
        Path dir = dirFor(sessionId);
        if (!Files.isDirectory(dir)) {
            return traces;
        }
        migrateLegacy(dir);
        try (Stream<Path> files = Files.list(dir)) {
            List<Path> ordered = files
                    .filter(Files::isRegularFile)
                    .filter(TraceStore::isTurnFile)
                    .filter(TraceStore::isTraceIdNamed)
                    .sorted(Comparator.comparingLong(TraceStore::turnOf))
                    .toList();
            for (Path file : ordered) {
                TurnTrace trace = readTurn(file);
                if (trace != null && !trace.isEmpty()) {
                    traces.add(trace);
                }
            }
        } catch (IOException | RuntimeException e) {
            log.warn("追踪读取失败（{}）", e.toString());
        }
        return traces;
    }

    /**
     * 该回合用户原话（{@code INPUT} 事件的入参）；没有则空串。
     *
     * <p>回放时要判断「哪条历史消息对应哪份存档」，而存档里没有消息 id——这条原文是唯一可用的
     * 身份线索（见 {@code HistoryReplay.pairTraceIds}）。
     */
    public static String userText(TurnTrace trace) {
        if (trace == null) {
            return "";
        }
        for (TraceEvent event : trace.events()) {
            if (event.stage() == TraceStage.INPUT) {
                return event.input() == null ? "" : event.input();
            }
        }
        return "";
    }

    /**
     * 只读回 turnId 最大的一个回合（输入旁「追踪」按钮只看当前一轮）。
     *
     * <p>复用 {@link #load(String)} 而不是另写目录扫描：单会话回合数有限，
     * 而两条读取路径一旦各自过滤/排序，坏行处理与文件命名规则迟早漂移。
     */
    public static java.util.Optional<TurnTrace> loadLatest(String sessionId) {
        List<TurnTrace> all = load(sessionId);
        return all.isEmpty() ? java.util.Optional.empty() : java.util.Optional.of(all.get(all.size() - 1));
    }

    /**
     * 只读指定回合（用户气泡旁的追踪按钮按 turnId 取）。
     *
     * <p>复用 {@link #load(String)} 而非直接读 {@code <turnId>.jsonl}：坏行隔离与文件命名
     * 规则只在一处维护，避免两条读取路径日后漂移。
     */
    public static java.util.Optional<TurnTrace> loadTurn(String sessionId, long turnId) {
        return load(sessionId).stream()
                .filter(trace -> trace.turnId() == turnId)
                .findFirst();
    }

    private static TurnTrace readTurn(Path file) {
        long turnId = turnOf(file);
        List<TraceEvent> events = new ArrayList<>();
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line.isBlank()) {
                    continue;
                }
                TraceEvent event = parse(line);
                if (event != null) {
                    events.add(event);
                }
            }
        } catch (IOException | RuntimeException e) {
            log.warn("追踪文件读取失败（{}）", e.toString());
            return null;
        }
        return new TurnTrace(turnId, events);
    }

    /**
     * 解析一行；不是本类写出的形状就返回 null（调用方跳过）。
     *
     * <p><b>这里不能用正则</b>：{@code "(?:[^"\\]|\\.)*"} 这类模式在长串上会指数级回溯，
     * 而 Java 正则的回溯消耗的是调用栈——存档里 {@code input}/{@code output} 允许到 32K
     * （见 {@code TraceText}），于是一次 load 就抛 {@code StackOverflowError}。
     * 用户实测表现：切到有历史的消息就「记录全没了」，日志只有一句
     * 「恢复会话历史失败（java.lang.StackOverflowError）」。
     *
     * <p>改成按字符线性扫描：耗时 O(n)，与内容里的引号/反斜杠数量无关。
     */
    static TraceEvent parse(String line) {
        if (line == null) {
            return null;
        }
        Map<String, String> fields = new HashMap<>();
        int n = line.length();
        int i = 0;
        while (i < n) {
            int keyOpen = line.indexOf('"', i);
            if (keyOpen < 0) {
                break;
            }
            int keyClose = line.indexOf('"', keyOpen + 1);
            if (keyClose < 0) {
                break;
            }
            String key = line.substring(keyOpen + 1, keyClose);
            int colon = line.indexOf(':', keyClose + 1);
            if (colon < 0) {
                break;
            }
            int valueStart = colon + 1;
            while (valueStart < n && line.charAt(valueStart) == ' ') {
                valueStart++;
            }
            if (valueStart < n && line.charAt(valueStart) == '"') {
                // 字符串值：把转义序列原样收下，交给 unescape 还原（与旧实现的入参形态一致）
                StringBuilder raw = new StringBuilder();
                int j = valueStart + 1;
                while (j < n) {
                    char c = line.charAt(j);
                    if (c == '\\' && j + 1 < n) {
                        raw.append(c).append(line.charAt(j + 1));
                        j += 2;
                        continue;
                    }
                    if (c == '"') {
                        break;
                    }
                    raw.append(c);
                    j++;
                }
                fields.put(key, unescape(raw.toString()));
                i = j + 1;
            } else {
                int j = valueStart;
                while (j < n && (line.charAt(j) == '-' || Character.isDigit(line.charAt(j)))) {
                    j++;
                }
                fields.put(key, line.substring(valueStart, j));
                i = Math.max(j, valueStart + 1);
            }
        }
        String stage = fields.get("stage");
        if (stage == null) {
            return null;
        }
        try {
            return new TraceEvent(
                    Long.parseLong(fields.getOrDefault("seq", "0")),
                    TraceStage.valueOf(stage),
                    fields.getOrDefault("classMethod", ""),
                    fields.getOrDefault("summary", ""),
                    fields.getOrDefault("input", ""),
                    fields.getOrDefault("output", ""),
                    Long.parseLong(fields.getOrDefault("startMillis", "0")),
                    Long.parseLong(fields.getOrDefault("durationNanos", "0")),
                    fields.getOrDefault("status", TraceEvent.OK));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String toJson(TraceEvent event) {
        return "{\"seq\":" + event.seq()
                + ",\"stage\":" + JsonStrings.quote(event.stage().name())
                + ",\"classMethod\":" + JsonStrings.quote(event.classMethod())
                + ",\"summary\":" + JsonStrings.quote(event.summary())
                + ",\"input\":" + JsonStrings.quote(event.input())
                + ",\"output\":" + JsonStrings.quote(event.output())
                + ",\"startMillis\":" + event.startMillis()
                + ",\"durationNanos\":" + event.durationNanos()
                + ",\"status\":" + JsonStrings.quote(event.status())
                + "}";
    }

    /** 反转义 {@link JsonStrings#quote} 写出的序列。 */
    private static String unescape(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c != '\\' || i + 1 >= text.length()) {
                sb.append(c);
                continue;
            }
            char next = text.charAt(++i);
            switch (next) {
                case '"' -> sb.append('"');
                case '\\' -> sb.append('\\');
                case 'n' -> sb.append('\n');
                case 'r' -> sb.append('\r');
                case 't' -> sb.append('\t');
                case 'b' -> sb.append('\b');
                case 'f' -> sb.append('\f');
                case 'u' -> {
                    if (i + 4 < text.length()) {
                        try {
                            sb.append((char) Integer.parseInt(text.substring(i + 1, i + 5), 16));
                            i += 4;
                        } catch (NumberFormatException e) {
                            sb.append("\\u");   // 坏转义原样保留，不让整行作废
                        }
                    } else {
                        sb.append("\\u");
                    }
                }
                default -> sb.append(next);
            }
        }
        return sb.toString();
    }

    private static boolean isTurnFile(Path file) {
        return TURN_FILE.matcher(file.getFileName().toString()).matches();
    }

    /** 文件名是不是 traceId（而不是早期版本的进程内 turnId）。 */
    private static boolean isTraceIdNamed(Path file) {
        return TraceIds.isTraceId(turnOf(file));
    }

    /**
     * 把早期版本的存档（按进程内 turnId 命名：{@code 1.jsonl}、{@code 2.jsonl}）迁移成 traceId 命名。
     *
     * <p><b>为什么必须迁</b>：那种名字有两个硬伤。一是重启后新回合的 turnId 又从 1 开始，
     * 会直接覆盖旧存档；二是它与 traceId 的键空间重叠——桌面端无法区分「气泡上这个号是本回合的
     * 实时号还是历史存档号」，回放配对与实时换号都会互相踩。
     *
     * <p>新号取该回合首个事件的时间戳编码（与 {@link TraceIds} 同一套语义），文件内容原样复制，
     * JSONL 格式不变。迁移失败（读不出时间戳、磁盘只读）就保留原文件并跳过：这类存档此后不参与
     * 展示，但绝不删用户数据。
     */
    private static void migrateLegacy(Path dir) {
        List<Path> legacy;
        try (Stream<Path> files = Files.list(dir)) {
            legacy = files.filter(Files::isRegularFile)
                    .filter(TraceStore::isTurnFile)
                    .filter(file -> !isTraceIdNamed(file))
                    .toList();
        } catch (IOException | RuntimeException e) {
            log.warn("追踪存档目录读取失败（{}）", e.toString());
            return;
        }
        for (Path file : legacy) {
            migrateOne(dir, file);
        }
    }

    private static void migrateOne(Path dir, Path file) {
        try {
            TurnTrace trace = readTurn(file);
            long base = trace == null ? 0L : trace.events().stream()
                    .mapToLong(TraceEvent::startMillis)
                    .filter(ms -> ms > 0L)
                    .min()
                    .orElse(0L);
            if (base <= 0L) {
                log.warn("旧追踪存档没有可用的时间戳，跳过迁移：{}", file.getFileName());
                return;
            }
            Path target = dir.resolve(base * 1000L + ".jsonl");
            for (int bump = 1; Files.exists(target); bump++) {
                if (Files.mismatch(file, target) == -1L) {
                    Files.deleteIfExists(file);      // 上次已写好新名，只是旧文件没删掉
                    return;
                }
                target = dir.resolve(base * 1000L + bump + ".jsonl");   // 同一毫秒的多轮
            }
            Files.copy(file, target);
            Files.deleteIfExists(file);
        } catch (IOException | RuntimeException e) {
            log.warn("旧追踪存档迁移失败（{}）", e.toString());
        }
    }

    private static long turnOf(Path file) {
        Matcher matcher = TURN_FILE.matcher(file.getFileName().toString());
        if (!matcher.matches()) {
            return Long.MAX_VALUE;
        }
        try {
            return Long.parseLong(matcher.group(1));
        } catch (NumberFormatException e) {
            return Long.MAX_VALUE;
        }
    }

    private static Path dirFor(String sessionId) {
        String safe = sessionId.replaceAll("[^A-Za-z0-9._-]", "_");
        return CodeTuiHome.desktop().resolve("trace").resolve(safe);
    }

    private TraceStore() {
    }
}
