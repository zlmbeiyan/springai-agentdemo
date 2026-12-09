package io.github.javaside.springai.codetui.desktop;

import io.github.javaside.springai.codetui.agent.seam.ModalRequest;

/**
 * 模态闸门：保证同一时刻只有一个对话框在展示。
 *
 * <p>为什么必须独立于 {@code DesktopSessionBridge}：桥接层管的是「应答恰好一次」，
 * 闸门管的是「弹窗恰好一个」。两者失效方式不同——重复应答会杀掉回合，
 * 重复弹窗会让界面被对话框叠满。
 *
 * <p>只在 FX 线程使用，故不加同步。
 */
public final class ModalGate {

    private ModalRequest current;

    /**
     * 尝试占用闸门。
     *
     * @return true = 可以展示该请求；false = 已有请求在展示，或入参为 null
     */
    public boolean tryAcquire(ModalRequest next) {
        if (next == null || current != null) {
            return false;
        }
        current = next;
        return true;
    }

    public ModalRequest current() {
        return current;
    }

    /** 对话框关闭（无论应答还是被 X 关闭）后必须调用，否则后续请求永远弹不出来。 */
    public void release() {
        current = null;
    }
}
