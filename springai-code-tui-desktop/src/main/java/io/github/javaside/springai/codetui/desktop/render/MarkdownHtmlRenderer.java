package io.github.javaside.springai.codetui.desktop.render;

import io.github.javaside.springai.codetui.ui.ConversationState.OutputLine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 把一条 {@link OutputLine} 转成 HTML 片段。
 *
 * <p><b>转义先于一切</b>：模型输出与工具输出都不可信，任何进入 HTML 的文本先经
 * {@link #escape}，包括围栏代码块内部。顺序写反（先替换 Markdown 标记再转义）会把
 * {@code <script>} 留成真标签。
 *
 * <p>这是<b>极简 Markdown</b>：围栏代码块、表格、行内代码、粗体、标题。够覆盖模型常见输出，
 * 不做完整 CommonMark（引入完整解析器会把渲染逻辑变成另一个维护面）。
 */
public final class MarkdownHtmlRenderer {

    private MarkdownHtmlRenderer() {
    }

    public static String toHtml(OutputLine line) {
        if (line == null) {
            return "";
        }
        String text = line.text() == null ? "" : line.text();
        return switch (line.kind()) {
            case USER -> "<div class=\"msg user\">" + inline(text) + "</div>";
            case ASSISTANT -> "<div class=\"msg assistant\">" + markdown(text) + "</div>";
            case TOOL_START -> toolCard(line, "running");
            case TOOL_OK -> toolCard(line, "ok");
            case TOOL_FAIL -> toolCard(line, "fail");
            case TODO -> "<div class=\"todo\">" + inline(text) + "</div>";
            case ERROR -> "<div class=\"error\">" + inline(text) + "</div>";
            case INFO -> "<div class=\"info\">" + inline(text) + "</div>";
            case DIFF -> diff(text);
            case SUBAGENT_START, SUBAGENT_TOOL, SUBAGENT_END ->
                    "<div class=\"subagent\">" + inline(text) + "</div>";
        };
    }

    /** 工具卡片：折叠区，标题行是工具名。 */
    private static String toolCard(OutputLine line, String state) {
        String name = escape(line.toolName() == null ? "tool" : line.toolName());
        return "<details class=\"tool " + state + "\"><summary>" + name + "</summary><pre>"
                + escape(line.text()) + "</pre></details>";
    }

    /** diff 逐行着色：{@code +} 绿、{@code -} 红、其余上下文。 */
    private static String diff(String text) {
        StringBuilder sb = new StringBuilder("<div class=\"diff\">");
        for (String row : text.split("\n", -1)) {
            String cls = row.startsWith("+") ? "diff-add"
                    : row.startsWith("-") ? "diff-del" : "diff-ctx";
            sb.append("<div class=\"").append(cls).append("\">").append(escape(row)).append("</div>");
        }
        return sb.append("</div>").toString();
    }

    /**
     * 极简块级解析：围栏代码块优先（其内部不再解析任何标记），表格按连续 {@code |} 行聚合，
     * 其余按单行处理。
     */
    private static String markdown(String text) {
        List<String> lines = Arrays.asList(text.split("\n", -1));
        StringBuilder sb = new StringBuilder();
        List<String> tableRows = new ArrayList<>();
        boolean inFence = false;

        for (String raw : lines) {
            String trimmed = raw.strip();
            if (trimmed.startsWith("```")) {
                flushTable(sb, tableRows);
                if (inFence) {
                    sb.append("</code></pre>");
                    inFence = false;
                } else {
                    sb.append("<pre class=\"code\"><code>");
                    inFence = true;
                }
                continue;
            }
            if (inFence) {
                sb.append(escape(raw)).append('\n');
                continue;
            }
            if (trimmed.startsWith("|") && trimmed.endsWith("|") && trimmed.length() > 1) {
                tableRows.add(trimmed);
                continue;
            }
            flushTable(sb, tableRows);
            sb.append(blockLine(raw));
        }
        flushTable(sb, tableRows);
        if (inFence) {
            sb.append("</code></pre>");        // 未闭合的围栏也要收尾，否则后续 HTML 全被吞进 <pre>
        }
        return sb.toString();
    }

    private static String blockLine(String raw) {
        String trimmed = raw.strip();
        if (trimmed.isEmpty()) {
            return "<br>";
        }
        if (trimmed.startsWith("### ")) {
            return "<h3>" + inline(trimmed.substring(4)) + "</h3>";
        }
        if (trimmed.startsWith("## ")) {
            return "<h2>" + inline(trimmed.substring(3)) + "</h2>";
        }
        if (trimmed.startsWith("# ")) {
            return "<h1>" + inline(trimmed.substring(2)) + "</h1>";
        }
        return "<div class=\"line\">" + inline(raw) + "</div>";
    }

    private static void flushTable(StringBuilder sb, List<String> rows) {
        if (rows.isEmpty()) {
            return;
        }
        sb.append("<table>");
        boolean headerDone = false;
        for (String row : rows) {
            if (isSeparatorRow(row)) {
                continue;                      // |---|---| 只用于声明表头，不输出
            }
            String[] cells = row.substring(1, row.length() - 1).split("\\|", -1);
            String tag = headerDone ? "td" : "th";
            sb.append("<tr>");
            for (String cell : cells) {
                sb.append('<').append(tag).append('>')
                        .append(inline(cell.strip()))
                        .append("</").append(tag).append('>');
            }
            sb.append("</tr>");
            headerDone = true;
        }
        sb.append("</table>");
        rows.clear();
    }

    private static boolean isSeparatorRow(String row) {
        String inner = row.substring(1, row.length() - 1);
        if (inner.isBlank()) {
            return false;
        }
        for (String cell : inner.split("\\|", -1)) {
            if (!cell.strip().matches(":?-{3,}:?")) {
                return false;
            }
        }
        return true;
    }

    /** 行内标记：先转义，再替换 code / strong（顺序不可反）。 */
    private static String inline(String text) {
        String s = escape(text);
        s = s.replaceAll("`([^`]+)`", "<code>$1</code>");
        s = s.replaceAll("\\*\\*([^*]+)\\*\\*", "<strong>$1</strong>");
        return s;
    }

    /** HTML 转义。所有进入 HTML 的文本都必须经过这里。 */
    static String escape(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
