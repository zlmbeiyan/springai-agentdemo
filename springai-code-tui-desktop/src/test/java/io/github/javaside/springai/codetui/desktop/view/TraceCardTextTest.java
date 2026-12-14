package io.github.javaside.springai.codetui.desktop.view;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 追踪卡片折叠预览（{@code TraceCardText}）。
 *
 * <p>用户要求：「显示不下默认隐藏，点击可查看详细信息」。裁剪规则要稳定可测：
 * 超 4 行或超 200 字就收成前 4 行 / 前 200 字并补 {@code …}，其余情况原样显示、不出现展开提示。
 */
class TraceCardTextTest {

    @Test
    @DisplayName("短内容原样显示，不标记为被裁剪（不该出现「点击展开」）")
    void shortTextIsNotClipped() {
        var preview = TraceCardText.preview("  你好\n世界  ");

        assertEquals("你好\n世界", preview.text());
        assertFalse(preview.clipped(), "没被裁过就不需要展开入口");
    }

    @Test
    @DisplayName("超过 4 行：只留前 4 行并补 …")
    void clipsAfterFourLines() {
        var preview = TraceCardText.preview("第1行\n第2行\n第3行\n第4行\n第5行\n第6行");

        assertEquals("第1行\n第2行\n第3行\n第4行…", preview.text());
        assertTrue(preview.clipped());
    }

    @Test
    @DisplayName("正好 4 行不算超：原样显示")
    void fourLinesExactlyIsNotClipped() {
        var preview = TraceCardText.preview("1\n2\n3\n4");

        assertEquals("1\n2\n3\n4", preview.text());
        assertFalse(preview.clipped());
    }

    @Test
    @DisplayName("单行超 200 字：裁到 200 字并补 …")
    void clipsLongSingleLine() {
        String text = "字".repeat(350);

        var preview = TraceCardText.preview(text);

        assertEquals("字".repeat(TraceCardText.PREVIEW_CHARS) + "…", preview.text());
        assertTrue(preview.clipped());
    }

    @Test
    @DisplayName("空 / null / 全空白：返回空串且不标记裁剪")
    void blankIsEmpty() {
        assertFalse(TraceCardText.preview(null).clipped());
        assertEquals("", TraceCardText.preview(null).text());
        assertEquals("", TraceCardText.preview("  \n\t ").text());
        assertFalse(TraceCardText.preview("  \n\t ").clipped());
    }

    @Test
    @DisplayName("按字数裁剪时不劈开代理对（emoji 不能被切一半）")
    void doesNotSplitSurrogatePairs() {
        String text = "a".repeat(TraceCardText.PREVIEW_CHARS - 1) + "😀" + "b".repeat(10);

        var preview = TraceCardText.preview(text);

        assertEquals("a".repeat(TraceCardText.PREVIEW_CHARS - 1) + "…", preview.text());
        assertTrue(preview.clipped());
        assertFalse(Character.isHighSurrogate(preview.text().charAt(preview.text().length() - 2)));
    }
}
