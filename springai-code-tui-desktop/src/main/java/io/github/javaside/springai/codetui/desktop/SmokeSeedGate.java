package io.github.javaside.springai.codetui.desktop;

/**
 * 冒烟种子灌入闸门：种子只在「已请求 且 装配已落定」后灌入，且只灌一次。
 *
 * <p>为什么需要闸门：种子原先在 {@code assembleAsync} 之后立刻灌，但装配是异步的。
 * 装配落定时 {@code attach → resetViewForSession → conversation.clear()} 会把刚灌的种子整体清掉，
 * 新会话又没有历史可回放——冒烟里「渲染块数」于是只剩一条「已连接模型」提示。
 * 灌入必须排在清屏之后，而清屏何时发生只有装配链路知道，所以把时机交给两路事件：
 * {@link #request()} 表示「这是冒烟运行，要种子」，{@link #settle()} 表示「装配已落定、
 * 清屏窗口已过」。两路事件的先后不重要（无 key / 装配失败时落定甚至早于请求），先到的那路
 * 只记状态，后到的那路触发灌入。
 *
 * <p>非线程安全：两路事件都在 JavaFX Application Thread 调用（请求在启动时，落定在
 * {@code Platform.runLater} 里），不涉及后台线程。
 */
final class SmokeSeedGate {

    private final Runnable seed;
    private boolean requested;
    private boolean settled;
    private boolean seeded;

    SmokeSeedGate(Runnable seed) {
        this.seed = seed;
    }

    /** 标记「这是冒烟运行，需要种子」。 */
    void request() {
        requested = true;
        maybeSeed();
    }

    /** 装配已落定（成功 / 无 key / 失败都算）：此后不会再有针对本次装配的清屏。 */
    void settle() {
        settled = true;
        maybeSeed();
    }

    /**
     * 切会话后重新武装：清掉「已灌」标记，让下一轮装配落定时能再灌一次。
     *
     * <p>不在这里直接 request：由调用方在切会话时显式 {@code reset()} + {@code request()}，
     * 顺序与启动时一致，先到的那路仍只记状态。
     */
    void reset() {
        seeded = false;
    }

    boolean seeded() {
        return seeded;
    }

    private void maybeSeed() {
        if (requested && settled && !seeded) {
            seeded = true;
            seed.run();
        }
    }
}
