package io.github.javaside.springai.codetui.desktop.view;

import io.github.javaside.springai.codetui.agent.hooks.HookDefinition;
import io.github.javaside.springai.codetui.agent.hooks.HookEvent;
import io.github.javaside.springai.codetui.agent.hooks.HookSource;

import java.util.List;

/**
 * 钩子的只读展示：只列事件、matcher、来源与超时。
 *
 * <p>刻意不展示 {@code command()}：脚本正文可能含 token/密码，桌面端把它推到对话流
 * 既会留在屏幕上也会被截图/复制走。看脚本请直接读配置文件——那里本来就是用户自己写的。
 */
public final class HooksView {

    private HooksView() {
    }

    public static String list(List<HookDefinition> hooks, boolean projectTrusted) {
        StringBuilder out = new StringBuilder();
        if (!projectTrusted) {
            out.append("项目层钩子尚未信任。\n");
        }
        if (hooks == null || hooks.isEmpty()) {
            out.append("当前没有配置钩子。");
            return out.toString().stripTrailing();
        }
        out.append("已配置钩子（共 ").append(hooks.size()).append(" 项）：\n");
        for (HookDefinition hook : hooks) {
            out.append("• ").append(hook.event()).append(" / ")
                    .append(sourceLabel(hook.source())).append(" — matcher ")
                    .append(hook.matcher() == null || hook.matcher().isBlank() ? "全部" : hook.matcher())
                    .append("，超时 ").append(hook.timeoutSeconds()).append(" 秒\n");
        }
        return out.toString().stripTrailing();
    }

    /** 失败反馈只报阶段，不回显脚本正文（脚本里可能含凭据）。 */
    public static String executionFailed(HookEvent event) {
        return "钩子执行失败（阶段：" + event + "），请检查配置或查看日志。";
    }

    private static String sourceLabel(HookSource source) {
        return source == HookSource.PROJECT ? "项目" : "用户";
    }
}
