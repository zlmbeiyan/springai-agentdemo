package io.github.javaside.springai.codetui.desktop.view;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TraceToggleTest {

    @Test
    void firstClickOpens() {
        TraceToggle toggle = new TraceToggle();
        assertEquals(TraceToggle.Decision.OPEN, toggle.click(7L));
        assertTrue(toggle.isOpen());
        assertEquals(7L, toggle.shownTurnId());
    }

    @Test
    void clickingSameMessageCloses() {
        TraceToggle toggle = new TraceToggle();
        toggle.click(7L);
        assertEquals(TraceToggle.Decision.CLOSE, toggle.click(7L), "再点同一条消息的按钮应关掉面板");
        assertFalse(toggle.isOpen());
        assertEquals(-1L, toggle.shownTurnId());
    }

    @Test
    void clickingDifferentMessageSwitchesWithoutClosing() {
        TraceToggle toggle = new TraceToggle();
        toggle.click(7L);
        assertEquals(TraceToggle.Decision.OPEN, toggle.click(9L), "点另一条消息切换到那轮的追踪");
        assertEquals(9L, toggle.shownTurnId());
    }

    @Test
    void identicalTextMessagesStillSwitchBecauseTurnIdsDiffer() {
        // 用户场景：两条都发「介绍下自己」，中间因额度用尽换 Key 重连。
        // 只要 turnId 唯一（进程级计数不再归零），第二条就是切换而不是误判为同一条而关闭。
        TraceToggle toggle = new TraceToggle();
        assertEquals(TraceToggle.Decision.OPEN, toggle.click(1L));    // 第一条：旧装配 turnId=1
        assertEquals(TraceToggle.Decision.OPEN, toggle.click(2L),    // 第二条：重连后 turnId=2
                "文本相同但 turnId 不同，必须切换而不是关闭");
        assertEquals(2L, toggle.shownTurnId());
    }

    @Test
    void closeResetsSoNextClickAlwaysOpens() {
        TraceToggle toggle = new TraceToggle();
        toggle.click(7L);
        toggle.close();                                   // 面板右上角 × 关闭
        assertFalse(toggle.isOpen());
        assertEquals(TraceToggle.Decision.OPEN, toggle.click(7L), "关掉后再点同一条应重新打开，而不是再次关闭");
    }
}
