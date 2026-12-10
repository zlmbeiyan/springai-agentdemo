package io.github.javaside.springai.codetui.agent.state;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 钉住摘要行截断的宽度口径。这里是<b>近似</b>的 East Asian Width（不是完整 UAX #11 表）：
 * 它的消费者只有「把一行摘要压到 N 列」这类提示，不为终端排版负责，所以只处理三类真实会遇到的
 * 形态——CJK 宽字符、组合标记（零宽）、emoji。
 */
class TextWidthTest {

    @Test
    void asciiCountsOnePerChar() {
        assertEquals(3, TextWidth.of("abc"));
    }

    @Test
    void cjkCountsTwoPerChar() {
        assertEquals(4, TextWidth.of("中文"), "中文在等宽字体里占两列");
    }

    @Test
    void mixedWidthsAddUp() {
        assertEquals(6, TextWidth.of("a中b文"), "1 + 2 + 1 + 2");
    }

    @Test
    void fullWidthPunctuationCountsTwo() {
        assertEquals(2, TextWidth.of("，"), "全角标点在 U+FF00–FF60 区");
    }

    @Test
    void combiningMarkIsZeroWidth() {
        // "e" + U+0301 COMBINING ACUTE ACCENT：终端渲染成一个带符字符，宽度仍是 1
        assertEquals(1, TextWidth.of("e\u0301"));
    }

    @Test
    void emojiCountsTwo() {
        assertEquals(2, TextWidth.of("\uD83D\uDE00"), "U+1F600 是宽字符");
    }

    @Test
    void emptyAndNullAreZero() {
        assertEquals(0, TextWidth.of(""));
        assertEquals(0, TextWidth.of(null), "null 按空串处理：调用方不必先判空");
    }

    @Test
    void substringKeepsAsciiWithinBudget() {
        assertEquals("abc", TextWidth.substringByWidth("abcdef", 3));
    }

    @Test
    void substringStopsAtCjkBoundary() {
        assertEquals("中文", TextWidth.substringByWidth("中文中", 4),
                "中文已占满 4 列，第三个字不能再进");
    }

    @Test
    void substringNeverSplitsSurrogatePair() {
        // 单个 emoji 是代理对，宽 2；预算 1 装不下它——宁可返回空也不能切半个代理对
        assertEquals("", TextWidth.substringByWidth("\uD83D\uDE00ab", 1),
                "按 char 截断会切出孤立的高位代理，产生乱码");
    }

    @Test
    void substringWithZeroOrNegativeBudgetIsEmpty() {
        assertEquals("", TextWidth.substringByWidth("abc", 0));
        assertEquals("", TextWidth.substringByWidth("abc", -5));
    }

    @Test
    void substringLongerThanTextReturnsText() {
        assertEquals("abc", TextWidth.substringByWidth("abc", 99));
    }
}
