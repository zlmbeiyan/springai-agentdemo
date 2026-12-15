package io.github.javaside.springai.codetui.desktop.view;

import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;

import java.util.function.Consumer;

/**
 * 顶栏：当前会话标题 + 右侧「收起/展开侧栏」按钮。
 *
 * <p>标题随会话切换更新；右侧按钮真正切换侧栏显隐（回调由 Launcher 注入）——
 * 宁可留空，也不要放一个点了没反应、又不说明的控件。
 * 设置入口已移到侧栏左下角（{@link SessionSidebar}），顶栏不再承载设置按钮。
 */
public final class TopBar extends HBox {

    private final Label title = new Label("新会话");
    private final Button collapse = new Button(collapseGlyph(false));
    private Consumer<Boolean> onSidebarVisibility = visible -> { };
    private boolean sidebarCollapsed;

    public TopBar() {
        getStyleClass().add("topbar");
        setAlignment(Pos.CENTER_LEFT);

        title.getStyleClass().add("topbar-title");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        updateCollapseButton();
        collapse.getStyleClass().add("ghost-button");
        collapse.setOnAction(event -> {
            sidebarCollapsed = !sidebarCollapsed;
            updateCollapseButton();
            onSidebarVisibility.accept(nextSidebarVisibility(sidebarCollapsed));
        });

        // 追踪入口在输入区旁的 ⏱ 按钮（与当前回合上下文在一起），不占顶栏位置
        getChildren().addAll(title, spacer, collapse);
    }

    /** 侧栏显隐切换回调：参数是切换后侧栏是否可见。 */
    public void setOnSidebarVisibility(Consumer<Boolean> onSidebarVisibility) {
        this.onSidebarVisibility = onSidebarVisibility == null ? v -> { } : onSidebarVisibility;
    }

    /** 当前侧栏是否处于折叠态（冒烟/测试用）。 */
    public boolean isSidebarCollapsed() {
        return sidebarCollapsed;
    }

    private void updateCollapseButton() {
        collapse.setText(collapseGlyph(sidebarCollapsed));
        collapse.setTooltip(new Tooltip(sidebarCollapsed ? "展开侧栏" : "收起侧栏"));
    }

    /**
     * 折叠状态下按钮该显示的图标：折叠时给出「展开」图标，展开时给出「收起」图标。
     * 纯函数，便于在无 JavaFX toolkit 环境下钉死图标语义。
     */
    static String collapseGlyph(boolean collapsed) {
        return collapsed ? "◨" : "◧";
    }

    /** 由目标折叠态推出侧栏应有的可见性（折叠 → 不可见）。 */
    static boolean nextSidebarVisibility(boolean collapsed) {
        return !collapsed;
    }

    public void setTitle(String text) {
        title.setText(text == null || text.isBlank() ? "新会话" : text);
    }

}
