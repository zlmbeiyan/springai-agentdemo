package io.github.javaside.springai.codetui.agent.state;

import io.github.javaside.springai.codetui.agent.interjection.InterjectionText;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 历史消息 ↔ 追踪存档的配对（{@code HistoryReplay.pairTraceIds}）。
 *
 * <p>现场来自用户实测：重启后重进会话，4 条一模一样的「你是谁」每条都挂着追踪按钮，点哪条都
 * 显示同一轮。原因是追踪存档只覆盖开启追踪之后的回合——历史 8 条消息、磁盘上 5 份存档，
 * 「第 N 条 ↔ 第 N 份」的左对齐配对整体错位，把后来的归档挂到了老消息上。
 *
 * <p>这里的规则是「右对齐 + 用户原文逐位相符」：存档必定对应最近的那些回合，文本校验再兜一层；
 * 任何对不上都退化成「不挂按钮」，绝不猜。
 */
class HistoryReplayPairingTest {

    private static final long T0 = 1_765_824_000_000L;
    private static final long T1 = 1_765_824_100_000L;
    private static final long T2 = 1_765_824_200_000L;
    private static final long T3 = 1_765_824_300_000L;
    private static final long T4 = 1_765_824_400_000L;

    @Test
    @DisplayName("用户现场的形状（8 条历史 / 5 份存档）：每条气泡都配到自己的那一轮")
    void matchesTheReportedIncidentShape() {
        List<Message> history = new java.util.ArrayList<>();
        for (int i = 0; i < 4; i++) {
            history.add(new UserMessage("介绍下自己"));
            history.add(new AssistantMessage("答"));
        }
        for (int i = 0; i < 4; i++) {
            history.add(new UserMessage("你是谁"));
            history.add(new AssistantMessage("答"));
        }

        List<Long> ids = HistoryReplay.pairTraceIds(history, List.of(
                new ReplayTurn(T0, "介绍下自己"),
                new ReplayTurn(T1, "你是谁"),
                new ReplayTurn(T2, "你是谁"),
                new ReplayTurn(T3, "你是谁"),
                new ReplayTurn(T4, "你是谁")));

        assertEquals(List.of(-1L, -1L, -1L, T0, T1, T2, T3, T4), ids,
                "前 3 轮没有存档所以不挂按钮；后 5 轮各挂各的，重样的「你是谁」也不能串");
    }

    @Test
    @DisplayName("老会话：历史比存档多时右对齐，不会把新存档挂到老消息上")
    void pairsRightAlignedWhenHistoryHasTurnsWithoutArchive() {
        // 用户那条会话的形状：4 条老消息里只有后 2 条开了追踪
        List<Message> history = List.of(
                new UserMessage("介绍下自己"), new AssistantMessage("答"),
                new UserMessage("你是谁"), new AssistantMessage("答"),
                new UserMessage("你是谁"), new AssistantMessage("答"),
                new UserMessage("你是谁"), new AssistantMessage("答"));

        List<Long> ids = HistoryReplay.pairTraceIds(history, List.of(
                new ReplayTurn(T0, "你是谁"),
                new ReplayTurn(T1, "你是谁")));

        assertEquals(List.of(-1L, -1L, T0, T1), ids,
                "最后两轮才配得上，前两轮宁可不挂按钮（左对齐会让每条都指向别人的存档）");
    }

    @Test
    @DisplayName("文本对不上就不挂：中间有回合没存档时不猜")
    void mismatchedTextStaysUnpaired() {
        List<Message> history = List.of(
                new UserMessage("问题一"), new AssistantMessage("答"),
                new UserMessage("问题二"), new AssistantMessage("答"),
                new UserMessage("问题三"), new AssistantMessage("答"));

        List<Long> ids = HistoryReplay.pairTraceIds(history, List.of(
                new ReplayTurn(T0, "同名的另一个问题"),      // 对不上
                new ReplayTurn(T1, "问题三")));

        assertEquals(List.of(-1L, -1L, T1), ids, "错位的那一轮退化成没有按钮");
    }

    @Test
    @DisplayName("存档比消息多：多出来的忽略，不多挂也不越界")
    void moreTracesThanTurnsAreIgnored() {
        List<Message> history = List.of(new UserMessage("只有一问"), new AssistantMessage("答"));

        List<Long> ids = HistoryReplay.pairTraceIds(history, List.of(
                new ReplayTurn(T0, "只有一问"),
                new ReplayTurn(T1, "会话里已经没有的问题")));

        assertEquals(List.of(T0), ids);
    }

    @Test
    @DisplayName("插话不占回合位：它不产生新存档，不参与配对")
    void interjectionDoesNotTakeSlot() {
        List<Message> history = List.of(
                new UserMessage("第一问"), new AssistantMessage("答"),
                new UserMessage(InterjectionText.wrap("中途插话")),
                new UserMessage("第二问"), new AssistantMessage("答"));

        List<Long> ids = HistoryReplay.pairTraceIds(history, List.of(
                new ReplayTurn(T0, "第一问"),
                new ReplayTurn(T1, "第二问")));

        assertEquals(List.of(T0, T1), ids, "插话既不给号也不挤占后面的位置");
    }

    @Test
    @DisplayName("存档没记用户原话：不拿顺序硬配")
    void blankArchiveTextIsNotGuessed() {
        List<Message> history = List.of(new UserMessage("问题"), new AssistantMessage("答"));

        assertEquals(List.of(-1L), HistoryReplay.pairTraceIds(history, List.of(new ReplayTurn(T0, ""))));
    }
}
