package io.github.javaside.springai.codetui.desktop.view;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CommandCatalogTest {

    @Test
    void defaultsRegisterEveryCommandWithUniqueId() {
        List<CommandCatalog.Spec> all = CommandCatalog.defaults().all();
        assertFalse(all.isEmpty(), "命令注册表不能为空");
        long unique = all.stream().map(CommandCatalog.Spec::id).distinct().count();
        assertEquals(all.size(), unique, "命令 id 必须唯一");
        assertTrue(all.stream().anyMatch(s -> s.id().equals("context")), "应注册 /context");
        assertTrue(all.stream().anyMatch(s -> s.id().equals("skills")), "应注册 /skills");
        assertTrue(all.stream().anyMatch(s -> s.id().equals("tasks")), "应注册 /tasks");
        assertTrue(all.stream().anyMatch(s -> s.id().equals("goal")), "应注册 /goal（带参数命令）");
        assertTrue(all.stream().anyMatch(s -> s.id().equals("task-kill")), "应注册 /task-kill（带参数命令）");
    }

    @Test
    void filterMatchesTitleDescriptionAndKeywordsCaseInsensitively() {
        CommandCatalog catalog = new CommandCatalog(List.of(
                new CommandCatalog.Spec("context", "查看上下文用量", "显示 token 估算与窗口", CommandCatalog.Mode.READ_ONLY,
                        List.of("token", "context", "用量")),
                new CommandCatalog.Spec("compact", "手动压缩", "压缩会话历史", CommandCatalog.Mode.MUTATING,
                        List.of("compact", "compress"))));

        assertEquals(1, catalog.filter("TOKEN").size(), "关键词应大小写不敏感");
        assertEquals(1, catalog.filter("窗口").size(), "描述应可搜索");
        assertEquals(1, catalog.filter("压缩").size(), "标题应可搜索");
        assertEquals(2, catalog.filter("").size(), "空查询返回全部");
        assertEquals(2, catalog.filter(null).size(), "null 查询返回全部");
    }

    @Test
    void filterReturnsEmptyForNoMatch() {
        CommandCatalog catalog = new CommandCatalog(List.of(
                new CommandCatalog.Spec("context", "查看上下文用量", "显示 token", CommandCatalog.Mode.READ_ONLY,
                        List.of("token"))));
        assertTrue(catalog.filter("完全不存在的词").isEmpty(), "无匹配时返回空列表，供 UI 显示空态");
    }

    @Test
    void enabledDependsOnModeAndRuntimeState() {
        var readOnly = new CommandCatalog.Spec("context", "查看上下文用量", "", CommandCatalog.Mode.READ_ONLY, List.of());
        var mutating = new CommandCatalog.Spec("compact", "手动压缩", "", CommandCatalog.Mode.MUTATING, List.of());
        var interactive = new CommandCatalog.Spec("interject", "插话", "", CommandCatalog.Mode.INTERACTIVE, List.of());
        CommandCatalog catalog = new CommandCatalog(List.of(readOnly, mutating, interactive));

        assertFalse(catalog.enabled(readOnly, false, false), "未装配时只读命令不可用");
        assertTrue(catalog.enabled(readOnly, false, true), "装配完成后只读命令可用");
        assertTrue(catalog.enabled(readOnly, true, true), "忙时只读视图仍可用：controller 用同步 pushInfo，不污染回合");
        assertFalse(catalog.enabled(mutating, false, false), "未装配时写操作不可用");
        assertFalse(catalog.enabled(mutating, true, true), "忙时写操作不可用");
        assertTrue(catalog.enabled(mutating, false, true), "空闲且装配后写操作可用");
        assertFalse(catalog.enabled(interactive, false, false), "未装配时插话不可用");
        assertTrue(catalog.enabled(interactive, true, true), "插话在忙时仍可用");
    }
}
