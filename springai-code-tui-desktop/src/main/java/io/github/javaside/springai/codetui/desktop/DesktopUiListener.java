package io.github.javaside.springai.codetui.desktop;

import io.github.javaside.springai.codetui.agent.state.update.UiChangeListener;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * 桌面端的变更通知接收器：<b>只累积脏位，立即返回</b>。
 *
 * <p>回调来自 Agent / Reactor / 工具线程（{@code ConversationState.publish} 在调用线程同步回调），
 * 因此这里绝不能做 JavaFX 操作、不能 {@code Platform.runLater}、更不能阻塞——
 * 流式 token 每 token 一次回调，逐条投递会打爆 FX 事件队列。
 * 真正的渲染由 JavaFX {@code AnimationTimer} 每帧拉取 {@link #takeDirty()} 触发。
 *
 * <p>用 {@code AtomicInteger} 而不是 {@code volatile int}：位或必须原子完成，
 * 否则两个线程同时累积会丢位（丢位等于某类 UI 区域不再刷新）。
 */
public final class DesktopUiListener implements UiChangeListener {

    private final AtomicInteger dirty = new AtomicInteger();

    @Override
    public void onUiChanged(int dirtyBits) {
        if (dirtyBits == 0) {
            return;                      // 无变化：连 CAS 都不必做（no-op 路径不制造内存写）
        }
        dirty.accumulateAndGet(dirtyBits, (a, b) -> a | b);
    }

    /** 取走并清零当前脏位（供渲染帧调用）。 */
    public int takeDirty() {
        return dirty.getAndSet(0);
    }

    /** 是否有待渲染的变化。 */
    public boolean hasDirty() {
        return dirty.get() != 0;
    }
}
