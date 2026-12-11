package io.github.javaside.springai.codetui.desktop;

import io.github.javaside.springai.codetui.agent.state.ConversationState.OutputLine;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 思考过程存档：写入按回合编号、读取保持顺序、注入只在轮次对得上时才动。
 *
 * <p>「对不上就不插」是这里最要紧的一条：历史重放是线性行列表，
 * 一旦把 A 轮的思考挂到 B 轮头上，用户看到的是一条<b>看似合理但错误</b>的记录——
 * 比看不到更糟。
 */
class ReasoningLogTest {

    @Test
    @DisplayName("写入两轮再读回：按回合顺序返回，空内容也占一个回合位")
    void savesAndLoadsInTurnOrder(@TempDir Path root) {
        ReasoningLog.save(root, "s1", "第一轮的想法");
        ReasoningLog.save(root, "s1", "");
        ReasoningLog.save(root, "s1", "第三轮的想法");

        assertEquals(List.of("第一轮的想法", "", "第三轮的想法"), ReasoningLog.load(root, "s1"));
    }

    @Test
    @DisplayName("会话之间互不干扰")
    void sessionsAreIsolated(@TempDir Path root) {
        ReasoningLog.save(root, "s1", "A");
        ReasoningLog.save(root, "s2", "B");

        assertEquals(List.of("A"), ReasoningLog.load(root, "s1"));
        assertEquals(List.of("B"), ReasoningLog.load(root, "s2"));
    }

    @Test
    @DisplayName("注入位置：每轮用户消息之后、该轮内容之前")
    void injectsAfterEachUserLine() {
        List<OutputLine> lines = List.of(
                new OutputLine("› 问题一", OutputLine.Kind.USER),
                new OutputLine("", OutputLine.Kind.ASSISTANT),
                new OutputLine("答案一", OutputLine.Kind.ASSISTANT),
                new OutputLine("› 问题二", OutputLine.Kind.USER),
                new OutputLine("答案二", OutputLine.Kind.ASSISTANT));

        List<OutputLine> merged = ReasoningLog.inject(lines, List.of("想法一", "想法二"));

        assertEquals(7, merged.size());
        assertEquals(OutputLine.Kind.THINKING, merged.get(1).kind(), "思考必须排在该轮内容之前");
        assertEquals("想法一", merged.get(1).text());
        assertEquals(OutputLine.Kind.ASSISTANT, merged.get(2).kind(), "原行顺序不变");
        assertEquals(OutputLine.Kind.THINKING, merged.get(5).kind());
        assertEquals("想法二", merged.get(5).text());
    }

    @Test
    @DisplayName("轮数对不上：原样返回，绝不猜测性插入")
    void mismatchedTurnsAreNotInjected() {
        List<OutputLine> lines = List.of(
                new OutputLine("› 问题一", OutputLine.Kind.USER),
                new OutputLine("答案一", OutputLine.Kind.ASSISTANT));

        List<OutputLine> merged = ReasoningLog.inject(lines, List.of("想法一", "想法二"));

        assertSame(lines, merged, "对不上就该一条都不动");
        assertTrue(merged.stream().noneMatch(l -> l.kind() == OutputLine.Kind.THINKING));
    }

    @Test
    @DisplayName("某轮没有思考（空串）→ 那一轮不插块，其它轮照插")
    void blankTurnSkipsOnlyThatBlock() {
        List<OutputLine> lines = List.of(
                new OutputLine("› 问题一", OutputLine.Kind.USER),
                new OutputLine("› 问题二", OutputLine.Kind.USER));

        List<OutputLine> merged = ReasoningLog.inject(lines, List.of("", "想法二"));

        assertEquals(3, merged.size(), "空思考不占块：" + merged);
        assertEquals(OutputLine.Kind.THINKING, merged.get(2).kind());
    }
}
