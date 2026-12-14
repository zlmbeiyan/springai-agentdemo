package io.github.javaside.springai.codetui.agent.trace;

/**
 * 追踪文本的截断规则：摘要一档，详情（入参/输出）一档。
 *
 * <p><b>为什么要截断</b>：追踪里最容易失控的是「请求体」——一次 Read 的入参可能只有一行，
 * 但 Write 的入参带着整篇文件内容，几 MB 也不稀奇；模型请求还会带上整段历史上下文。
 * 追踪是旁挂功能，不能因为记一条事件就把内存和磁盘吃满，所以字段都有硬上限。
 *
 * <p><b>为什么详情要单独一档</b>：摘要 2048 足够读；但用户要看的是「模型到底收到了什么、
 * 回了什么、工具拿到什么」，2048 会把稍长的回复和文件内容腰斩。详情放到 {@value #MAX_DETAIL}
 * 字符，截断时写明原文长度——面板负责折叠，读不读全文由用户点开决定。
 */
public final class TraceText {

    /** 摘要字段保留上限。 */
    public static final int MAX = 2048;

    /** 详情字段（input/output）保留上限；约 32K 字符，足够装下一次完整模型回复。 */
    public static final int MAX_DETAIL = 32_768;

    /** 按摘要上限截断；null 归一成空串（面板不必到处判空）。 */
    public static String truncate(String text) {
        return truncate(text, MAX);
    }

    public static String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        String trimmed = text.strip();
        if (trimmed.length() <= max) {
            return trimmed;
        }
        return cut(trimmed, max) + "…";
    }

    /** 详情字段按 {@link #MAX_DETAIL} 截断；被截断时注明原文长度，让用户知道看到的是节选。 */
    public static String truncateDetail(String text) {
        if (text == null) {
            return "";
        }
        String trimmed = text.strip();
        if (trimmed.length() <= MAX_DETAIL) {
            return trimmed;
        }
        return cut(trimmed, MAX_DETAIL) + "…（已截断，原文共 " + trimmed.length() + " 字符）";
    }

    /** 按上限切子串，但不把一个代理对（emoji 等）劈成两半——半个代理会是非法字符。 */
    private static String cut(String text, int max) {
        boolean splitSurrogate = Character.isHighSurrogate(text.charAt(max - 1));
        return text.substring(0, splitSurrogate ? max - 1 : max);
    }

    private TraceText() {
    }
}
