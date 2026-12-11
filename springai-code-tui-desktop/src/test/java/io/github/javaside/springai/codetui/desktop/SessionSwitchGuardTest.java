package io.github.javaside.springai.codetui.desktop;

import io.github.javaside.springai.codetui.agent.seam.PlanRequest;
import io.github.javaside.springai.codetui.agent.state.ConversationState;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 切换/新建会话前的守卫：旧回合必须先被取消。
 *
 * <p>不取消直接换 sessionId，旧回合的工具线程仍会在新会话的 {@code ConversationState} 上写事件，
 * 表现为「新会话里冒出上一个会话的工具卡片」，且旧 agent 永远不会释放。
 */
class SessionSwitchGuardTest {

    @Test
    void idleStateNeedsNoCancel() {
        ConversationState state = new ConversationState();
        assertFalse(SessionSwitchGuard.cancelRunningTurn(state), "空闲时不应误报有回合在跑");
    }

    @Test
    void busyStateIsCancelled() {
        ConversationState state = new ConversationState();
        state.onTurnStarted(1L);

        assertTrue(SessionSwitchGuard.cancelRunningTurn(state));
        assertTrue(state.isIdle(), "取消后必须回到 IDLE，否则新会话的输入会被判为忙碌而排队");
    }

    @Test
    void pendingModalIsDrainedOnCancel() {
        ConversationState state = new ConversationState();
        state.onTurnStarted(1L);
        state.onPlanSubmitted(1L, new PlanRequest(1L, "计划", (outcome, feedback) -> { }));
        assertTrue(state.hasModal());

        SessionSwitchGuard.cancelRunningTurn(state);

        assertFalse(state.hasModal(), "旧会话的待审批请求必须排空，否则工具线程永久 park");
        assertTrue(state.isIdle());
    }

    @Test
    void cancelIsIdempotent() {
        ConversationState state = new ConversationState();
        state.onTurnStarted(1L);

        assertTrue(SessionSwitchGuard.cancelRunningTurn(state));
        assertFalse(SessionSwitchGuard.cancelRunningTurn(state), "已空闲时再次调用不应报忙");
    }
}
