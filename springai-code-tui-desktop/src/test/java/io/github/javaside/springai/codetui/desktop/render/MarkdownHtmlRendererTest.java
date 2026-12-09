package io.github.javaside.springai.codetui.desktop.render;

import io.github.javaside.springai.codetui.ui.ConversationState.OutputLine;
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
    void userMessageGetsUserClass() {
        assertTrue(render("你好", OutputLine.Kind.USER).contains("class=\"msg user\""));
    }

    @Test
    void failedToolGetsFailClassAndKeepsToolName() {
        OutputLine line = new OutputLine("bash: command not found", OutputLine.Kind.TOOL_FAIL, "Bash", "{}");
        String html = MarkdownHtmlRenderer.toHtml(line);

        assertTrue(html.contains("fail"));
        assertTrue(html.contains("Bash"));
    }

    @Test
    void nullInputProducesEmptyString() {
        assertEquals("", MarkdownHtmlRenderer.toHtml(null));
    }
}
