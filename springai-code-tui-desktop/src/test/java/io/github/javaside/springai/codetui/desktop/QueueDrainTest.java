package io.github.javaside.springai.codetui.desktop;

import io.github.javaside.springai.codetui.agent.state.ConversationState;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 排队消息出队：<b>只在空闲时</b>取。
 *
 * <p>忙时抢跑会造出两个并发回合（第二个 submit 与第一个共享 sessionId），
 * 表现为消息串台、工具结果错配——比「消息多等一会儿」严重得多。
 */
class QueueDrainTest {

    @Test
    void busyTurnDoesNotDrain() {
        ConversationState state = new ConversationState();
        state.onTurnStarted(1L);
        state.enqueue("第二条", null);

        assertNull(QueueDrain.nextIfReady(state), "回合进行中不得出队");
        assertEquals(1, state.queuedCount());
    }

    @Test
    void idleStateDrainsInFifoOrder() {
        ConversationState state = new ConversationState();
        state.enqueue("第一条", null);
        state.enqueue("第二条", "skill-a");

        ConversationState.Queued first = QueueDrain.nextIfReady(state);
        assertEquals("第一条", first.text());

        ConversationState.Queued second = QueueDrain.nextIfReady(state);
        assertEquals("第二条", second.text());
        assertEquals("skill-a", second.skill(), "排队时带的 skill 必须跟着消息走");

        assertNull(QueueDrain.nextIfReady(state), "队列空时返回 null");
    }

    @Test
    void drainsAfterTurnCompletes() {
        ConversationState state = new ConversationState();
        state.onTurnStarted(1L);
        state.enqueue("排队的一条", null);
        assertNull(QueueDrain.nextIfReady(state));

        state.onTurnComplete(1L);

        assertEquals("排队的一条", QueueDrain.nextIfReady(state).text(),
                "回合结束后必须能出队");
    }
}
