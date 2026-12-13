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
 * 追踪的旁挂存档：{@code ~/.codetui/desktop/trace/<sessionId>/<turnId>.jsonl}。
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

    /** 匹配 {@code "key": "value"} 或 {@code "key": 123}（值里允许转义序列）。 */
    private static final Pattern FIELD =
            Pattern.compile("\"(\\w+)\":(?:\"((?:[^\"\\\\]|\\\\.)*)\"|(-?\\d+))");

    private static final Pattern TURN_FILE = Pattern.compile("(\\d+)\\.jsonl");

    /** 保存一个回合；空回合不落盘（避免面板里出现一堆空条目）。 */
    public static void save(String sessionId, TurnTrace trace) {
        if (sessionId == null || sessionId.isBlank() || trace == null || trace.isEmpty()) {
            return;
        }
        try {
            Path dir = dirFor(sessionId);
            Files.createDirectories(dir);
            List<String> lines = new ArrayList<>(trace.events().size());
            for (TraceEvent event : trace.events()) {
                lines.add(toJson(event));
            }
            Files.write(dir.resolve(trace.turnId() + ".jsonl"), lines, StandardCharsets.UTF_8);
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
        try (Stream<Path> files = Files.list(dir)) {
            List<Path> ordered = files
                    .filter(Files::isRegularFile)
                    .filter(TraceStore::isTurnFile)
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

    /** 解析一行；不是本类写出的形状就返回 null（调用方跳过）。 */
    static TraceEvent parse(String line) {
        Map<String, String> fields = new HashMap<>();
        Matcher matcher = FIELD.matcher(line);
        while (matcher.find()) {
            String text = matcher.group(2);
            fields.put(matcher.group(1), text != null ? unescape(text) : matcher.group(3));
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
