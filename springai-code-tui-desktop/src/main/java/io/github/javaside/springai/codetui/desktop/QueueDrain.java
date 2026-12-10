package io.github.javaside.springai.codetui.desktop;

import io.github.javaside.springai.codetui.agent.state.ConversationState;

/**
 * 排队消息的出队判定。
 *
 * <p>抽成独立类而不是塞进 {@code DesktopController}：控制器依赖 JavaFX（AnimationTimer），
 * 而这条判定是纯逻辑且是「并发回合」事故的唯一闸门，必须能在纯 JVM 里被测。
 */
public final class QueueDrain {

    private QueueDrain() {
    }

    /**
     * 空闲且队列非空时取出一条；否则返回 null。
     *
     * <p>{@code isIdle()} 是唯一闸门：{@code enqueue} 在忙时把消息压进队列，
     * 若这里不判空闲就取，会在回合未结束时再起一个回合。
     */
    public static ConversationState.Queued nextIfReady(ConversationState state) {
        if (state == null || !state.isIdle()) {
            return null;
        }
        return state.pollQueued();
    }
}
