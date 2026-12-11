package io.github.javaside.springai.codetui.desktop.view;

/**
 * 会话操作的前置条件与提示文案：从 {@link DesktopController} 抽出来做纯函数单测。
 *
 * <p>返回 null 表示允许执行，非 null 是给用户看的拒绝原因——用一个返回值同时表达
 * 「能不能做」和「为什么不能」，避免 controller 里条件与提示两处写歪。
 */
public final class SessionActions {

    private SessionActions() {
    }

    public static String forkBlocker(boolean assembled, boolean hasSession) {
        if (!assembled) {
            return "模型尚未装配完成，暂时无法分叉会话。";
        }
        if (!hasSession) {
            return "当前没有可分叉的会话。";
        }
        return null;
    }

    public static String compactBlocker(boolean assembled, boolean idle) {
        if (!assembled) {
            return "模型尚未装配完成，暂时无法压缩会话。";
        }
        if (!idle) {
            return "当前回合尚未结束，暂不能手动压缩。";
        }
        return null;
    }

    public static String forkCancelled() {
        return "已取消分叉会话。";
    }

    public static String forkFailed() {
        return "分叉会话失败，请稍后重试。";
    }

    public static String compactRequested() {
        return "已请求手动压缩，完成后会提示结果。";
    }
}
