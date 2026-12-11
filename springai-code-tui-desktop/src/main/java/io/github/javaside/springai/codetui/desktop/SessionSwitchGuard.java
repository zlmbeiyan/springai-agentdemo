package io.github.javaside.springai.codetui.desktop;

import io.github.javaside.springai.codetui.agent.state.ConversationState;

/**
 * 会话切换守卫：换 sessionId 之前先取消旧回合。
 *
 * <p>为什么必须抽出来：{@code cancelCurrent()} 除了停回合，还负责<b>排空模态队列</b>
 * （唤醒全部阻塞的工具线程）。漏掉这一步就换会话，旧工具线程会永久 park，
 * 而它们的迟到事件还会写进新会话的状态机——表现为「新会话里冒出上一个会话的工具卡片」。
 */
public final class SessionSwitchGuard {

    private SessionSwitchGuard() {
    }

    /**
     * 若旧回合在跑则取消。
     *
     * @return true = 取消了一个进行中的回合；false = 本来就是空闲
     */
    public static boolean cancelRunningTurn(ConversationState state) {
        if (state == null || state.isIdle()) {
            return false;
        }
        state.cancelCurrent();
        return true;
    }
}
