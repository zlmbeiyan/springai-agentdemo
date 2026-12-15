package io.github.javaside.springai.codetui.desktop.view;

import io.github.javaside.springai.codetui.desktop.DesktopSettings;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 设置页目录模型与搜索过滤。
 *
 * <p>纯数据结构，不实例化任何 JavaFX 控件：左导航的分类顺序、搜索命中范围（标题/说明/关键词）
 * 与「无匹配」空态都靠这些用例钉住。
 */
class SettingsCatalogTest {

    private final SettingsCatalog catalog = SettingsCatalog.defaults();

    @Test
    @DisplayName("默认目录按顺序包含「通用」「模型」两组分类")
    void defaultsContainGeneralThenModel() {
        List<SettingsCatalog.Category> categories = catalog.categories();
        assertEquals(List.of("general", "model"),
                categories.stream().map(SettingsCatalog.Category::id).toList());
        assertEquals("通用", categories.get(0).title());
        assertEquals("模型", categories.get(1).title());
    }

    @Test
    @DisplayName("空查询返回全部设置项")
    void blankQueryReturnsAllItems() {
        assertEquals(catalog.items().size(), catalog.filter(null).size());
        assertEquals(catalog.items().size(), catalog.filter("   ").size());
    }

    @Test
    @DisplayName("搜索命中标题、说明与中英文关键词，且大小写不敏感")
    void filterMatchesTitleDescriptionAndKeywords() {
        assertEquals(List.of("enter-to-send"), ids(catalog.filter("回车")));
        assertEquals(List.of("enter-to-send"), ids(catalog.filter("ENTER")));
        assertTrue(catalog.filter("key").stream().allMatch(item -> item.categoryId().equals("model")),
                "「key」应只命中模型配置项");
    }

    @Test
    @DisplayName("没有任何设置项命中时返回空列表")
    void filterNoMatchReturnsEmpty() {
        assertTrue(catalog.filter("不存在的设置项xyz").isEmpty(),
                "无匹配必须返回空表，界面才能显示空态而不是退化成全部");
        assertTrue(catalog.matchingCategories("不存在的设置项xyz").isEmpty());
    }

    @Test
    @DisplayName("左导航按命中项过滤分类：回车→通用，deepseek→模型")
    void matchingCategoriesFiltersNav() {
        assertEquals(List.of("general"), idsOfCategories(catalog.matchingCategories("回车")));
        assertEquals(List.of("model"), idsOfCategories(catalog.matchingCategories("deepseek")));
        assertEquals(List.of("general", "model"), idsOfCategories(catalog.matchingCategories("")));
    }

    @Test
    @DisplayName("模型分类下每家 provider 各有一条设置项")
    void modelCategoryHasOneItemPerProvider() {
        assertEquals(DesktopSettings.PROVIDERS.size(), catalog.itemsOf("model").size());
        Set<String> titles = catalog.itemsOf("model").stream()
                .map(SettingsCatalog.Item::title).collect(Collectors.toSet());
        assertTrue(titles.stream().anyMatch(title -> title.contains("DeepSeek")));
        assertFalse(titles.isEmpty());
    }

    private static List<String> ids(List<SettingsCatalog.Item> items) {
        return items.stream().map(SettingsCatalog.Item::id).toList();
    }

    private static List<String> idsOfCategories(List<SettingsCatalog.Category> categories) {
        return categories.stream().map(SettingsCatalog.Category::id).toList();
    }
}
