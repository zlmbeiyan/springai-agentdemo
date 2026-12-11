package io.github.javaside.springai.codetui.agent.permission;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code Glob} / {@code Grep} 的 {@code path} 是<b>可省略</b>的可选参数。
 *
 * <p>工具自己的参数说明（{@code javap -v} 读 GlobTool 常量池 #354）明确要求模型省略它：
 * 「If not specified, the working directory will be used. IMPORTANT: Omit this field to use the
 * default directory.」而 {@link ToolTargets} 把「字段缺失」一律当成「目标不可核实」，
 * 于是每次搜索都被 {@code PermissionEngine} 第 2.5 步升级成 ASK——实测表现是
 * <b>Glob 每次都弹审批</b>，且 {@code askOnly} 不带建议规则，面板上「本会话 / 永久」点了也记不下
 * 任何东西（{@code PermissionCallback.remember} 对 null 规则直接 return）。
 *
 * <p>本类钉住修复口径：缺省 path = 工作目录（可核实 → 只读默认放行）；
 * 显式给出的敏感路径仍要问；其它工具（如 {@code Read} 的 {@code filePath}）不受这次放宽影响。
 */
class GlobGrepDefaultPathTest {

    private static PermissionEngine engine(Path root, PermissionMode mode) {
        return new PermissionEngine(root, new PermissionConfig(mode, List.of()), mode);
    }

    @Test
    @DisplayName("Glob 只给 pattern（模型被要求这么做）→ DEFAULT 下直接放行，不再弹审批")
    void globWithoutPathIsAllowedInDefaultMode(@TempDir Path root) {
        PermissionDecision d = engine(root, PermissionMode.DEFAULT)
                .decide("Glob", "{\"pattern\":\"**/*.java\"}");
        assertEquals(PermissionBehavior.ALLOW, d.behavior(),
                "省略 path 是工具文档要求的正常用法，不该退化成人工审批：" + d.reason());
    }

    @Test
    @DisplayName("Grep 只给 pattern → DEFAULT 下直接放行")
    void grepWithoutPathIsAllowedInDefaultMode(@TempDir Path root) {
        PermissionDecision d = engine(root, PermissionMode.DEFAULT)
                .decide("Grep", "{\"pattern\":\"TODO\"}");
        assertEquals(PermissionBehavior.ALLOW, d.behavior(), "同上：" + d.reason());
    }

    @Test
    @DisplayName("判定目标回落到项目根：规则匹配与危险检查才有得比")
    void targetDefaultsToRoot(@TempDir Path root) {
        assertEquals(root.normalize().toString(),
                ToolTargets.extract("Glob", "{\"pattern\":\"**/*.java\"}", root),
                "缺省 path 应等价于工作目录");
        assertEquals(root.normalize().toString(),
                ToolTargets.extract("Grep", "{\"pattern\":\"TODO\",\"path\":\"  \"}", root),
                "空白 path 同样按缺省处理");
    }

    @Test
    @DisplayName("显式给出的敏感路径仍要问——放宽的是「缺省」，不是「检查」")
    void explicitSensitivePathStillAsks(@TempDir Path root) {
        String json = "{\"pattern\":\"*\",\"path\":\"" + escape(root.resolve(".ssh/id_rsa").toString()) + "\"}";
        assertEquals(PermissionBehavior.ASK,
                engine(root, PermissionMode.DEFAULT).decide("Glob", json).behavior(),
                "缺省回落不得顺带把敏感路径也放过去");
    }

    @Test
    @DisplayName("别的工具不受影响：Read 缺 filePath 仍是「不可核实 → ASK」")
    void readStillRequiresFilePath(@TempDir Path root) {
        assertEquals(PermissionBehavior.ASK,
                engine(root, PermissionMode.DEFAULT).decide("Read", "{}").behavior());
    }

    private static String escape(String raw) {
        return raw.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
