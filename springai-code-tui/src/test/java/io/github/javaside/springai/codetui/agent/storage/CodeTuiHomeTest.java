package io.github.javaside.springai.codetui.agent.storage;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 状态目录解析与老数据迁移。
 *
 * <p>钉两件事：<b>运行时状态一律落在用户目录</b>（不再写进项目根），
 * 以及<b>升级后老会话不会消失</b>——迁移只复制、不覆盖、不删除。
 */
class CodeTuiHomeTest {

    @TempDir
    Path home;

    private String previousHome;

    @BeforeEach
    void redirectHome() {
        previousHome = System.getProperty(CodeTuiHome.HOME_PROPERTY);
        System.setProperty(CodeTuiHome.HOME_PROPERTY, home.toString());
    }

    @AfterEach
    void restoreHome() {
        if (previousHome == null) {
            System.clearProperty(CodeTuiHome.HOME_PROPERTY);
        } else {
            System.setProperty(CodeTuiHome.HOME_PROPERTY, previousHome);
        }
    }

    @Test
    @DisplayName("根目录取 codetui.home，而不是项目根")
    void rootHonoursOverride() {
        assertEquals(home.toAbsolutePath().normalize(), CodeTuiHome.root());
    }

    @Test
    @DisplayName("三类状态都在 ~/.codetui/<类别>/<项目键> 下，且不同项目互不覆盖")
    void stateDirsAreKeyedByProject(@TempDir Path a, @TempDir Path b) {
        assertEquals(home.resolve("sessions").resolve(CodeTuiHome.projectKey(a)), CodeTuiHome.sessions(a));
        assertEquals(home.resolve("memory").resolve(CodeTuiHome.projectKey(a)), CodeTuiHome.memory(a));
        assertEquals(home.resolve("artifacts").resolve(CodeTuiHome.projectKey(a)), CodeTuiHome.artifacts(a));

        assertNotEquals(CodeTuiHome.projectKey(a), CodeTuiHome.projectKey(b),
                "不同项目必须分区，否则会话/记忆会串");
        assertTrue(CodeTuiHome.projectKey(a).startsWith(a.getFileName().toString().toLowerCase()),
                "键里要能看出是哪个项目：" + CodeTuiHome.projectKey(a));
    }

    @Test
    @DisplayName("model.json / thinking.json 是跨项目的用户偏好")
    void preferencesAreGlobal() {
        assertEquals(home.resolve("model.json"), CodeTuiHome.modelFile());
        assertEquals(home.resolve("thinking.json"), CodeTuiHome.thinkingFile());
    }

    @Test
    @DisplayName("老数据迁移：会话 / 记忆 / 偏好都复制过去，旧文件保留")
    void migratesLegacyState(@TempDir Path project) throws IOException {
        Path legacy = project.resolve(".codetui");
        Files.createDirectories(legacy.resolve("sessions"));
        Files.writeString(legacy.resolve("sessions/s1.json"), "{\"id\":\"s1\"}");
        Files.createDirectories(legacy.resolve("memory"));
        Files.writeString(legacy.resolve("memory/note.md"), "记忆内容");
        Files.writeString(legacy.resolve("model.json"), "{\"provider\":\"deepseek\"}");

        CodeTuiHome.ensureProjectState(project);

        assertEquals("{\"id\":\"s1\"}",
                Files.readString(CodeTuiHome.sessions(project).resolve("s1.json")));
        assertEquals("记忆内容", Files.readString(CodeTuiHome.memory(project).resolve("note.md")));
        assertEquals("{\"provider\":\"deepseek\"}", Files.readString(CodeTuiHome.modelFile()));
        assertTrue(Files.exists(legacy.resolve("sessions/s1.json")), "迁移只复制，不删旧数据");
    }

    @Test
    @DisplayName("新位置已有数据时不被旧数据覆盖")
    void doesNotOverwriteNewerState(@TempDir Path project) throws IOException {
        Path legacy = project.resolve(".codetui");
        Files.createDirectories(legacy.resolve("sessions"));
        Files.writeString(legacy.resolve("sessions/old.json"), "旧");
        Files.createDirectories(CodeTuiHome.sessions(project));
        Files.writeString(CodeTuiHome.sessions(project).resolve("new.json"), "新");

        CodeTuiHome.ensureProjectState(project);

        assertFalse(Files.exists(CodeTuiHome.sessions(project).resolve("old.json")),
                "目标目录已有内容时整批跳过，避免新旧混在一起");
        assertEquals("新", Files.readString(CodeTuiHome.sessions(project).resolve("new.json")));
    }

    @Test
    @DisplayName("没有旧目录时迁移是空操作，不抛也不建目录")
    void migrationIsNoOpWithoutLegacy(@TempDir Path project) {
        CodeTuiHome.ensureProjectState(project);

        assertFalse(Files.exists(CodeTuiHome.sessions(project)));
    }
}
