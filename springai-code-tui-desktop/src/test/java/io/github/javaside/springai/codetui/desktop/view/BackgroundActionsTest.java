package io.github.javaside.springai.codetui.desktop.view;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BackgroundActionsTest {

    @Test
    void killRejectedWithoutAssemblyOrId() {
        assertNotNull(BackgroundActions.killBlocker(false, "t1"), "未装配不能终止任务");
        assertNotNull(BackgroundActions.killBlocker(true, ""), "空 id 不能终止任务");
        assertNotNull(BackgroundActions.killBlocker(true, "   "), "空白 id 不能终止任务");
        assertNull(BackgroundActions.killBlocker(true, "t1"));
    }

    @Test
    void killMessagesDistinguishCompletedAndAccepted() {
        assertTrue(BackgroundActions.killAccepted("t1").contains("t1"), "成功提示应带任务 id");
        assertTrue(BackgroundActions.killRejected("t1").contains("不存在") || BackgroundActions.killRejected("t1").contains("结束"),
                "失败提示要区分『已结束/未知 id』，不能和成功同文案");
    }

    @Test
    void reloadMessageReflectsCount() {
        assertEquals("技能目录已重新扫描，共 0 项。", BackgroundActions.skillsReloaded(0));
        assertEquals("技能目录已重新扫描，共 3 项。", BackgroundActions.skillsReloaded(3));
    }
}
