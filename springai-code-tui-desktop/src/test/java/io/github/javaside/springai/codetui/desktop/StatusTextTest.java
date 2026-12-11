package io.github.javaside.springai.codetui.desktop;

import io.github.javaside.springai.codetui.agent.state.ConversationState.Status;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 状态行文本：纯函数，逐条钉死分支。
 *
 * <p>状态行是用户判断「是不是卡住了」的唯一依据，所以「配额等待过期后必须消失」
 * 这类边界比「显示得好看」重要得多。
 */
class StatusTextTest {

    private static final long NOW = 1_000_000L;

    @Test
    void idleShowsReady() {
        assertEquals("就绪", StatusText.format(Status.IDLE, null, null, null, false, 0, NOW));
    }

    @Test
    void runningToolShowsToolName() {
        assertTrue(StatusText.format(Status.RUNNING_TOOL, "Bash", null, null, false, 0, NOW).contains("Bash"));
    }

    @Test
    void runningToolWithoutNameFallsBack() {
        assertEquals("运行工具…", StatusText.format(Status.RUNNING_TOOL, null, null, null, false, 0, NOW));
    }

    @Test
    void retryShowsLabel() {
        String text = StatusText.format(Status.RETRYING, null, "第 2 次", null, false, 0, NOW);
        assertTrue(text.contains("第 2 次"), text);
    }

    @Test
    void quotaWaitRoundsUpToSeconds() {
        String text = StatusText.format(Status.THINKING, null, null, NOW + 12_400, false, 0, NOW);
        assertTrue(text.contains("12s"), text);
    }

    @Test
    void expiredQuotaWaitIsHidden() {
        String text = StatusText.format(Status.THINKING, null, null, NOW - 1, false, 0, NOW);
        assertFalse(text.contains("配额"), "已过期的等待必须消失：" + text);
    }

    @Test
    void compactingIsAppended() {
        String text = StatusText.format(Status.THINKING, null, null, null, true, 0, NOW);
        assertTrue(text.contains("压缩"), text);
    }

    @Test
    void backgroundCountIsAppendedOnlyWhenPositive() {
        assertTrue(StatusText.format(Status.THINKING, null, null, null, false, 2, NOW).contains("2 个后台"));
        assertFalse(StatusText.format(Status.THINKING, null, null, null, false, 0, NOW).contains("后台"));
    }

    @Test
    void extrasJoinWithSeparator() {
        String text = StatusText.format(Status.THINKING, null, null, null, true, 1, NOW);
        assertTrue(text.contains(" · "), "多个附加信息应可读地分隔：" + text);
    }
}
