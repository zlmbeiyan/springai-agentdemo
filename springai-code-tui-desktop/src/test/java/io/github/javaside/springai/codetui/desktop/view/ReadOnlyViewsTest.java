package io.github.javaside.springai.codetui.desktop.view;

import io.github.javaside.springai.codetui.agent.session.ContextStats;
import io.github.javaside.springai.codetui.agent.skill.SkillInfo;
import io.github.javaside.springai.codetui.agent.state.ConversationState.BackgroundStatus;
import io.github.javaside.springai.codetui.agent.state.ConversationState.BackgroundView;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ReadOnlyViewsTest {

    @Test
    void contextShowsTokenBreakdownAndCompressionState() {
        ContextStats stats = new ContextStats(
                10, 3, 4, 2, 1,
                5000L, 8000L, 128000L,
                20, 30, 2, 1500L,
                3000L, 6000L, 50,
                new ContextStats.TokenBreakdown(100L, 2000L, 1500L, 1400L),
                700L);

        String text = ReadOnlyViews.context(stats);
        assertTrue(text.contains("5,700"), "总数应含系统提示词（perTurnTokens），不是只看会话消息");
        assertTrue(text.contains("5,000") && text.contains("700"), "应分别列出会话消息与系统提示词");
        assertTrue(text.contains("用户 2,000") && text.contains("助手 1,500"), "应按类型分桶展示");
        assertTrue(text.contains("10") || text.contains("事件"), "应含事件分类");
        assertTrue(text.contains("128,000"), "应含上下文窗口");
        assertTrue(text.contains("8,000"), "应含压缩阈值");
        assertTrue(text.contains("50%"), "应含缓存命中率");
        assertTrue(text.contains("2 张") || text.contains("1,500"), "应含视觉 token 信息");
    }

    @Test
    void contextHandlesNullStats() {
        assertEquals("模型尚未装配完成，暂时无法查看上下文用量。", ReadOnlyViews.context(null));
    }

    @Test
    void skillsEmptyAndLongList() {
        assertEquals("当前未发现可用技能。", ReadOnlyViews.skills(List.of()));

        List<SkillInfo> many = java.util.stream.IntStream.range(0, 120)
                .mapToObj(i -> new SkillInfo("skill-" + i, "描述 " + i, "项目"))
                .toList();
        String text = ReadOnlyViews.skills(many);
        assertTrue(text.contains("共 120 项"), "长列表应给出总数，避免用户数行数");
        assertTrue(text.contains("skill-0") && text.contains("skill-119"), "首尾技能都要在列表里");
        assertTrue(text.contains("项目"), "应显示来源层");
    }

    @Test
    void tasksShowDurationAndResultSummary() {
        long now = 20_000L;
        List<BackgroundView> tasks = List.of(
                new BackgroundView("t1", "扫码", "扫描代码", BackgroundStatus.RUNNING,
                        "Read", 15_000L, 0L, "", "deepseek"),
                new BackgroundView("t2", "测试", "跑全量测试", BackgroundStatus.DONE,
                        "", 5_000L, 9_500L, "Tests run: 42, Failures: 0\n第二行细节", "glm"),
                new BackgroundView("t3", "诊断", "查错误", BackgroundStatus.FAILED,
                        "", 1_000L, 3_000L, "", "qwen"));

        String text = ReadOnlyViews.tasks(tasks, now);
        assertTrue(text.contains("共 3 项"), "长列表给总数");
        assertTrue(text.contains("运行中"), "应含运行中任务");
        assertTrue(text.contains("4.5 秒"), "已完成任务应含耗时（9.5s - 5s）");
        assertTrue(text.contains("5.0 秒"), "运行任务应含已运行时长（20s - 15s）");
        assertTrue(text.contains("Tests run: 42"), "应含结果摘要首行");
        assertFalse(text.contains("第二行细节"), "结果摘要只取首行，避免刷屏");
        assertTrue(text.contains("失败"), "失败状态要可见");
    }

    @Test
    void tasksEmpty() {
        assertEquals("当前没有后台任务。", ReadOnlyViews.tasks(List.of(), 1000L));
    }
}
