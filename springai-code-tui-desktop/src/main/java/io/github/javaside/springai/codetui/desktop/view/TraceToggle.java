package io.github.javaside.springai.codetui.desktop.view;

/**
 * 追踪面板的显隐决策：纯状态机，让「点同一条消息关掉、点另一条切换」可单测。
 *
 * <p>面板自己不持有显隐逻辑——{@code DesktopLauncher} 管 JavaFX 的 visible/managed，
 * 这里只回答「这次点击是打开还是关闭」。边界：{@link #close()} 后状态清零，
 * 再点同一条消息是打开（符合直觉），不会陷入「点了却关着」的死循环。
 */
public final class TraceToggle {

    public enum Decision {
        OPEN, CLOSE
    }

    private boolean open;
    private long shownTurnId = -1L;

    public Decision click(long turnId) {
        if (open && shownTurnId == turnId) {
            close();
            return Decision.CLOSE;
        }
        open = true;
        shownTurnId = turnId;
        return Decision.OPEN;
    }

    public void close() {
        open = false;
        shownTurnId = -1L;
    }

    public boolean isOpen() {
        return open;
    }

    public long shownTurnId() {
        return shownTurnId;
    }
}
