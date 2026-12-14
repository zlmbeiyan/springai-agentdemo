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

    /** 工具卡片里原始入参的保留上限：只用来取目标字段（路径 / 命令 / pattern），不需要整篇 content。 */
    private static final int RAW_ARGS_LIMIT = 4000;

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
        // USER 行要带 turnId（气泡旁追踪按钮定位回合）；其他 kind 无需它，走通用路径。
        if (line.kind() == OutputLine.Kind.USER && line.turnId() >= 0L) {
            return "<div class=\"msg user\" data-turn-id=\"" + line.turnId() + "\">"
                    + escape(line.text()) + "</div>";
        }
        return toHtml(line.text(), line.kind(), line.toolName(), line.raw());
    }

    /**
     * 按类型渲染一段文本（无工具元数据）。
     *
     * <p>桌面端把连续 {@code ASSISTANT} 行拼成一整段再调用本方法：Markdown 的表格与围栏代码块
     * 跨行，逐行渲染会散架（见 {@code AssistantBlocks}）。
     */
    public static String toHtml(String text, OutputLine.Kind kind) {
        return toHtml(text, kind, null, null);
    }

    private static String toHtml(String text, OutputLine.Kind kind, String toolName, String raw) {
        String body = text == null ? "" : text;
        return switch (kind) {
            // 用户消息按纯文本渲染（前端 white-space: pre-wrap）：用户输入的星号不该被当成强调
            case USER -> "<div class=\"msg user\">" + escape(body) + "</div>";
            case ASSISTANT -> "<div class=\"msg assistant\">" + markdown(body) + "</div>";
            case TOOL_START -> toolCard(body, toolName, raw);
            case TOOL_OK -> toolResult(body, toolName, true);
            case TOOL_FAIL -> toolResult(body, toolName, false);
            case TODO -> "<div class=\"todo\">" + escape(body) + "</div>";
            case ERROR -> "<div class=\"error\">" + escape(body) + "</div>";
            case INFO -> "<div class=\"info\">" + escape(body) + "</div>";
            case DIFF -> diff(body);
            // 历史重放专用的思考块：默认收起，点开看全文。与实时块同一套 class，
            // 区别只在它一进来就是「已思考」终态。
            case THINKING -> "<details class=\"reasoning-block done\"><summary>已思考</summary>"
                    + "<div class=\"reasoning-body\">" + escape(body) + "</div></details>";
            case SUBAGENT_START, SUBAGENT_TOOL, SUBAGENT_END ->
                    "<div class=\"subagent\">" + escape(body) + "</div>";
        };
    }

    /**
     * 工具卡片：标题行（工具名 + 状态）+ 入参。
     *
     * <p><b>入参优先取 {@code raw}</b>：行文本里的摘要已被 {@code ConversationState.summarize}
     * 截到 80 显示列（超长带 {@code …}），长路径的 {@code Read} 连文件名都进不去，
     * 桌面按它取目标会取空。{@code raw} 是未截断的原始 JSON。
     *
     * <p>没有 {@code raw} 时（历史回放的老数据）回落到行文本，并剥掉终端风格的前缀
     * （{@code ⏺ Glob}）：标题行已经写了工具名，正文再重复一遍只是噪音。
     */
    private static String toolCard(String text, String toolName, String raw) {
        String name = toolName == null || toolName.isBlank() ? "工具" : toolName;
        String args = raw == null || raw.isBlank() ? stripStartPrefix(text, name) : raw.strip();
        // 卡片只是个「取目标字段」的载体（前端读完就丢弃），Write 的 content 动辄几十 KB：
        // 整串塞进 JS 字面量是白花解析开销。目标字段都在前几百字符内，截断后前端的
        // 正则回退仍能抠到（JSON.parse 失败时走那条路，见 conversation.html 的 parseToolArgs）。
        if (args.length() > RAW_ARGS_LIMIT) {
            args = args.substring(0, RAW_ARGS_LIMIT) + "…";
        }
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
