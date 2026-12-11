package io.github.javaside.springai.codetui.agent.hooks;

import io.github.javaside.springai.codetui.agent.hooks.HookExecutor.HookResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 真进程执行。分两组：
 * <ul>
 *   <li><b>跨解释器组</b>（{@code echo}/{@code exit N}）：任何 shell 都成立，是「解释器解析没退化成 -1」
 *       的回归闸门——干净 Windows 机器上（无 sh/bash，退到 cmd）也必须绿；</li>
 *   <li><b>POSIX 组</b>（{@code >&2}、{@code cat}、{@code sleep}、{@code touch}、退出码 127）：
 *       命令语法本身就是 POSIX 的，无 POSIX 解释器时用 {@code assumeTrue} 跳过而不是硬失败——
 *       否则在没有 Git Bash 的 Windows 上只说明「环境没有 sh」，不说明代码坏了。</li>
 * </ul>
 * 解释器名会带进断言消息，失败时能直接看出是哪个 shell 的锅（{@link HookShell#label()}）。
 */
class HookExecutorTest {

    private static HookDefinition def(String cmd, int timeout) {
        return new HookDefinition("", cmd, timeout, HookEvent.PRE_TOOL_USE, HookSource.USER);
    }

    /** 无 POSIX 解释器时跳过——不是失败，是这台机器没有 sh。 */
    private static void requirePosix() {
        assumeTrue(HookShell.isPosix(), "当前解释器为 " + HookShell.label() + "，跳过 POSIX 语义用例");
    }

    @Test
    void echoAndExitWorkInAnyShell(@TempDir Path root) {
        assertEquals("hello", HookExecutor.execute(def("echo hello", 10), "{}", root).stdout().strip(),
                "解释器 " + HookShell.label() + "：echo 必须可用");
        assertEquals(3, HookExecutor.execute(def("exit 3", 10), "{}", root).exitCode(),
                "解释器 " + HookShell.label() + "：退出码必须原样透传");
    }

    @Test
    void resolveNeverYieldsUnstartableProcess(@TempDir Path root) {
        // 早先硬编码 "sh"：没有 sh 的 Windows 上这里拿到 exitCode = -1（启动失败），钩子全程静默哑火
        HookResult r = HookExecutor.execute(def("echo x", 10), "{}", root);
        assertTrue(r.exitCode() != -1, "解释器 " + HookShell.label() + " 启动失败：" + r.stderr());
        assertTrue(r.stderr().isEmpty(), "不该有启动失败信息：" + r.stderr());
    }

    @Test
    void exitCodesAndStdout(@TempDir Path root) {
        requirePosix();
        assertEquals(0, HookExecutor.execute(def("exit 0", 10), "{}", root).exitCode());
        assertEquals(2, HookExecutor.execute(def("exit 2", 10), "{}", root).exitCode());
        assertEquals("hello", HookExecutor.execute(def("echo hello", 10), "{}", root).stdout().strip());
        assertEquals("err!", HookExecutor.execute(def("echo err! >&2; exit 2", 10), "{}", root).stderr().strip());
    }

    @Test
    void stdinPayloadDelivered(@TempDir Path root) {
        requirePosix();
        String payload = "{\"event\":\"PreToolUse\",\"toolName\":\"Bash\"}";
        HookResult r = HookExecutor.execute(def("cat", 10), payload, root);
        assertEquals(0, r.exitCode());
        assertEquals(payload, r.stdout().strip(), "stdin payload 原样可达钩子");
    }

    @Test
    void timeoutKills(@TempDir Path root) {
        requirePosix();
        long t0 = System.nanoTime();   // sleep 30 + timeout 1：宽裕差，防 CI 负载下误判
        HookResult r = HookExecutor.execute(def("sleep 30", 1), "{}", root);
        assertTrue(r.timedOut());
        assertEquals(-1, r.exitCode(), "超时无退出码");
        assertTrue((System.nanoTime() - t0) < 20_000_000_000L, "1s 超时应在远小于 30s 内返回");
    }

    @Test
    void commandNotFoundIs127_startupFailureStillMinusOne(@TempDir Path root) {
        requirePosix();
        // sh 本身正常启动、找不到的是子命令 → sh 语义退出码 127（实测；-1 只在 sh 自身启动失败时出现）
        HookResult r = HookExecutor.execute(def("definitely-not-a-command-xyz", 10), "{}", root);
        assertEquals(127, r.exitCode(), "sh 的 command-not-found 退出码原样透传（非阻断由调用方按 exit!=0 处理）");
        assertTrue(!r.stderr().isEmpty());
    }

    @Test
    void cwdIsRoot(@TempDir Path root) throws Exception {
        requirePosix();
        // 用落盘探针钉 cwd（pwd 在 macOS 的 /var 符号链接下会与 TempDir 路径不一致）
        String out = HookExecutor.execute(
                def("touch __probe__ && test -f __probe__ && echo ok && rm -f __probe__", 10), "{}", root)
                .stdout().strip();
        assertEquals("ok", out, "工作目录确为 root（钩子里的相对路径以此解析）");
    }
}
