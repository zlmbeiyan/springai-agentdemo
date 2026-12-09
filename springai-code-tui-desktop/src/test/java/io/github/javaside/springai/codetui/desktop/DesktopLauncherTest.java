package io.github.javaside.springai.codetui.desktop;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 启动器的纯函数部分与依赖可见性。
 *
 * <p>不启动 JavaFX 窗口（无头/CI 环境下会失败）：窗口本身由 `--smoke` 参数做手工冒烟。
 */
class DesktopLauncherTest {

    @Test
    void anyConfiguredKeyIsDetected() {
        assertTrue(DesktopLauncher.hasAnyKey(Map.of("DEEPSEEK_API_KEY", "sk-x")));
        assertTrue(DesktopLauncher.hasAnyKey(Map.of("ZHIPU_API_KEY", "z")), "任何一家都算");
    }

    @Test
    void emptyEnvHasNoKey() {
        assertFalse(DesktopLauncher.hasAnyKey(Map.of()));
    }

    @Test
    void blankKeyIsNotAKey() {
        assertFalse(DesktopLauncher.hasAnyKey(Map.of("DEEPSEEK_API_KEY", "   ")),
                "空白值等同未配置——否则会在第一次请求时才炸");
    }

    @Test
    void unknownEnvVarIsIgnored() {
        assertFalse(DesktopLauncher.hasAnyKey(Map.of("SOMETHING_ELSE", "x")));
    }

    @Test
    void javafxIsOnClasspath() throws Exception {
        assertNotNull(Class.forName("javafx.application.Application"),
                "JavaFX 未进 classpath：pom 依赖或平台 classifier 解析有问题");
    }
}
