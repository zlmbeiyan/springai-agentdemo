package io.github.javaside.springai.codetui.desktop;

import io.github.javaside.springai.codetui.agent.seam.PlanOutcome;
import io.github.javaside.springai.codetui.agent.seam.PlanRequest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 模态闸门：同一时刻只允许一个对话框。
 *
 * <p>没有闸门时，{@code AnimationTimer} 每帧都会 {@code peekModal()} 到同一条请求并重复弹窗
 * （一帧 60 次），用户会看到对话框无限叠层。
 */
class ModalGateTest {

    private static PlanRequest request(String plan) {
        return new PlanRequest(1L, plan, (outcome, feedback) -> { });
    }

    @Test
    void acquiresFirstAndRejectsSecond() {
        ModalGate gate = new ModalGate();
        PlanRequest first = request("计划 A");
        PlanRequest second = request("计划 B");

        assertTrue(gate.tryAcquire(first), "首个请求应可展示");
        assertFalse(gate.tryAcquire(second), "已有一个在展示时不得再弹");
        assertSame(first, gate.current());
    }

    @Test
    void releaseAllowsNext() {
        ModalGate gate = new ModalGate();
        PlanRequest first = request("计划 A");
        PlanRequest second = request("计划 B");

        gate.tryAcquire(first);
        gate.release();

        assertNull(gate.current());
        assertTrue(gate.tryAcquire(second));
    }

    @Test
    void nullIsRejected() {
        ModalGate gate = new ModalGate();
        assertFalse(gate.tryAcquire(null));
        assertNull(gate.current());
    }

    @Test
    void reAcquiringSameInstanceIsRejectedWhileShowing() {
        ModalGate gate = new ModalGate();
        PlanRequest same = request("计划 A");

        assertTrue(gate.tryAcquire(same));
        assertFalse(gate.tryAcquire(same), "同一请求在展示期间也不得重复弹窗");
    }

    @Test
    void outcomeValuesAreAvailableForButtonMapping() {
        // 按钮 → 结果 的映射是编译期约束：这里钉住枚举常量名，改名会在这里断掉
        assertTrue(PlanOutcome.valueOf("APPROVE_ACCEPT_EDITS") != null);
        assertTrue(PlanOutcome.valueOf("KEEP_PLANNING") != null);
    }
}
