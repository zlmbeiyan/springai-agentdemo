package io.github.javaside.springai.codetui.desktop.view;

import io.github.javaside.springai.codetui.desktop.DesktopSettings;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 设置页的目录模型：左侧导航的分类 + 每个分类下的设置项，供导航渲染与搜索过滤共用。
 *
 * <p>纯数据、不碰 JavaFX：这样「分类顺序、搜索命中范围、无匹配空态」都能用单测钉住，
 * 而不是靠界面上点一遍。
 *
 * <p>只登记本项目真实存在的设置项：联网搜索 key / 并发 / 超时等仍由核心读进程环境变量，
 * 未透传前不做成设置项（否则就是改了不生效的假设置），见设计稿 §4。
 */
public final class SettingsCatalog {

    /**
     * 左侧导航的一个分类。
     *
     * @param group 导航分组标题（「设置」/「功能」），相同分组连续排列时只渲染一次标题
     */
    public record Category(String id, String group, String title, List<String> keywords) {
        public Category {
            keywords = List.copyOf(keywords);
        }
    }

    /**
     * 一个可搜索的设置项。
     *
     * @param categoryId 所属分类 id
     */
    public record Item(String id, String categoryId, String title, String description, List<String> keywords) {
        public Item {
            keywords = List.copyOf(keywords);
        }
    }

    private final List<Category> categories;
    private final List<Item> items;

    public SettingsCatalog(List<Category> categories, List<Item> items) {
        this.categories = List.copyOf(categories);
        this.items = List.copyOf(items);
    }

    /** 默认目录：通用（常规/权限）+ 模型（六家 provider 各一条）。 */
    public static SettingsCatalog defaults() {
        List<Category> categories = List.of(
                new Category("general", "设置", "通用", List.of("general", "常规", "权限", "输入")),
                new Category("model", "功能", "模型", List.of("model", "模型", "provider", "key")));
        List<Item> items = new ArrayList<>();
        items.add(new Item("enter-to-send", "general", "回车发送",
                "Enter 发送、Shift+Enter 换行；关闭后 Enter 换行、Ctrl+Enter 发送",
                List.of("enter", "回车", "发送", "输入", "键盘")));
        items.add(new Item("permission-mode", "general", "权限模式",
                "工具调用的默认审批档位",
                List.of("permission", "权限", "模式", "plan", "计划", "acceptEdits")));
        for (DesktopSettings.Provider provider : DesktopSettings.PROVIDERS) {
            items.add(new Item("provider:" + provider.id(), "model", provider.label() + " 配置",
                    "API Key / Base URL / 模型清单",
                    List.of(provider.id(), provider.label(), provider.keyVar(), provider.modelsVar(),
                            "api key", "key", "模型")));
        }
        return new SettingsCatalog(categories, items);
    }

    public List<Category> categories() {
        return categories;
    }

    public List<Item> items() {
        return items;
    }

    public List<Item> itemsOf(String categoryId) {
        return items.stream().filter(item -> item.categoryId().equals(categoryId)).toList();
    }

    /**
     * 按标题、说明、关键词与 id 做不区分大小写的子串匹配；空查询返回全部。
     */
    public List<Item> filter(String query) {
        if (query == null || query.isBlank()) {
            return items;
        }
        String q = query.strip().toLowerCase(Locale.ROOT);
        return items.stream().filter(item -> matches(item.id(), q) || matches(item.title(), q)
                || matches(item.description(), q)
                || item.keywords().stream().anyMatch(keyword -> matches(keyword, q))).toList();
    }

    /**
     * 按查询过滤左侧导航分类：分类自身标题/关键词命中，或其下任一设置项命中即保留。
     * 空查询返回全部分类。
     */
    public List<Category> matchingCategories(String query) {
        if (query == null || query.isBlank()) {
            return categories;
        }
        String q = query.strip().toLowerCase(Locale.ROOT);
        List<Item> matched = filter(query);
        List<Category> result = new ArrayList<>();
        for (Category category : categories) {
            boolean selfMatch = matches(category.title(), q)
                    || category.keywords().stream().anyMatch(keyword -> matches(keyword, q));
            boolean itemMatch = matched.stream().anyMatch(item -> item.categoryId().equals(category.id()));
            if (selfMatch || itemMatch) {
                result.add(category);
            }
        }
        return result;
    }

    private static boolean matches(String value, String lowerQuery) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(lowerQuery);
    }
}
