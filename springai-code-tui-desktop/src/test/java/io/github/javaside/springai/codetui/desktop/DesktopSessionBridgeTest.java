package io.github.javaside.springai.codetui.desktop;

import io.github.javaside.springai.codetui.agent.seam.ModalRequest;
import io.github.javaside.springai.codetui.agent.seam.PlanOutcome;
import io.github.javaside.springai.codetui.agent.seam.PlanRequest;
import io.github.javaside.springai.codetui.agent.state.ConversationState;
import io.github.javaside.springai.codetui.agent.state.ConversationState.OutputLine;
import org.junit.jupiter.api.Test;
import reactor.core.Disposable;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 桌面端桥接层：脏位累积、输出取用、忙闲分流、模态恰好一次。
 *
 * <p>全部用真实 {@link ConversationState}（无参构造，不依赖 JavaFX）——这是本设计能复用它作
 * ViewModel 的直接证据，也让桥接层能在纯 JVM 里被测。
 */
class DesktopSessionBridgeTest {

    private final ConversationState state = new ConversationState();

    private static Disposable noopDisposable() {
        return () -> { };
    }

    @Test
    void dirtyBitsAccumulateAndTakeClearsThem() {
        DesktopUiListener listener = new DesktopUiListener();

        listener.onUiChanged(1);
        listener.onUiChanged(4);

        assertEquals(5, listener.takeDirty(), "脏位应按位或累积");
        assertEquals(0, listener.takeDirty(), "取走后必须清零");
        assertFalse(listener.hasDirty());
    }

    @Test
    void drainOutputReturnsPendingLinesAndEmptiesQueue() {
        state.pushInfo("第一行");
        state.pushInfo("第二行");
        DesktopSessionBridge bridge = new DesktopSessionBridge(state, text -> noopDisposable());

        List<OutputLine> lines = bridge.drainOutput();

        assertEquals(2, lines.size());
        assertEquals("第一行", lines.get(0).text());
        assertTrue(bridge.drainOutput().isEmpty(), "drain 后队列应为空");
    }

    @Test
    void submitWhenIdleGoesToAgent() {
        AtomicInteger submits = new AtomicInteger();
        DesktopSessionBridge bridge = new DesktopSessionBridge(state, text -> {
            submits.incrementAndGet();
            return noopDisposable();
        });

        assertTrue(bridge.submitOrEnqueue("你好", null), "空闲时应直接提交");
        assertEquals(1, submits.get());
        assertEquals(0, state.queuedCount(), "空闲时不应进入排队");
    }

    @Test
    void submitWhenBusyIsQueuedInsteadOfSent() {
        AtomicInteger submits = new AtomicInteger();
        DesktopSessionBridge bridge = new DesktopSessionBridge(state, text -> {
            submits.incrementAndGet();
            return noopDisposable();
        });
        state.onTurnStarted(1L);                       // 进入忙态（THINKING）

        assertFalse(bridge.submitOrEnqueue("插一句", null), "忙时应排队而非提交");
        assertEquals(0, submits.get(), "忙时不得直接 submit");
        assertEquals(1, state.queuedCount());
    }

    @Test
    void modalIsAnsweredAndRemovedExactlyOnce() {
        AtomicInteger responds = new AtomicInteger();
        PlanRequest request = new PlanRequest(1L, "计划正文",
                (outcome, feedback) -> responds.incrementAndGet());
        state.onTurnStarted(1L);                       // 设置 acceptingTurnId，否则按迟到 CANCEL
        state.onPlanSubmitted(1L, request);
        assertTrue(state.hasModal(), "计划请求应已入队");

        DesktopSessionBridge bridge = new DesktopSessionBridge(state, text -> noopDisposable());
        ModalRequest peeked = bridge.nextModal();
        assertSame(request, peeked);
        assertNotNull(peeked);

        bridge.answerModal(peeked, r -> ((PlanRequest) r).responder()
                .respond(PlanOutcome.APPROVE_DEFAULT, ""));
        assertEquals(1, responds.get(), "应答必须恰好一次");
        assertFalse(state.hasModal(), "应答后必须移出队列");

        // 二次应答同一请求：不得再次唤醒工具线程（一次性应答口的纪律）
        bridge.answerModal(peeked, r -> ((PlanRequest) r).responder()
                .respond(PlanOutcome.APPROVE_DEFAULT, ""));
        assertEquals(1, responds.get(), "同一请求第二次应答必须被忽略");
    }

    @Test
    void nextModalReturnsNullWhenQueueEmpty() {
        DesktopSessionBridge bridge = new DesktopSessionBridge(state, text -> noopDisposable());
        assertNull(bridge.nextModal());
    }
}
