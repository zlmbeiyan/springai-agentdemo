package io.github.javaside.springai.codetui.desktop.view;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 连续助手行的拼接：Markdown 的结构（表格、围栏代码块）跨行，逐行渲染必然散架。
 */
class AssistantBlocksTest {

    @Test
    void firstLineStartsNewBlock() {
        AssistantBlocks blocks = new AssistantBlocks();

        assertFalse(blocks.accept("| a | b |"), "首行没有上一块可改，必须追加新块");
        assertEquals("| a | b |", blocks.text());
    }

    @Test
    void secondLineJoinsPreviousBlock() {
        AssistantBlocks blocks = new AssistantBlocks();
        blocks.accept("| 步 | 模块 |");
        blocks.accept("|---|---|");
        blocks.accept("| ① | core |");

        assertTrue(blocks.accept("| ② | agent |"), "同属一段回复的后续行要改渲染上一块");
        assertEquals("| 步 | 模块 |\n|---|---|\n| ① | core |\n| ② | agent |", blocks.text(),
                "换行必须原样拼回：表格分隔行要靠它才成立");
    }

    @Test
    void blankLineFromStateIsKept() {
        // ConversationState.flushStreaming() 用 split("\n", -1)，空行会变成空字符串的 ASSISTANT 行。
        // 丢掉空行会把「围栏代码块前后的空行」吃掉，markdown 结构随之改变。
        AssistantBlocks blocks = new AssistantBlocks();
        blocks.accept("正文");
        assertTrue(blocks.accept(""));
        assertTrue(blocks.accept("```java"));

        assertEquals("正文\n\n```java", blocks.text());
    }

    @Test
    void closeForcesNextLineIntoNewBlock() {
        AssistantBlocks blocks = new AssistantBlocks();
        blocks.accept("第一段");
        blocks.close();

        assertFalse(blocks.accept("第二段"), "非助手行/回合结束后，下一段必须另起一块");
        assertEquals("第二段", blocks.text(), "新块不能带上上一段的文本");
    }

    @Test
    void closeIsIdempotent() {
        AssistantBlocks blocks = new AssistantBlocks();
        blocks.accept("一段");
        blocks.close();
        blocks.close();

        assertEquals("", blocks.text());
        assertFalse(blocks.accept("再来一段"));
    }
}
