package io.github.javaside.springai.codetui.desktop.view;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CommandPaletteModelTest {

    private static final List<CommandCatalog.Spec> SPECS = List.of(
            new CommandCatalog.Spec("context", "查看上下文用量", "token", CommandCatalog.Mode.READ_ONLY, List.of("token")),
            new CommandCatalog.Spec("compact", "手动压缩", "compress", CommandCatalog.Mode.MUTATING, List.of("compact")),
            new CommandCatalog.Spec("interject", "插话", "回合中插话", CommandCatalog.Mode.INTERACTIVE, List.of("interject")));

    private static CommandPaletteModel model() {
        return new CommandPaletteModel(new CommandCatalog(SPECS));
    }

    @Test
    void startsWithFirstResultSelected() {
        CommandPaletteModel m = model();
        assertEquals("", m.query());
        assertEquals(3, m.results().size());
        assertEquals("context", m.selected().id());
    }

    @Test
    void queryResetsSelectionToFirstMatch() {
        CommandPaletteModel m = model();
        m.moveDown();
        assertEquals("compact", m.selected().id());

        m.setQuery("插话");
        assertEquals(1, m.results().size());
        assertEquals("interject", m.selected().id(), "过滤后选中项必须复位，避免指向旧索引");
    }

    @Test
    void navigationStopsAtBoundaries() {
        CommandPaletteModel m = model();
        m.moveUp();
        assertEquals("context", m.selected().id(), "首项再向上应保持不动");
        m.moveDown();
        m.moveDown();
        m.moveDown();
        assertEquals("interject", m.selected().id(), "末项再向下应保持不动");
    }

    @Test
    void emptyQueryResultHasNoSelection() {
        CommandPaletteModel m = model();
        m.setQuery("完全不存在的词");
        assertTrue(m.results().isEmpty(), "无匹配时 UI 显示空态");
        assertNull(m.selected(), "无匹配时不能有选中项");
        assertFalse(m.hasResults());
        m.moveDown();
        assertNull(m.selected(), "空列表导航不能抛异常");
    }

    @Test
    void disabledSelectionIsNotExecutable() {
        CommandPaletteModel m = model();
        m.setBusy(true);
        m.setAssembled(true);
        m.setQuery("压缩");
        assertEquals("compact", m.selected().id());
        assertFalse(m.canExecuteSelected(), "忙时手动压缩不可用");
        m.setBusy(false);
        assertTrue(m.canExecuteSelected());
    }

    @Test
    void interactiveCommandStaysExecutableWhenBusy() {
        CommandPaletteModel m = model();
        m.setBusy(true);
        m.setAssembled(true);
        m.setQuery("插话");
        assertTrue(m.canExecuteSelected(), "插话在忙时仍可执行");
    }

    @Test
    void disabledReasonNamesTheBlocker() {
        CommandPaletteModel m = model();
        // 未装配：连只读命令都不可用，原因要说清是「还没连上模型」
        m.setQuery("查看上下文");
        assertEquals("尚未连接模型", m.disabledReason());

        // 已装配 + 忙 + 变更类命令：原因是「当前回合进行中」
        m.setAssembled(true);
        m.setBusy(true);
        m.setQuery("压缩");
        assertEquals("当前回合进行中", m.disabledReason());

        // 忙时只读命令可执行，没有禁用原因
        m.setQuery("查看上下文");
        assertNull(m.disabledReason());

        // 无匹配项
        m.setQuery("不存在");
        assertNull(m.disabledReason());
    }

    @Test
    void selectMovesCursorAndExposesState() {
        CommandPaletteModel m = model();
        m.setBusy(true);
        m.setAssembled(false);
        assertTrue(m.isBusy());
        assertFalse(m.isAssembled());

        m.select(2);
        assertEquals(2, m.selectedIndex());
        assertEquals("interject", m.selected().id());
        m.select(99);
        assertEquals(2, m.selectedIndex(), "越界索引不能改变选中项");
    }
}
