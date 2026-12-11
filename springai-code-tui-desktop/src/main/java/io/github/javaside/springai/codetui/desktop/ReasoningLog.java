package io.github.javaside.springai.codetui.desktop;

import io.github.javaside.springai.codetui.agent.storage.CodeTuiHome;
import io.github.javaside.springai.codetui.agent.state.ConversationState.OutputLine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 思考过程的旁挂存档：会话重开后也能看到当时「想了什么」。
 *
 * <p><b>为什么不用会话文件</b>：核心的 {@code FileSessionRepository} 手写 DTO 落盘，
 * 只保留 {@code messageType/content/toolCalls/toolResponses}——{@code AssistantMessage} 的
 * metadata 与 reasoning part 在读回时就被丢掉了。要让它带上思考，得改序列化格式，
 * 而那份格式被压缩、分支、外部化多条路径共用，代价与风险都不成比例。这里退一步，
 * 由桌面端按会话、按回合旁挂一份纯文本记录。
 *
 * <p><b>为什么一回合一个文件</b>：思考文本可能含任意字符，写进一个文件就要自定义分隔与转义；
 * 一回合一个 {@code <n>.txt} 什么都不用转义，序号天然对齐用户轮次。
 *
 * <p><b>已知限制</b>：注入历史时要求「记录数 == 用户轮数」，否则整批放弃。
 * 插话（回合进行中补的 user 消息）与 goal 合成轮会让序号错位——宁可少显示思考，
 * 也不把上一轮的思考挂到下一轮头上。
 */
public final class ReasoningLog {

    private static final Logger log = LoggerFactory.getLogger(ReasoningLog.class);

    /** 追加一回合的思考（空内容也写：保持序号与用户轮次一一对应）。 */
    public static void save(Path root, String sessionId, String text) {
        if (root == null || sessionId == null || sessionId.isBlank()) {
            return;
        }
        Path dir = dirFor(root, sessionId);
        try {
            Files.createDirectories(dir);
            int turn = countTurns(dir) + 1;
            Files.writeString(dir.resolve(turn + ".txt"), text == null ? "" : text,
                    StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            // 存档失败只是「下次看不到这段思考」，绝不能让它影响对话本身
            log.warn("思考过程存档失败（{}）", e.toString());
        }
    }

    /** 读取全部回合的思考，按回合序号排列；缺失的回合为空串。 */
    public static List<String> load(Path root, String sessionId) {
        List<String> texts = new ArrayList<>();
        if (root == null || sessionId == null || sessionId.isBlank()) {
            return texts;
        }
        Path dir = dirFor(root, sessionId);
        int turns = countTurns(dir);
        for (int turn = 1; turn <= turns; turn++) {
            try {
                texts.add(Files.readString(dir.resolve(turn + ".txt"), StandardCharsets.UTF_8));
            } catch (IOException | RuntimeException e) {
                texts.add("");                 // 单轮缺失不影响其它轮
            }
        }
        return texts;
    }

    /**
     * 把思考块插进历史重放行：每一轮（以 {@code USER} 行为界）开头一条 {@code THINKING}。
     *
     * @return 新的行列表；轮数对不上或没有记录时原样返回（不做任何猜测性插入）
     */
    public static List<OutputLine> inject(List<OutputLine> lines, List<String> reasoningByTurn) {
        if (lines == null || lines.isEmpty() || reasoningByTurn == null || reasoningByTurn.isEmpty()) {
            return lines;
        }
        long userTurns = lines.stream()
                .filter(line -> line != null && line.kind() == OutputLine.Kind.USER)
                .count();
        if (userTurns != reasoningByTurn.size()) {
            // 序号对不上（插话 / goal 合成轮 / 上一版本留下的存档）：不插，避免张冠李戴
            return lines;
        }
        List<OutputLine> merged = new ArrayList<>(lines.size() + reasoningByTurn.size());
        int turn = 0;
        for (OutputLine line : lines) {
            merged.add(line);
            if (line != null && line.kind() == OutputLine.Kind.USER && turn < reasoningByTurn.size()) {
                String text = reasoningByTurn.get(turn++);
                if (text != null && !text.isBlank()) {
                    merged.add(new OutputLine(text, OutputLine.Kind.THINKING));
                }
            }
        }
        return merged;
    }

    private static Path dirFor(Path root, String sessionId) {
        String safe = sessionId.replaceAll("[^A-Za-z0-9._-]", "_");
        // 与其它运行时状态一致落在用户目录：~/.codetui/desktop/reasoning/<会话 id>
        // （会话 id 本身全局唯一，不需要再按项目分区）
        return CodeTuiHome.desktop().resolve("reasoning").resolve(safe);
    }

    /** 已记录的回合数（只认 {@code <n>.txt}，不认目录里的其它杂物）。 */
    private static int countTurns(Path dir) {
        if (!Files.isDirectory(dir)) {
            return 0;
        }
        try (var stream = Files.list(dir)) {
            return (int) stream.filter(Files::isRegularFile)
                    .map(path -> path.getFileName().toString())
                    .filter(name -> name.matches("\\d+\\.txt"))
                    .count();
        } catch (IOException | RuntimeException e) {
            return 0;
        }
    }

    private ReasoningLog() {
    }
}
