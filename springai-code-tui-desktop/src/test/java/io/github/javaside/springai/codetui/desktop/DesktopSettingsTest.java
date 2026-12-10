package io.github.javaside.springai.codetui.desktop;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 设置文件读写的契约。
 *
 * <p>这些用例都在钉「静默错」：解析错了不会抛异常，只表现为「配了 key 却提示没配」
 * 或者「面板里清空的一项其实把环境变量也抹了」——上线后极难归因。
 */
class DesktopSettingsTest {

    @TempDir
    Path dir;

    @Test
    @DisplayName("解析 KEY=VALUE：跳过注释与坏行，值去首尾空白")
    void loadParsesKeyValueAndSkipsNoise() throws Exception {
        Path file = dir.resolve("desktop-settings.env");
        Files.writeString(file, String.join("\n",
                "# 注释行",
                "",
                "DEEPSEEK_API_KEY=  sk-abc  ",
                "   ",
                "没有等号的行",
                "=没有键",
                "OPENAI_MODELS=gpt-6.2-sol,gpt-6.1-sol",
                "ZHIPU_API_KEY="), StandardCharsets.UTF_8);

        Map<String, String> values = DesktopSettings.load(file);

        assertEquals("sk-abc", values.get("DEEPSEEK_API_KEY"), "值没去空白，粘贴来的 key 会带空格");
        assertEquals("gpt-6.2-sol,gpt-6.1-sol", values.get("OPENAI_MODELS"));
        assertFalse(values.containsKey("ZHIPU_API_KEY"), "空值不该被当成「配了」");
        assertEquals(2, values.size(), "坏行被当成了有效配置：" + values);
    }

    @Test
    @DisplayName("文件不存在时返回空表，不抛")
    void loadMissingFileReturnsEmpty() {
        assertTrue(DesktopSettings.load(dir.resolve("nope.env")).isEmpty());
    }

    @Test
    @DisplayName("带 UTF-8 BOM 的文件也能读：否则第一个键名被污染成「\\uFEFFDEEPSEEK_API_KEY」")
    void loadStripsUtf8Bom() throws Exception {
        Path file = dir.resolve("bom.env");
        // 用编辑器 / PowerShell 的 Set-Content 存的文件常带 BOM，这是最常见的「配了却说没配」来源
        Files.writeString(file, "\uFEFFDEEPSEEK_API_KEY=sk-bom\nZHIPU_API_KEY=z-1\n", StandardCharsets.UTF_8);

        Map<String, String> values = DesktopSettings.load(file);

        assertEquals("sk-bom", values.get("DEEPSEEK_API_KEY"),
                "BOM 粘在第一个键名上了，键名实际为：" + values.keySet());
        assertEquals("z-1", values.get("ZHIPU_API_KEY"));
    }

    @Test
    @DisplayName("保存只写非空项，且能原样读回")
    void saveWritesOnlyNonBlankAndRoundTrips() throws Exception {
        Path file = dir.resolve("nested").resolve("desktop-settings.env");
        Map<String, String> values = new LinkedHashMap<>();
        values.put("DEEPSEEK_API_KEY", "sk-deep");
        values.put("ZHIPU_API_KEY", "");
        values.put("OPENAI_BASE_URL", "https://gw.example/v1");

        assertTrue(DesktopSettings.save(file, values));

        Map<String, String> back = DesktopSettings.load(file);
        assertEquals("sk-deep", back.get("DEEPSEEK_API_KEY"));
        assertEquals("https://gw.example/v1", back.get("OPENAI_BASE_URL"));
        assertFalse(back.containsKey("ZHIPU_API_KEY"));

        String raw = Files.readString(file, StandardCharsets.UTF_8);
        assertFalse(raw.contains("ZHIPU_API_KEY="),
                "空项被写成了 KEY=，下次启动会被当成「已配置」：\n" + raw);
    }

    @Test
    @DisplayName("全空保存不留下任何 KEY= 行")
    void saveAllBlankLeavesNoAssignments() throws Exception {
        Path file = dir.resolve("desktop-settings.env");
        Map<String, String> blank = new LinkedHashMap<>();
        blank.put("DEEPSEEK_API_KEY", "   ");

        assertTrue(DesktopSettings.save(file, blank));

        String raw = Files.readString(file, StandardCharsets.UTF_8);
        assertFalse(raw.contains("DEEPSEEK_API_KEY"), "空白值也写了进去：\n" + raw);
        assertTrue(DesktopSettings.load(file).isEmpty());
    }

    @Test
    @DisplayName("合并：文件值覆盖环境变量，空值不覆盖")
    void mergeOverridesButNeverBlanks() {
        Map<String, String> base = Map.of("OPENAI_API_KEY", "from-env", "PATH", "/usr/bin");
        Map<String, String> overrides = new LinkedHashMap<>();
        overrides.put("OPENAI_API_KEY", "from-settings");
        overrides.put("DEEPSEEK_API_KEY", "  sk-padded  ");
        overrides.put("PATH", "   ");

        Map<String, String> merged = DesktopSettings.merge(base, overrides);

        assertEquals("from-settings", merged.get("OPENAI_API_KEY"), "面板里改的值没生效");
        assertEquals("sk-padded", merged.get("DEEPSEEK_API_KEY"));
        assertEquals("/usr/bin", merged.get("PATH"), "空值把环境变量抹掉了");
    }

    @Test
    @DisplayName("hasAnyKey：空白不算、任意一家算、全无算 false")
    void hasAnyKeyIgnoresBlank() {
        assertTrue(DesktopSettings.hasAnyKey(Map.of("OPENCODE_GO_API_KEY", "sk-x")));
        assertFalse(DesktopSettings.hasAnyKey(Map.of("DEEPSEEK_API_KEY", "   ")),
                "空白 key 被判成已配置，用户会在第一次请求时才看到 401");
        assertFalse(DesktopSettings.hasAnyKey(Map.of("UNRELATED", "x")));
        assertFalse(DesktopSettings.hasAnyKey(Map.of()));
    }
}
