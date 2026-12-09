package io.github.javaside.springai.codetui.desktop;

import javafx.application.Application;

/**
 * 真正的进程入口：不继承 {@link Application}，只负责把控制权交给 JavaFX。
 *
 * <p>为什么需要这一层：JVM 启动器看到 main class 本身是 {@code Application} 子类时，
 * 会走 JavaFX 专用启动路径并要求模块路径，在纯 classpath 运行下直接报
 * 「JavaFX runtime components are missing」。由普通类调用
 * {@link Application#launch(Class, String...)} 可以绕过该判定，
 * 也让 jpackage 的 {@code --main-class} 有一个稳定目标。
 */
public final class DesktopMain {

    private DesktopMain() {
    }

    public static void main(String[] args) {
        Application.launch(DesktopLauncher.class, args);
    }
}
