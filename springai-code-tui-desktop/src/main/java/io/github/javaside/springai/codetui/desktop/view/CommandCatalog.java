package io.github.javaside.springai.codetui.desktop.view;

import java.util.List;
import java.util.Locale;

/**
 * 能力面板的命令注册表：把命令元数据从 {@code ComposerPane} 的菜单文本与
 * {@code DesktopController} 的分发分支里抽出来，供面板搜索、禁用判定与测试共用。
 *
 * <p>命令 id 只用于注册表内部定位，不拼成用户消息——面板执行时直接走 controller 的
 * 命令分派，避免把命令文本当作 prompt 送进模型。
 */
public final class CommandCatalog {

    /** 决定命令在忙时/未装配时是否可用。 */
    public enum Mode {
        /** 只读查看：走同步 pushInfo，忙时也可用，不污染正在进行的回合。 */
        READ_ONLY,
        /** 改变会话或启动后台工作：必须空闲且已装配。 */
        MUTATING,
        /** 回合中交互（如插话）：忙时仍可用。 */
        INTERACTIVE
    }

    /** 一条命令的结构化定义；keywords 用中英文双语便于搜索。 */
    public record Spec(String id, String title, String description, Mode mode, List<String> keywords) {
        public Spec {
            keywords = List.copyOf(keywords);
        }
    }

    private static final List<Spec> DEFAULTS = List.of(
            new Spec("context", "查看上下文用量", "token 估算、事件分类与压缩阈值", Mode.READ_ONLY,
                    List.of("context", "token", "用量", "上下文", "压缩")),
            new Spec("skills", "查看技能", "当前项目与用户技能清单", Mode.READ_ONLY,
                    List.of("skills", "技能")),
            new Spec("skills-reload", "重载技能", "重新扫描技能目录", Mode.MUTATING,
                    List.of("skills", "reload", "技能", "重载")),
            new Spec("tasks", "查看后台任务", "后台任务状态与描述", Mode.READ_ONLY,
                    List.of("tasks", "任务", "后台")),
            new Spec("task-kill", "终止后台任务", "按任务 id 终止后台任务", Mode.MUTATING,
                    List.of("task", "kill", "任务", "终止")),
            new Spec("compact", "手动压缩", "压缩当前会话历史", Mode.MUTATING,
                    List.of("compact", "compress", "压缩")),
            new Spec("fork", "分叉会话", "从当前会话创建分支并切换", Mode.MUTATING,
                    List.of("fork", "分叉", "分支")),
            new Spec("goal", "设定目标循环", "跨轮自主推进直到达成条件", Mode.MUTATING,
                    List.of("goal", "目标", "设定")),
            new Spec("goal-status", "目标状态", "查看目标循环快照", Mode.READ_ONLY,
                    List.of("goal", "status", "目标", "状态")),
            new Spec("goal-pause", "暂停目标", "暂停目标循环", Mode.MUTATING,
                    List.of("goal", "pause", "目标", "暂停")),
            new Spec("goal-resume", "恢复目标", "恢复已暂停的目标循环", Mode.MUTATING,
                    List.of("goal", "resume", "目标", "恢复")),
            new Spec("goal-stop", "停止目标", "停止并清除目标循环", Mode.MUTATING,
                    List.of("goal", "stop", "目标", "停止")),
            new Spec("hooks", "查看钩子", "已配置的钩子与信任状态", Mode.READ_ONLY,
                    List.of("hooks", "钩子")),
            new Spec("hooks-trust", "信任项目钩子", "信任当前项目的钩子层", Mode.MUTATING,
                    List.of("hooks", "trust", "钩子", "信任")),
            new Spec("interject", "插话", "把补充要求加入当前回合", Mode.INTERACTIVE,
                    List.of("interject", "插话")));

    private final List<Spec> specs;

    public CommandCatalog(List<Spec> specs) {
        this.specs = List.copyOf(specs);
    }

    /** 默认命令集，按展示顺序返回不可变列表。 */
    public static CommandCatalog defaults() {
        return new CommandCatalog(DEFAULTS);
    }

    public List<Spec> all() {
        return specs;
    }

    /**
     * 按标题、描述、关键词与 id 做不区分大小写的子串匹配；空查询返回全部。
     *
     * <p>不按「拼音首字母」等规则扩展：关键词已由注册方显式声明，避免搜索行为隐式漂移。
     */
    public List<Spec> filter(String query) {
        if (query == null || query.isBlank()) {
            return specs;
        }
        String q = query.strip().toLowerCase(Locale.ROOT);
        return specs.stream().filter(spec ->
                contains(spec.id(), q) || contains(spec.title(), q) || contains(spec.description(), q)
                        || spec.keywords().stream().anyMatch(keyword -> contains(keyword, q)))
                .toList();
    }

    private static boolean contains(String value, String lowerQuery) {
        return value.toLowerCase(Locale.ROOT).contains(lowerQuery);
    }

    /** 按命令模式与运行时状态判定是否可用，供面板禁用对应条目。 */
    public boolean enabled(Spec spec, boolean busy, boolean assembled) {
        return switch (spec.mode()) {
            case READ_ONLY, INTERACTIVE -> assembled;
            case MUTATING -> assembled && !busy;
        };
    }
}
