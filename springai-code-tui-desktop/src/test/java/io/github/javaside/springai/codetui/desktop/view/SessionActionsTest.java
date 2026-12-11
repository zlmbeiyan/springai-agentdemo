package io.github.javaside.springai.codetui.desktop.view;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SessionActionsTest {

    @Test
    void forkRequiresAssemblyAndSession() {
        assertNotNull(SessionActions.forkBlocker(false, false), "未装配不能分叉");
        assertNotNull(SessionActions.forkBlocker(true, false), "无会话 id 不能分叉");
        assertNull(SessionActions.forkBlocker(true, true), "装配完成且有会话才能分叉");
        assertTrue(SessionActions.forkBlocker(false, false).contains("装配"));
        assertTrue(SessionActions.forkBlocker(true, false).contains("会话"));
    }

    @Test
    void compactRequiresAssemblyAndIdle() {
        assertNotNull(SessionActions.compactBlocker(false, true), "未装配不能压缩");
        assertNotNull(SessionActions.compactBlocker(true, false), "忙时不能压缩");
        assertNull(SessionActions.compactBlocker(true, true), "空闲且装配后可以压缩");
        assertTrue(SessionActions.compactBlocker(false, true).contains("装配"));
        assertTrue(SessionActions.compactBlocker(true, false).contains("回合"));
    }

    @Test
    void resultMessagesAreUserReadable() {
        assertTrue(SessionActions.forkCancelled().contains("取消"));
        assertTrue(SessionActions.forkFailed().contains("失败"));
        assertTrue(SessionActions.compactRequested().contains("压缩"));
        assertFalse(SessionActions.compactRequested().contains("模型"), "提示不应暗示已压缩完成");
    }
}
