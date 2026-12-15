package io.github.javaside.springai.codetui.desktop.view;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 顶栏折叠按钮：图标与副作用都是纯函数，能在无 JavaFX toolkit 的环境验证。
 */
class TopBarTest {

    @Test
    @DisplayName("折叠态与展开态图标不同，切换动作能读出目标状态")
    void collapseGlyphToggles() {
        assertEquals("◨", TopBar.collapseGlyph(true), "已折叠时显示『展开侧栏』图标");
        assertEquals("◧", TopBar.collapseGlyph(false), "展开时显示『收起侧栏』图标");
    }

    @Test
    @DisplayName("折叠后目标可见性取反")
    void nextVisibilityFlips() {
        assertEquals(false, TopBar.nextSidebarVisibility(true), "当前可见 → 折叠后不可见");
        assertEquals(true, TopBar.nextSidebarVisibility(false), "当前折叠 → 展开后可见");
    }
}
