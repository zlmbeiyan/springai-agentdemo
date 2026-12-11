package io.github.javaside.springai.codetui.desktop.render;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 内联卡片按钮动作的编解码。
 *
 * <p><b>为什么不用 JSObject 回调</b>：那要 Java 对象暴露给 JS 引擎（反射调用），
 * 在 jpackage 出来的运行时里多一层不必要的假设。改成「JS 把动作压进数组、Java 每帧拉取」，
 * 与桌面端既有的「UI 只拉不推」纪律一致，也顺手躲开了反射。
 *
 * <p>线上格式（一行一个动作，{@code \n} 分隔）：{@code id|action|encodeURIComponent(payload)}。
 * 用 {@code |} 而不是 JSON：载荷里可能含任意模型输出（引号、换行、中文），
 * URL 编码后只剩安全字符，解码侧也不会因为一条脏数据整批失败。
 */
public final class ModalActionCodec {

    /** 一次点击。{@code payload} 已解码；无载荷时为空串。 */
    public record Action(long id, String action, String payload) {}

    /** 解析 JS 交回的动作串；格式不对的行跳过，绝不让一条脏数据卡住整批。 */
    public static List<Action> decode(String raw) {
        List<Action> actions = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return actions;
        }
        for (String line : raw.split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            String[] parts = line.split("\\|", 3);
            if (parts.length < 2) {
                continue;
            }
            long id;
            try {
                id = Long.parseLong(parts[0].trim());
            } catch (NumberFormatException e) {
                continue;
            }
            String payload = parts.length == 3 ? urlDecode(parts[2]) : "";
            actions.add(new Action(id, parts[1].trim(), payload));
        }
        return actions;
    }

    /**
     * 提问卡片的答案串 → 题号 → 答案。
     *
     * <p>用<b>题号</b>而不是题面做键：题面可能重复（模型问两次同一个问题），
     * 而且键要参与 {@code &}/{@code =} 分隔，题面里的这两个字符会把解析搞乱。
     *
     * <p><b>两层编码</b>：答案本身由 JS 先 {@code encodeURIComponent}（否则答案里的
     * {@code &}/{@code =} 会把结构撑坏），整串再被动作行的编码包一层。所以这里收到的
     * 是「结构可见、值仍编码」的形态，逐值解码即可。
     */
    public static Map<Integer, String> answers(String payload) {
        Map<Integer, String> answers = new LinkedHashMap<>();
        if (payload == null || payload.isBlank()) {
            return answers;
        }
        for (String pair : payload.split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            try {
                answers.put(Integer.parseInt(pair.substring(0, eq).trim()),
                        urlDecode(pair.substring(eq + 1)));
            } catch (NumberFormatException ignored) {
                // 题号坏了就跳过这一条：少答一题好过整批丢掉
            }
        }
        return answers;
    }

    /** {@code encodeURIComponent} 的逆运算；非法百分号转义按原样保留，不抛。 */
    private static String urlDecode(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return value;
        }
    }

    private ModalActionCodec() {
    }
}
