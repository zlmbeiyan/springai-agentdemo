package io.github.javaside.springai.codetui.desktop.view;

import java.util.List;

/**
 * 能力面板的纯状态模型：查询、过滤结果、选中项与禁用判定，可在无 JavaFX toolkit 的单测中验证。
 *
 * <p>UI 只负责把键盘/文本事件转成这里的调用，并把 {@link #results()} 渲染成列表——
 * 这样「按 `/` 打开、上下选中、Enter 执行、Esc 关闭」的可测部分不依赖窗口。
 */
public final class CommandPaletteModel {

    private final CommandCatalog catalog;
    private String query = "";
    private List<CommandCatalog.Spec> results;
    private int selectedIndex;
    private boolean busy;
    private boolean assembled;

    public CommandPaletteModel(CommandCatalog catalog) {
        this.catalog = catalog;
        this.results = catalog.filter("");
        this.selectedIndex = 0;
    }

    public String query() {
        return query;
    }

    /** 设置查询并复位选中项；过滤后旧索引可能越界，必须回到首项。 */
    public void setQuery(String query) {
        this.query = query == null ? "" : query;
        this.results = catalog.filter(this.query);
        this.selectedIndex = results.isEmpty() ? -1 : 0;
    }

    public List<CommandCatalog.Spec> results() {
        return results;
    }

    public boolean hasResults() {
        return !results.isEmpty();
    }

    public CommandCatalog.Spec selected() {
        return selectedIndex < 0 || selectedIndex >= results.size() ? null : results.get(selectedIndex);
    }

    public void setBusy(boolean busy) {
        this.busy = busy;
    }

    public boolean isBusy() {
        return busy;
    }

    public void setAssembled(boolean assembled) {
        this.assembled = assembled;
    }

    public boolean isAssembled() {
        return assembled;
    }

    public int selectedIndex() {
        return selectedIndex;
    }

    /** 鼠标点击时直接把选中游标移到指定行；越界忽略（列表可能刚被过滤）。 */
    public void select(int index) {
        if (index >= 0 && index < results.size()) {
            selectedIndex = index;
        }
    }

    public void moveUp() {
        if (selectedIndex > 0) {
            selectedIndex--;
        }
    }

    public void moveDown() {
        if (selectedIndex >= 0 && selectedIndex < results.size() - 1) {
            selectedIndex++;
        }
    }

    /** 当前选中项是否可执行：无选中、未装配、或模式与忙闲状态冲突时拒绝。 */
    public boolean canExecuteSelected() {
        CommandCatalog.Spec spec = selected();
        return spec != null && catalog.enabled(spec, busy, assembled);
    }

    /**
     * 当前选中项不可执行的原因；可执行或无匹配项时返回 {@code null}。
     *
     * <p>抽出来是为了让「点了半透明命令没反应」有明确说法：面板据此在标题栏回显一句提示，
     * 而不是让用户在静默里猜为什么点不动。判定顺序与 {@link #canExecuteSelected()} 一致。
     */
    public String disabledReason() {
        CommandCatalog.Spec spec = selected();
        if (spec == null) {
            return null;
        }
        if (!assembled) {
            return "尚未连接模型";
        }
        if (busy && spec.mode() == CommandCatalog.Mode.MUTATING) {
            return "当前回合进行中";
        }
        return null;
    }
}
