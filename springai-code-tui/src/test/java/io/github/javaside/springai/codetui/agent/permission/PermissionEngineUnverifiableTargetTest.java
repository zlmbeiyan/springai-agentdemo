package io.github.javaside.springai.codetui.agent.permission;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 第 2.5 步：<b>目标取不出来时必须问一次</b>。
 *
 * <p>背景是一处实测出来的静默放行：入参 JSON 非法（模型把 Windows 路径直接拼进去，{@code \U}
 * 成了非法转义）或字段名写错（{@code file_path} vs 登记的 {@code filePath}）时，
 * {@link ToolTargets} 按契约返回 {@code null}，于是规则匹配与内置危险检查<b>同时失去判据</b>
 * ——{@code DangerousPaths.checkRead(null)} 返回「不危险」，判定一路走到模式默认，
 * 而 PLAN 模式下 {@code Read} 的默认是 ALLOW。结果：读 {@code ~/.ssh/id_rsa} 一次都不问。
 *
 * <p>本类钉三件事：<b>该问的问了</b>（不能落 ALLOW）、<b>该拒的仍拒</b>（PLAN 下写操作不能被
 * 这次改动降级成可批准）、<b>该放宽的没被连累</b>（BYPASS 不产生 ASK、INTERNAL 工具不弹窗）。
 */
class PermissionEngineUnverifiableTargetTest {

    /** Windows 路径原样拼进 JSON：{@code \U} / {@code \p} 在任何平台上都是非法转义。 */
    private static final String INVALID_JSON = "{\"filePath\":\"C:\\Users\\x\\.ssh\\id_rsa\"}";

    private static PermissionEngine engine(Path root, PermissionMode mode) {
        return new PermissionEngine(root, new PermissionConfig(mode, List.of()), mode);
    }

    @Test
    @DisplayName("PLAN：入参 JSON 非法 → ASK（此前是 ALLOW，等于读密钥一次都不问）")
    void planModeInvalidJsonAsks(@TempDir Path root) {
        PermissionDecision d = engine(root, PermissionMode.PLAN).decide("Read", INVALID_JSON);
        assertEquals(PermissionBehavior.ASK, d.behavior(),
                "目标取不出来就不能当作「只读所以放行」：" + d.reason());
    }

    @Test
    @DisplayName("PLAN：字段名写错（file_path ≠ filePath）→ ASK，别让别名绕过护栏")
    void planModeWrongFieldNameAsks(@TempDir Path root) {
        String withAlias = "{\"file_path\":\"" + escape(root.resolve(".ssh/id_rsa").toString()) + "\"}";
        assertEquals(PermissionBehavior.ASK,
                engine(root, PermissionMode.PLAN).decide("Read", withAlias).behavior());
    }

    @Test
    @DisplayName("PLAN：目标为空白 → ASK")
    void planModeBlankTargetAsks(@TempDir Path root) {
        assertEquals(PermissionBehavior.ASK,
                engine(root, PermissionMode.PLAN).decide("Read", "{\"filePath\":\"   \"}").behavior());
    }

    @Test
    @DisplayName("DEFAULT：入参 JSON 非法 → ASK（DEFAULT 下 Read 本来默认放行，这条兜的就是它）")
    void defaultModeInvalidJsonAsks(@TempDir Path root) {
        assertEquals(PermissionBehavior.ASK,
                engine(root, PermissionMode.DEFAULT).decide("Read", INVALID_JSON).behavior());
    }

    @Test
    @DisplayName("取到了但不是合法路径（含 NUL）→ ASK")
    void illegalPathCharactersAsk(@TempDir Path root) {
        assertEquals(PermissionBehavior.ASK,
                engine(root, PermissionMode.PLAN).decide("Read", "{\"filePath\":\"a\\u0000b\"}").behavior());
    }

    @Test
    @DisplayName("PLAN：入参残缺的写操作仍是 DENY——不能被这次改动降级成「可当场批准」")
    void planModeUnverifiableWriteStaysDeny(@TempDir Path root) {
        PermissionDecision d = engine(root, PermissionMode.PLAN)
                .decide("Write", "{\"filePath\":\"C:\\p\\x\"}");
        assertEquals(PermissionBehavior.DENY, d.behavior(),
                "PLAN 承诺不动手，入参残缺不构成例外：" + d.reason());
        assertTrue(d.reason().contains("ExitPlanMode"), "仍要指路：" + d.reason());
    }

    @Test
    @DisplayName("BYPASS 不产生 ASK——那条不变量不能被这次改动破坏")
    void bypassNeverAsks(@TempDir Path root) {
        PermissionDecision d = engine(root, PermissionMode.BYPASS).decide("Read", INVALID_JSON);
        assertNotEquals(PermissionBehavior.ASK, d.behavior(),
                "BYPASS 的语义是「不问」，任何原因都不该让它停下来：" + d.reason());
    }

    @Test
    @DisplayName("能核实的目标完全不受影响：正常路径在 PLAN 下照旧 ALLOW")
    void verifiableTargetUnaffected(@TempDir Path root) {
        String ok = "{\"filePath\":\"" + escape(root.resolve("a.txt").toString()) + "\"}";
        assertEquals(PermissionBehavior.ALLOW,
                engine(root, PermissionMode.PLAN).decide("Read", ok).behavior());
    }

    @Test
    @DisplayName("INTERNAL 工具豁免：记忆工具路径已被库侧钳死，参数手滑不该变成弹窗")
    void internalToolsExempt(@TempDir Path root) {
        assertEquals(PermissionBehavior.ALLOW,
                engine(root, PermissionMode.PLAN).decide("MemoryView", "{}").behavior());
    }

    /** 把路径转成可安全放进 JSON 字面量的形式（反斜杠与引号）；Windows 上这是必须的。 */
    private static String escape(String raw) {
        return raw.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
