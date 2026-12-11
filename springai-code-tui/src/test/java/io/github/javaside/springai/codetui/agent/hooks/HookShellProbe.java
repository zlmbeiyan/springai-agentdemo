package io.github.javaside.springai.codetui.agent.hooks;

/**
 * 跨包测试的平台门控探针。
 *
 * <p>{@link HookShell} 是 {@code HookExecutor} 的实现细节，成员包内可见、不对外扩公共 API；
 * 但兄弟包（如 {@code agent.tools}）里用 POSIX 专有语法写钩子的用例，同样需要知道当前解释器
 * 到底是 POSIX 还是 cmd——否则在没有 sh/bash 的 Windows 上会留一条永远红的基线。
 * 本类放在测试源码的同名包下，只做转发，把「实现细节」与「测试门控」两件事分开。
 */
public final class HookShellProbe {

    private HookShellProbe() {
    }

    /** 当前钩子解释器是否 POSIX 语义（决定断言 127 还是 1、{@code >&2} 是否成立）。 */
    public static boolean isPosix() {
        return HookShell.isPosix();
    }

    /** 当前解释器名字，仅用于跳过/失败信息。 */
    public static String label() {
        return HookShell.label();
    }
}
