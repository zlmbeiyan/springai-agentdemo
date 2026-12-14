package io.github.javaside.springai.codetui.desktop;

import io.github.javaside.springai.codetui.agent.state.ConversationState.OutputLine;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * 用户行换号的判定（{@code DesktopController.TraceRetag}）。
 *
 * <p>气泡的 {@code data-turn-id} 必须等于追踪存档的文件名（traceId），否则点历史气泡读不到文件。
 * 但核心只会在 USER 行上填自己的进程内回合号（{@code CodingAgent.activeTurnId}），
 * 所以桌面端要在 drain 时把它换掉。
 *
 * <p>判据是「号是不是 traceId」：存档名由 {@code TraceStore} 统一保证是 traceId（老档读取时迁移），
 * 于是「大号 ⇒ 回放行、小号 ⇒ 本回合」是键空间的不变量。曾经用「本次回放用过的号集合」做判据，
 * 集合一旦没填上就会把整批历史行改成当前回合的号——用户实测：4 条相同的消息点开都是同一轮。
 */
class DesktopControllerTraceTagTest {

    private static final long TRACE_ID = 1_765_824_000_123L;

    @Test
    @DisplayName("本回合的用户行换成 traceId，其它行一律不动")
    void retagsOnlyCurrentTurnUserLine() {
        var user = new OutputLine("› 你好", OutputLine.Kind.USER, null, null, 7L);
        var answer = new OutputLine("答", OutputLine.Kind.ASSISTANT);
        var promptless = new OutputLine("› 旧消息", OutputLine.Kind.USER);   // 没有回合归属

        var out = DesktopController.TraceRetag.apply(List.of(user, answer, promptless), TRACE_ID);

        assertEquals(TRACE_ID, out.get(0).turnId(), "气泡要带存档键，否则点开的是别人的回合");
        assertEquals(-1L, out.get(1).turnId(), "助手正文不属于任何回合");
        assertEquals(-1L, out.get(2).turnId(), "本来就没有回合归属的行不该被认领");
        assertEquals("› 你好", out.get(0).text(), "只换号，不动文本");
    }

    @Test
    @DisplayName("回放行已经是 traceId：原样放过，不能改成本回合的号")
    void leavesReplayedLinesAlone() {
        var replayed = new OutputLine("› 旧问题", OutputLine.Kind.USER, null, null, 1_700_000_000_000L);

        var out = DesktopController.TraceRetag.apply(List.of(replayed), TRACE_ID);

        assertEquals(1_700_000_000_000L, out.get(0).turnId(), "改了就会挂到本回合的存档上");
    }

    @Test
    @DisplayName("没有 traceId（还没开回合）或没有可换的行：原样返回同一份列表，不复制")
    void leavesUntouchedWhenNothingToRetag() {
        List<OutputLine> user = List.of(new OutputLine("› 你好", OutputLine.Kind.USER, null, null, 7L));
        List<OutputLine> plain = List.of(new OutputLine("答", OutputLine.Kind.ASSISTANT));

        assertSame(user, DesktopController.TraceRetag.apply(user, -1L));
        assertSame(plain, DesktopController.TraceRetag.apply(plain, TRACE_ID));
    }
}
