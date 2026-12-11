package io.github.javaside.springai.codetui.desktop.view;

import io.github.javaside.springai.codetui.agent.session.ContextStats;
import io.github.javaside.springai.codetui.agent.skill.SkillInfo;
import io.github.javaside.springai.codetui.agent.state.ConversationState.BackgroundStatus;
import io.github.javaside.springai.codetui.agent.state.ConversationState.BackgroundView;

import java.util.List;
import java.util.Locale;

/**
 * 只读命令的展示文本生成：从 {@link DesktopController} 的字符串拼接里抽出来，便于无 JavaFX 单测覆盖
 * 未装配、空数据与长列表。总数行放在最前——列表长时用户先看到规模，而不是逐行数行。
 */
public final class ReadOnlyViews {

    private ReadOnlyViews() {
    }

    public static String context(ContextStats stats) {
        if (stats == null) {
            return "模型尚未装配完成，暂时无法查看上下文用量。";
        }
        ContextStats.TokenBreakdown tokens = stats.tokens();
        StringBuilder out = new StringBuilder();
        out.append("上下文用量（估算）：\n");
        out.append("• 总计 ").append(num(stats.perTurnTokens())).append(" tokens（会话消息 ")
                .append(num(stats.estimatedTokens())).append(" + 系统提示词 ")
                .append(num(stats.systemPromptTokens())).append("）\n");
        out.append("• 分类：系统 ").append(num(tokens.systemTokens())).append(" / 用户 ")
                .append(num(tokens.userTokens())).append(" / 助手 ")
                .append(num(tokens.assistantTokens())).append(" / 工具 ")
                .append(num(tokens.toolTokens())).append("\n");
        out.append("• 事件 ").append(stats.events()).append("（用户 ").append(stats.userEvents())
                .append("，助手 ").append(stats.assistantEvents()).append("，工具 ").append(stats.toolEvents())
                .append("，其他 ").append(stats.otherEvents()).append("）\n");
        out.append("• 窗口 ").append(num(stats.contextWindow()))
                .append("，自动压缩阈值 ").append(num(stats.tokenThreshold()))
                .append("，保留最近 ").append(stats.autoKeepEvents()).append(" / ").append(stats.manualKeepEvents())
                .append(" 条\n");
        out.append("• 视觉图片 ").append(stats.visionImages()).append(" 张 / ")
                .append(num(stats.visionTokens())).append(" tokens；缓存读 ")
                .append(num(stats.cacheReadTokens())).append(" tokens").append("，命中 ")
                .append(stats.cacheHitPercent() == null ? "—" : stats.cacheHitPercent() + "%")
                .append("\n");
        return out.toString().stripTrailing();
    }

    public static String skills(List<SkillInfo> skills) {
        if (skills == null || skills.isEmpty()) {
            return "当前未发现可用技能。";
        }
        StringBuilder out = new StringBuilder("可用技能（共 " + skills.size() + " 项）：\n");
        for (SkillInfo skill : skills) {
            out.append("• ").append(skill.name()).append(" — ").append(skill.description())
                    .append("（").append(skill.source()).append("）\n");
        }
        return out.toString().stripTrailing();
    }

    public static String tasks(List<BackgroundView> tasks, long nowMillis) {
        if (tasks == null || tasks.isEmpty()) {
            return "当前没有后台任务。";
        }
        StringBuilder out = new StringBuilder("后台任务（共 " + tasks.size() + " 项）：\n");
        for (BackgroundView task : tasks) {
            out.append("• ").append(task.taskId()).append(" ").append(task.agentName())
                    .append(" [").append(statusLabel(task.status())).append("] ")
                    .append(duration(task, nowMillis))
                    .append(" — ").append(task.description());
            String summary = firstLine(task.result());
            if (!summary.isEmpty()) {
                out.append("；结果：").append(summary);
            }
            out.append("\n");
        }
        return out.toString().stripTrailing();
    }

    private static String statusLabel(BackgroundStatus status) {
        return switch (status) {
            case RUNNING -> "运行中";
            case DONE -> "已完成";
            case FAILED -> "失败";
            case KILLED -> "已终止";
        };
    }

    private static String duration(BackgroundView task, long nowMillis) {
        long end = task.finishedAt() == 0L ? nowMillis : task.finishedAt();
        double seconds = Math.max(0L, end - task.startedAt()) / 1000.0;
        return String.format(Locale.ROOT, "%.1f 秒", seconds);
    }

    /** 结果摘要只取首行：多行正文会撑爆对话流，详情保留在状态镜像的 result 里。 */
    private static String firstLine(String result) {
        if (result == null || result.isBlank()) {
            return "";
        }
        String line = result.strip().lines().findFirst().orElse("").strip();
        return line.length() <= 120 ? line : line.substring(0, 120) + "…";
    }

    private static String num(long value) {
        return String.format(Locale.ROOT, "%,d", value);
    }
}
