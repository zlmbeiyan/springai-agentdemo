package io.github.javaside.springai.codetui.desktop.view;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 状态栏用量胶囊的文案。
 *
 * <p>抽成纯函数是因为拼文案的分支最容易在窄窗口下挤爆状态栏：
 * 胶囊上只留关键指标，其余交给 tooltip——这条约束要用测试钉死，
 * 否则一不小心就会把七项全塞回胶囊。
 */
class StatusBarUsageTest {

    @Test
    @DisplayName("胶囊只留轮数与上下文占比等关键指标")
    void compactKeepsOnlyKeyMetrics() {
        String text = StatusBarPane.usageText(3, 80);
        assertTrue(text.contains("3 轮"), text);
        assertTrue(text.contains("80%"), text);
        // 时长/速率/用量/缓存只该在 tooltip 里，胶囊上不能出现
        assertFalse(text.contains("tok/s"), text);
        assertFalse(text.contains("缓存"), text);
        assertFalse(text.contains("总"), text);
        assertFalse(text.contains("k tok"), text);
    }

    @Test
    @DisplayName("缓存命中未知时不显示百分比")
    void nullCacheIsOmitted() {
        String text = StatusBarPane.usageText(1, 20);
        assertFalse(text.contains("缓存"), text);
        assertTrue(text.contains("20%"), text);
    }
}
