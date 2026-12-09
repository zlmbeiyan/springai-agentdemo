package io.github.javaside.springai.codetui.desktop.render;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 传给 {@code WebEngine.executeScript} 的字符串必须是合法 JS 字符串字面量，
 * 否则模型输出里的引号/换行会直接变成语法错误（表现为「界面某条消息之后全部不显示」）。
 */
class JsonStringsTest {

    @Test
    void escapesDoubleQuote() {
        assertEquals("\"a\\\"b\"", JsonStrings.quote("a\"b"));
    }

    @Test
    void escapesBackslashBeforeQuote() {
        assertEquals("\"a\\\\b\"", JsonStrings.quote("a\\b"));
    }

    @Test
    void escapesNewlineAndTab() {
        assertEquals("\"a\\nb\"", JsonStrings.quote("a\nb"));
        assertEquals("\"a\\tb\"", JsonStrings.quote("a\tb"));
    }

    @Test
    void escapesControlCharsAsUnicode() {
        assertEquals("\"\\u0001\"", JsonStrings.quote("\u0001"));
    }

    @Test
    void keepsUnicodeReadable() {
        assertEquals("\"中文😀\"", JsonStrings.quote("中文😀"));
    }

    @Test
    void nullBecomesEmptyStringLiteral() {
        assertEquals("\"\"", JsonStrings.quote(null));
    }
}
