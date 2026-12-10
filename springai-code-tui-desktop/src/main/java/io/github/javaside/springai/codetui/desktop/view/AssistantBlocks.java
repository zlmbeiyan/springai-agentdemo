package io.github.javaside.springai.codetui.desktop.view;

/**
 * 把连续的 {@code ASSISTANT} 行拼成一段 Markdown 正文。
 *
 * <p><b>为什么需要</b>：{@code ConversationState} 是行模型——{@code flushStreaming()} 按 {@code \n}
 * 把整段回复拆成一条条 {@code OutputLine}（TUI 的 scrollback 需要「一 OutputLine = 一物理行」）。
 * 但 Markdown 的结构跨行：表格由相邻三行组成，围栏代码块由两行围栏夹着正文。逐行交给
 * commonmark 的实测结果是表格退化成一行行带竖线的段落、围栏行单独解析成一个<b>空</b>代码块而
 * 代码正文漏到框外。
 *
 * <p>只在 FX 线程使用，故不加同步。
 */
final class AssistantBlocks {

    private final StringBuilder text = new StringBuilder();
    private boolean open;

    /**
     * 收一行助手文本。
     *
     * @return {@code true} = 属于上一段，调用方应<b>替换</b>上一块的 HTML；
     *         {@code false} = 另起一块，调用方应追加
     */
    boolean accept(String line) {
        if (open) {
            text.append('\n').append(line);
            return true;
        }
        text.setLength(0);
        text.append(line);
        open = true;
        return false;
    }

    /** 当前这一段的全文（已按原始换行拼回）。 */
    String text() {
        return text.toString();
    }

    /** 段落结束（遇到非助手行、清屏或回合结束）：下一行必须另起一块。 */
    void close() {
        open = false;
        text.setLength(0);
    }
}
