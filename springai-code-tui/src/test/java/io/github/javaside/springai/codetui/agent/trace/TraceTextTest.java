package io.github.javaside.springai.codetui.agent.trace;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 追踪文本的两档上限（{@code TraceText}）。
 *
 * <p>摘要 2048（时间线上一行话），详情 32768（模型收到什么、回了什么、工具拿到什么）。
 * 详情被裁时要写明原文长度——面板折叠展开后用户得知道「这已经是节选」。
 */
class TraceTextTest {

    @Test
    @DisplayName("null / 空白归一成空串，去首尾空白")
    void nullAndBlankBecomeEmpty() {
        assertEquals("", TraceText.truncate(null));
        assertEquals("", TraceText.truncateDetail(null));
        assertEquals("", TraceText.truncate("   \n "));
        assertEquals("你好", TraceText.truncate("  你好\n"));
    }

    @Test
    @DisplayName("摘要超 2048 截断并只补 …（不带原文长度，免得一句摘要拖个尾巴）")
    void summaryIsCappedAt2048() {
        String longText = "字".repeat(3000);

        String out = TraceText.truncate(longText);

        assertEquals(TraceText.MAX + 1, out.length());
        assertTrue(out.endsWith("…"));
        assertFalse(out.contains("已截断"), "摘要不需要原文长度标注");
    }

    @Test
    @DisplayName("详情 5000 字符原样保留（不再被 2048 腰斩）")
    void detailKeepsContentBeyond2048() {
        String text = "模型回复".repeat(1250);   // 5000 字符

        String out = TraceText.truncateDetail(text);

        assertEquals(text, out, "5K 的回复必须完整进追踪，否则详情里看不到全貌");
    }

    @Test
    @DisplayName("详情超 32768 截断并注明原文长度")
    void detailIsCappedWithOriginalLength() {
        String text = "a".repeat(40_000);

        String out = TraceText.truncateDetail(text);

        assertTrue(out.startsWith("a".repeat(TraceText.MAX_DETAIL)), "前缀要保留原内容");
        assertTrue(out.endsWith("…（已截断，原文共 40000 字符）"), "要告诉用户这是节选：" + out.substring(out.length() - 30));
    }

    @Test
    @DisplayName("截断不劈开代理对（emoji 不能被切一半）")
    void truncationDoesNotSplitSurrogates() {
        String text = "a".repeat(TraceText.MAX - 1) + "😀" + "b".repeat(10);

        String out = TraceText.truncate(text);

        assertEquals(TraceText.MAX - 1 + 1, out.length(), "让出半个代理，只保留完整的 a 与 …");
        assertTrue(out.endsWith("…"));
        assertFalse(Character.isHighSurrogate(out.charAt(out.length() - 2)),
                "最后一个内容字符不能是落单的高代理");
        assertEquals(out, out.trim());
    }
}
