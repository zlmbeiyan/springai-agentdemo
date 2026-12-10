package io.github.javaside.springai.codetui.desktop.view;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 会话时间的相对表述。
 *
 * <p>时间点全部由参数传入而不是读系统时钟：读时钟的用例在月末/跨零点会随机变红。
 */
class SessionSidebarTest {

    private static final long NOW = 1_765_000_000_000L;
    private static final long MINUTE = 60_000L;
    private static final long HOUR = 60L * MINUTE;
    private static final long DAY = 24L * HOUR;

    @Test
    void underOneMinuteIsJustNow() {
        assertEquals("刚刚", SessionSidebar.relativeTime(NOW, NOW - 30_000L));
    }

    @Test
    void futureTimestampClampsInsteadOfGoingNegative() {
        assertEquals("刚刚", SessionSidebar.relativeTime(NOW, NOW + 5 * MINUTE),
                "文件 mtime 比当前时间还新（时钟回拨）时应显示「刚刚」，不能出现 -3分钟前");
    }

    @Test
    void minutesThenHours() {
        assertEquals("5分钟前", SessionSidebar.relativeTime(NOW, NOW - 5 * MINUTE));
        assertEquals("59分钟前", SessionSidebar.relativeTime(NOW, NOW - 59 * MINUTE));
        assertEquals("3小时前", SessionSidebar.relativeTime(NOW, NOW - 3 * HOUR));
    }

    @Test
    void oneDayIsYesterdayThenDays() {
        assertEquals("昨天", SessionSidebar.relativeTime(NOW, NOW - 26 * HOUR));
        assertEquals("5天前", SessionSidebar.relativeTime(NOW, NOW - 5 * DAY));
    }

    @Test
    void beyondThirtyDaysFallsBackToAbsoluteDate() {
        String text = SessionSidebar.relativeTime(NOW, NOW - 40 * DAY);
        assertTrue(text.endsWith("日"), "超过 30 天应显示具体日期，实际：" + text);
        assertFalse(text.contains("前"), "超过 30 天不应再用「N天前」，实际：" + text);
    }
}
