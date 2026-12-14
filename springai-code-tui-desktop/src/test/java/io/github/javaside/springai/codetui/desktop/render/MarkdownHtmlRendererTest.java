package io.github.javaside.springai.codetui.desktop.render;

import io.github.javaside.springai.codetui.agent.state.ConversationState.OutputLine;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Markdown → HTML：转义是安全底线（模型输出不可信），其次是结构正确性。
 */
class MarkdownHtmlRendererTest {

    private static String render(String text, OutputLine.Kind kind) {
        return MarkdownHtmlRenderer.toHtml(new OutputLine(text, kind));
    }

    @Test
    void rendersThinkingLineAsCollapsedDetails() {
        String html = render("先看 <构建> 再动手", OutputLine.Kind.THINKING);

        assertTrue(html.startsWith("<details"), "历史思考块必须是可折叠节点：" + html);
        assertTrue(html.contains("class=\"reasoning-block done\""), "与实时块共用样式且已是终态：" + html);
        assertTrue(html.contains("<summary>已思考</summary>"), "折叠后的标题：" + html);
        assertFalse(html.contains("<构建>"), "思考正文同样要转义：" + html);
        assertTrue(html.contains("&lt;构建&gt;"));
    }

    @Test
    void escapesHtmlInModelOutput() {
        String html = render("<script>alert(1)</script>", OutputLine.Kind.ASSISTANT);

        assertFalse(html.contains("<script>"), "模型输出必须转义：" + html);
        assertTrue(html.contains("&lt;script&gt;"));
    }

    @Test
    void escapesHtmlInsideFencedCodeBlock() {
        String html = render("```\n<b>x</b>\n```", OutputLine.Kind.ASSISTANT);

        assertTrue(html.contains("<pre"));
        assertFalse(html.contains("<b>x</b>"), "代码块内同样要转义：" + html);
        assertTrue(html.contains("&lt;b&gt;x&lt;/b&gt;"));
    }

    @Test
    void rendersFencedCodeBlockAsPre() {
        String html = render("```java\nint a = 1;\n```", OutputLine.Kind.ASSISTANT);

        assertTrue(html.contains("<pre"));
        assertTrue(html.contains("int a = 1;"));
    }

    @Test
    void diffLinesGetAddRemoveClasses() {
        assertTrue(render("+added", OutputLine.Kind.DIFF).contains("diff-add"));
        assertTrue(render("-removed", OutputLine.Kind.DIFF).contains("diff-del"));
        assertTrue(render(" context", OutputLine.Kind.DIFF).contains("diff-ctx"));
    }

    @Test
    void rendersTable() {
        String html = render("| a | b |\n|---|---|\n| 1 | 2 |", OutputLine.Kind.ASSISTANT);

        assertTrue(html.contains("<table"));
        assertTrue(html.contains("<td"));
        assertFalse(html.contains("|---|"), "分隔行不应原样输出");
    }

    @Test
    void blankLineSeparatesParagraphsInsteadOfEmittingBr() {
        String html = render("第一段\n\n第二段", OutputLine.Kind.ASSISTANT);

        assertTrue(html.contains("<p>第一段</p>"), html);
        assertTrue(html.contains("<p>第二段</p>"), html);
        assertFalse(html.contains("<br>"), "空行应结束段落，不能再吐一个 <br> 撑高行距：" + html);
    }

    @Test
    void consecutiveLinesStayInOneParagraph() {
        String html = render("第一行\n第二行", OutputLine.Kind.ASSISTANT);

        assertEquals(1, countOf(html, "<p>"), "连续行应合成一个段落：" + html);
        assertTrue(html.contains("第一行"), html);
        assertTrue(html.contains("第二行"), html);
    }

    @Test
    void blankLinesBetweenListItemsKeepOneList() {
        // 模型常把列表项之间也空一行（loose list）。旧解析器会切成 4 个 <ul>，
        // 每个 ul 各带上下 margin，视觉上每条之间空一大截——这是「间隔太大」的主因之一。
        String html = render("- 读代码\n\n- 改代码\n\n- 跑测试", OutputLine.Kind.ASSISTANT);

        assertEquals(1, countOf(html, "<ul>"), "loose list 必须还是一个列表：" + html);
        assertEquals(3, countOf(html, "<li>"), html);
    }

    @Test
    void rendersUnorderedListInsteadOfLiteralDash() {
        String html = render("- 读代码\n- 写代码", OutputLine.Kind.ASSISTANT);

        assertTrue(html.contains("<ul>"), html);
        assertEquals(2, countOf(html, "<li>"), html);
        assertFalse(html.contains("> - 读代码"), "列表标记不应原样显示：" + html);
    }

    @Test
    void rendersOrderedList() {
        String html = render("1. 第一步\n2. 第二步", OutputLine.Kind.ASSISTANT);

        assertTrue(html.contains("<ol>"), html);
        assertEquals(2, countOf(html, "<li>"), html);
    }

    @Test
    void rendersBlockquoteAndHorizontalRule() {
        assertTrue(render("> 引用一行", OutputLine.Kind.ASSISTANT).contains("<blockquote>"));
        assertTrue(render("---", OutputLine.Kind.ASSISTANT).contains("<hr"));
    }

    @Test
    void inlineCodeIsNotFormattedAsBold() {
        String html = render("`**x**`", OutputLine.Kind.ASSISTANT);

        assertTrue(html.contains("<code>**x**</code>"), html);
        assertFalse(html.contains("<strong>"), "代码块内的星号不能被当成加粗：" + html);
    }

    @Test
    void inlineBoldItalicAndStrikethrough() {
        String html = render("**粗** 与 *斜* 与 ~~删~~", OutputLine.Kind.ASSISTANT);

        assertTrue(html.contains("<strong>粗</strong>"), html);
        assertTrue(html.contains("<em>斜</em>"), html);
        assertTrue(html.contains("<del>删</del>"), html);
    }

    @Test
    void userMessageGetsUserClass() {
        assertTrue(render("你好", OutputLine.Kind.USER).contains("class=\"msg user\""));
    }

    @Test
    void userMessageExposesTurnIdForTraceButton() {
        OutputLine withTurn = new OutputLine("› 你好", OutputLine.Kind.USER, null, null, 7L);
        String html = MarkdownHtmlRenderer.toHtml(withTurn);
        assertTrue(html.contains("data-turn-id=\"7\""), "实时用户行要带 turnId 供气泡旁追踪按钮定位：" + html);
        assertTrue(html.contains("class=\"msg user\""), html);

        String historic = render("› 历史", OutputLine.Kind.USER);   // 回放：turnId=-1
        assertFalse(historic.contains("data-turn-id"), "历史回放没有可靠 turnId，不能挂追踪按钮：" + historic);
    }

    @Test
    void failedToolGetsFailClassAndKeepsToolName() {
        OutputLine line = new OutputLine("bash: command not found", OutputLine.Kind.TOOL_FAIL, "Bash", "{}");
        String html = MarkdownHtmlRenderer.toHtml(line);

        assertTrue(html.contains("fail"));
        assertTrue(html.contains("Bash"));
    }

    @Test
    void toolStartCardShowsNameOnceAndDropsStatePrefix() {
        // ConversationState 的行是终端风格：`⏺ Glob  {"pattern":"**/*.md"}`。
        // 桌面卡片已经有标题行，正文里再出现一遍工具名与 ⏺ 就是重复信息。
        OutputLine line = new OutputLine("⏺ Glob  {\"pattern\":\"**/*.md\"}", OutputLine.Kind.TOOL_START,
                "Glob", null);
        String html = MarkdownHtmlRenderer.toHtml(line);

        assertTrue(html.contains("tool-name\">Glob<"), html);
        assertFalse(html.contains("⏺"), "状态点属于终端渲染，桌面卡片里必须去掉：" + html);
        assertEquals(1, countOf(html, "Glob"), "工具名只应出现一次（标题），正文不再重复：" + html);
        assertTrue(html.contains("**/*.md"), "入参必须保留：" + html);
        assertTrue(html.contains("running"), html);
    }

    @Test
    void toolStartCardPrefersRawArgsOverTruncatedLineText() {
        // 行文本里的入参已被 ConversationState.summarize 压到 80 显示列（末尾带 …）：
        // 长路径的 Read 调用只剩半截，桌面按它取文件名会取空，所以必须用未截断的 raw。
        String raw = "{\"filePath\":\"f:\\\\AI\\\\springai-agentdemo\\\\springai-code-tui-desktop\\\\src\\\\main"
                + "\\\\java\\\\io\\\\github\\\\javaside\\\\ConversationView.java\"}";
        String truncated = "⏺ Read  {\"filePath\":\"f:\\\\AI\\\\springai-agentdemo\\\\springai-code-tui-desktop\\\\src…";
        OutputLine line = new OutputLine(truncated, OutputLine.Kind.TOOL_START, "Read", raw);

        String html = MarkdownHtmlRenderer.toHtml(line);

        assertTrue(html.contains("ConversationView.java"), "完整入参里的文件名必须进卡片：" + html);
        assertFalse(html.contains("…"), "截断过的行文本不该再被当成入参：" + html);
    }

    @Test
    void toolStartCardCapsHugeRawArgumentsButKeepsTargetFields() {
        // Write 的入参带着整篇 content：卡片只用来取目标字段，整串塞进 JS 字面量是白花解析开销。
        String content = "x".repeat(9000);
        String raw = "{\"filePath\":\"f:\\\\a\\\\b.java\",\"content\":\"" + content + "\"}";
        OutputLine line = new OutputLine("⏺ Write  {...}", OutputLine.Kind.TOOL_START, "Write", raw);

        String html = MarkdownHtmlRenderer.toHtml(line);

        assertTrue(html.contains("b.java"), "目标字段必须留在截断范围内：" + html.length());
        assertFalse(html.contains(content), "整篇 content 不该进卡片");
    }

    @Test
    void toolResultIsMergeableIntoPreviousCard() {
        // TOOL_OK 没有 toolName，旧实现把标题回落成 "tool"，于是每次调用在对话里占两张卡。
        // 现在渲染成一个可被前端并入上一张卡片的结果标记。
        String html = render("  ⎿ Glob ✓", OutputLine.Kind.TOOL_OK);

        assertTrue(html.contains("tool-result"), html);
        assertTrue(html.contains("ok"), html);
        assertTrue(html.contains("Glob"), "结果标记要带工具名，合并后才看得出是哪个工具：" + html);
        assertFalse(html.contains("⎿"), "终端缩进符不该进桌面视图：" + html);
    }

    @Test
    void failedToolResultCarriesFailClass() {
        String html = render("  ⎿ Bash ✗", OutputLine.Kind.TOOL_FAIL);

        assertTrue(html.contains("tool-result"), html);
        assertTrue(html.contains("fail"), html);
        assertTrue(html.contains("Bash"), html);
    }

    @Test
    void nullInputProducesEmptyString() {
        assertEquals("", MarkdownHtmlRenderer.toHtml(null));
    }

    private static int countOf(String haystack, String needle) {
        int count = 0;
        int from = 0;
        while ((from = haystack.indexOf(needle, from)) >= 0) {
            count++;
            from += needle.length();
        }
        return count;
    }
}
