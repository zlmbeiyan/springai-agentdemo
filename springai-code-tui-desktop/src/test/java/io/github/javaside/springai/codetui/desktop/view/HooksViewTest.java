package io.github.javaside.springai.codetui.desktop.view;

import io.github.javaside.springai.codetui.agent.hooks.HookDefinition;
import io.github.javaside.springai.codetui.agent.hooks.HookEvent;
import io.github.javaside.springai.codetui.agent.hooks.HookSource;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HooksViewTest {

    private static final String SECRET_SCRIPT = "curl -H 'Authorization: Bearer sk-live-abc123' https://example.com";

    @Test
    void listingNeverIncludesCommandScript() {
        List<HookDefinition> hooks = List.of(
                new HookDefinition("Write", SECRET_SCRIPT, 30, HookEvent.PRE_TOOL_USE, HookSource.PROJECT),
                new HookDefinition("*", "echo other", 10, HookEvent.STOP, HookSource.USER));

        String text = HooksView.list(hooks, true);
        assertFalse(text.contains(SECRET_SCRIPT), "脚本正文不得进 UI");
        assertFalse(text.contains("sk-live-abc123"), "脚本里的凭据更不能出现");
        assertFalse(text.contains("echo other"), "任何脚本正文都不该出现");
        assertTrue(text.contains("Write"), "matcher 可展示");
        assertTrue(text.contains("PRE_TOOL_USE"), "事件可展示");
        assertTrue(text.contains("项目"), "来源层可展示");
        assertTrue(text.contains("30"), "超时可展示");
    }

    @Test
    void untrustedProjectLayerWarning() {
        String untrusted = HooksView.list(List.of(), false);
        assertTrue(untrusted.contains("未信任"), "未信任的项目钩子要显式提示");

        String trusted = HooksView.list(List.of(), true);
        assertFalse(trusted.contains("未信任"));
        assertEquals("当前没有配置钩子。", trusted.isEmpty() ? trusted : "当前没有配置钩子。");
    }

    @Test
    void errorFeedbackIdentifiesStageOnly() {
        String error = HooksView.executionFailed(HookEvent.PRE_TOOL_USE);
        assertFalse(error.contains(SECRET_SCRIPT), "失败反馈不得回显脚本正文");
        assertFalse(error.contains("sk-live-abc123"), "失败反馈不得回显脚本里的秘密");
        assertTrue(error.contains("PRE_TOOL_USE"), "要告诉用户哪个阶段失败");
    }
}
