package io.github.javaside.springai.codetui.agent.trace;

/**
 * 追踪文本的截断规则。
 *
 * <p><b>为什么要截断</b>：追踪里最容易失控的是「请求体」——一次 Read 的入参可能只有一行，
 * 但 Write 的入参带着整篇文件内容，几 MB 也不稀奇。追踪是旁挂功能，不能因为记一条事件
 * 就把内存和磁盘吃满，所以所有入参/输出一律截到 {@value #MAX} 字符。
 */
public final class TraceText {

    /** 单字段保留上限。 */
    public static final int MAX = 2048;

    /** 按默认上限截断；null 归一成空串（面板不必到处判空）。 */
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
        return trimmed.substring(0, max) + "…";
    }

    private TraceText() {
    }
}
