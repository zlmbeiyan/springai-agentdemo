package io.github.javaside.springai.codetui.desktop.render;

import io.github.javaside.springai.codetui.agent.state.ConversationState.OutputLine;
import org.commonmark.Extension;
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.IndentedCodeBlock;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;

import java.util.List;

/**
 * 把一条 {@link OutputLine} 渲染成 HTML 片段（对话区 WebView 直接 append）。
 *
 * <p><b>Markdown 交给 commonmark-java</b>（Atlassian 维护的 CommonMark 实现），不再自研解析器。
 * 自研版能跑通「一行一句」的简单输出，但一到真实模型文本就露馅：软换行被当成硬换行、
 * 列表项之间的空行把列表切成好几段（视觉上每条之间空一大截）、嵌套列表与引用块基本没处理。
 * 这类边界用成熟的解析器实现，比逐个补丁可靠。
 *
 * <p><b>只用两个扩展</b>：GFM 表格与删除线。故意不加自动链接扩展——WebView 里点链接会把
 * 对话页整个导航走，界面就没了。
 *
 * <p><b>安全</b>：{@code escapeHtml(true)}。模型输出里的原始 HTML 一律转义成文本，
 * 否则一段 {@code <script>} 会在 WebView 里真的执行。代码块统一加 {@code class="code"}，
 * 前端靠这个类挂标题条与复制按钮。
 */
public final class MarkdownHtmlRenderer {

    private static final List<Extension> EXTENSIONS = List.of(
            TablesExtension.create(),
            StrikethroughExtension.create());

    private static final Parser PARSER = Parser.builder().extensions(EXTENSIONS).build();

    private static final HtmlRenderer RENDERER = HtmlRenderer.builder()
            .extensions(EXTENSIONS)
            .escapeHtml(true)
            // 只给 <pre> 打 class：同一节点的 <code> 也会被回调，两份 class 是噪音
            .attributeProviderFactory(context -> (node, tagName, attributes) -> {
                if ("pre".equals(tagName)
                        && (node instanceof FencedCodeBlock || node instanceof IndentedCodeBlock)) {
                    attributes.put("class", "code");
                }
            })
            .build();

    public static String toHtml(OutputLine line) {
        if (line == null) {
            return "";
        }
        return toHtml(line.text(), line.kind(), line.toolName());
    }

    /**
     * 按类型渲染一段文本（无工具元数据）。
     *
     * <p>桌面端把连续 {@code ASSISTANT} 行拼成一整段再调用本方法：Markdown 的表格与围栏代码块
     * 跨行，逐行渲染会散架（见 {@code AssistantBlocks}）。
     */
    public static String toHtml(String text, OutputLine.Kind kind) {
        return toHtml(text, kind, null);
    }

    private static String toHtml(String text, OutputLine.Kind kind, String toolName) {
        String body = text == null ? "" : text;
        return switch (kind) {
            // 用户消息按纯文本渲染（前端 white-space: pre-wrap）：用户输入的星号不该被当成强调
            case USER -> "<div class=\"msg user\">" + escape(body) + "</div>";
            case ASSISTANT -> "<div class=\"msg assistant\">" + markdown(body) + "</div>";
            case TOOL_START -> toolCard(body, toolName);
            case TOOL_OK -> toolResult(body, toolName, true);
            case TOOL_FAIL -> toolResult(body, toolName, false);
            case TODO -> "<div class=\"todo\">" + escape(body) + "</div>";
            case ERROR -> "<div class=\"error\">" + escape(body) + "</div>";
            case INFO -> "<div class=\"info\">" + escape(body) + "</div>";
            case DIFF -> diff(body);
            case SUBAGENT_START, SUBAGENT_TOOL, SUBAGENT_END ->
                    "<div class=\"subagent\">" + escape(body) + "</div>";
        };
    }

    /**
     * 工具卡片：标题行（工具名 + 状态）+ 入参。
     *
     * <p>入参先剥掉终端风格的前缀（{@code ⏺ Glob}）：标题行已经写了工具名，
     * 正文再重复一遍只是噪音。
     */
    private static String toolCard(String text, String toolName) {
        String name = toolName == null || toolName.isBlank() ? "工具" : toolName;
        String args = stripStartPrefix(text, name);
        StringBuilder html = new StringBuilder("<div class=\"tool running\">")
                .append("<div class=\"tool-head\"><span class=\"tool-name\">").append(escape(name))
                .append("</span><span class=\"tool-status\">运行中</span></div>");
        if (!args.isBlank()) {
            html.append("<pre class=\"tool-args\">").append(escape(args)).append("</pre>");
        }
        return html.append("</div>").toString();
    }

    /**
     * 工具结果：<b>不是</b>一张独立卡片，而是等待前端并入上一张卡片的标记。
     *
     * <p>{@code TOOL_OK} / {@code TOOL_FAIL} 由 {@code onToolFinished} 单独产生，且不带 toolName；
     * 旧实现把它当成第二张卡、标题回落成 {@code tool}，于是每次工具调用在对话里出现两张卡。
     */
    private static String toolResult(String text, String toolName, boolean ok) {
        String name = toolName == null || toolName.isBlank() ? nameFromResult(text) : toolName;
        return "<div class=\"tool-result " + (ok ? "ok" : "fail") + "\">"
                + escape(name) + (ok ? " ✓" : " ✗") + "</div>";
    }

    /** 去掉 {@code ⏺ <工具名>} 前缀，只留入参。 */
    private static String stripStartPrefix(String text, String name) {
        String rest = text == null ? "" : text.strip();
        if (rest.startsWith("⏺")) {
            rest = rest.substring(1).strip();
        }
        if (rest.startsWith(name)) {
            rest = rest.substring(name.length()).strip();
        }
        return rest;
    }

    /** 从 {@code ⎿ Glob ✓} 里取工具名（{@code TOOL_OK} 行不带 toolName 字段）。 */
    private static String nameFromResult(String text) {
        String rest = text == null ? "" : text.strip();
        if (rest.startsWith("⎿")) {
            rest = rest.substring(1).strip();
        }
        if (rest.endsWith("✓") || rest.endsWith("✗")) {
            rest = rest.substring(0, rest.length() - 1).strip();
        }
        return rest.isEmpty() ? "工具" : rest;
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

    private static String markdown(String text) {
        return RENDERER.render(PARSER.parse(text));
    }

    /** HTML 转义。所有进入 HTML 的纯文本都必须经过这里。 */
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

    private MarkdownHtmlRenderer() { }
}
