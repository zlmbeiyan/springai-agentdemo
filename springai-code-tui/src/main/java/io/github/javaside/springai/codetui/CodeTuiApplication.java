package io.github.javaside.springai.codetui;

import io.github.javaside.springai.codetui.agent.AgentTools;
import io.github.javaside.springai.codetui.agent.llm.AnthropicProvider;
import io.github.javaside.springai.codetui.agent.CodingAgent;
import io.github.javaside.springai.codetui.agent.llm.DeepSeekProvider;
import io.github.javaside.springai.codetui.agent.llm.LlmProvider;
import io.github.javaside.springai.codetui.agent.llm.LlmTimeouts;
import io.github.javaside.springai.codetui.agent.llm.ModelPreference;
import io.github.javaside.springai.codetui.agent.llm.OpencodeGoProvider;
import io.github.javaside.springai.codetui.agent.llm.OpenAiProvider;
import io.github.javaside.springai.codetui.agent.llm.ProviderRegistry;
import io.github.javaside.springai.codetui.agent.llm.QwenProvider;
import io.github.javaside.springai.codetui.agent.llm.StreamIdleTimeoutProvider;
import io.github.javaside.springai.codetui.agent.llm.StreamRetryConfig;
import io.github.javaside.springai.codetui.agent.llm.UsageRecordingProvider;
import io.github.javaside.springai.codetui.agent.llm.ZhipuProvider;
import io.github.javaside.springai.codetui.agent.goal.ChatClientGoalEvaluator;
import io.github.javaside.springai.codetui.agent.goal.GoalConfig;
import io.github.javaside.springai.codetui.agent.goal.GoalEvaluationRunner;
import io.github.javaside.springai.codetui.agent.goal.GoalEvaluator;
import io.github.javaside.springai.codetui.agent.goal.GoalManager;
import io.github.javaside.springai.codetui.agent.mcp.McpRegistry;
import io.github.javaside.springai.codetui.agent.permission.DangerousPaths;
import io.github.javaside.springai.codetui.agent.permission.PermissionConfig;
import io.github.javaside.springai.codetui.agent.permission.PermissionConfigLoader;
import io.github.javaside.springai.codetui.agent.permission.PermissionEngine;
import io.github.javaside.springai.codetui.agent.permission.PermissionMode;
import io.github.javaside.springai.codetui.agent.seam.AgentListener;
import io.github.javaside.springai.codetui.agent.session.FileSessionRepository;
import io.github.javaside.springai.codetui.agent.session.TokenUsageAccumulator;
import io.github.javaside.springai.codetui.agent.state.ConversationState;
import io.github.javaside.springai.codetui.agent.trace.TraceRecorder;
import io.github.javaside.springai.codetui.agent.trace.TracingAgentListener;
import io.github.javaside.springai.codetui.agent.trace.TracingProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.bridge.SLF4JBridgeHandler;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * 装配入口 —— 把模型 / 工具 / 会话接成真实 {@link CodingAgent}，交给 UI 消费者使用。
 *
 * <p>交互入口只有桌面端（{@code springai-code-tui-desktop}）：本类不再有 {@code main}，
 * TUI 与 headless 两条命令行形态已移除。{@link #assemble} 是桌面端唯一调用的装配方法。
 */
public class CodeTuiApplication {

    private static final Logger log = LoggerFactory.getLogger(CodeTuiApplication.class);

    /**
     * 把 JUL 日志桥到 SLF4J（OkHttp 等第三方库仍走 JUL）。
     *
     * <p>原先在 {@code main} 里做；命令行入口移除后由桌面端启动器调用一次。必须先移除旧
     * handlers 再安装：重复调用只保留一个桥接，避免同一条日志记两遍。logback.xml 刻意没有
     * console appender，所以不桥接的 JUL 日志在 GUI 下会直接丢失。
     */
    public static void installJulBridge() {
        SLF4JBridgeHandler.removeHandlersForRootLogger();
        SLF4JBridgeHandler.install();
    }

    /** {@code --permission-mode} 的参数名（取值 {@code plan}/{@code default}/{@code acceptEdits}）。 */
    private static final String PERMISSION_MODE_FLAG = "--permission-mode";

    /**
     * 回合序号：进程级唯一，跨装配（重连/换模型/换 Key）持续递增。
     *
     * <p>曾经在 assemble() 里 {@code new AtomicLong()}：额度用尽换 Key 重连后计数归零，
     * 两条用户消息都拿到 turnId=1——追踪 JSONL 互相覆盖，气泡按钮点第二条被当成第一条而关闭。
     * 计数是进程内标识，不需要跨重启持久化（重启后回放的历史消息不带 turnId、也不挂追踪按钮）。
     */
    private static final AtomicLong TURN_IDS = new AtomicLong();

    /** 取下一个进程内回合 id（装配与测试共用；0 保留给「无回合」）。 */
    public static long nextTurnId() {
        return TURN_IDS.incrementAndGet();
    }

    /**
     * {@link #assemble} 的产物：调用方（TUI 的 main / headless 的 Runner）继续运行所需的句柄，
     * 外加 TUI 开场提示块要的两组会话事实（wantContinue/latestPresent）。
     * public：headless 包生产消费（非为测试放宽）。
     */
    public record Assembled(
            ProviderRegistry registry,
            TokenUsageAccumulator usage,
            McpRegistry mcpRegistry,
            GoalEvaluationRunner goalRunner,
            AgentTools.AgentRuntime runtime,
            CodingAgent agent,
            boolean wantContinue,
            boolean latestPresent,
            TraceRecorder trace) {
    }

    /**
     * main 与 headless（-p）共用的公共装配段：provider 注册表 → 上次模型恢复 → 权限引擎
     * （开场通告经 {@code notice}，TUI 落 scrollback / headless 走 stderr）→ 生命周期钩子
     * （SessionStart 同步跑，两模式共用）→ MCP → goal 三件 → runtime/agent 构造与接线
     * （wireGoal/wireTodoReminder 仅 {@code tuiMode}——headless 不接 goal/todo 提醒线；
     * wireHooks 两模式都接——Stop 钩子不挑交互形态）。key 缺失与装配失败的处置见方法体内注记。
     *
     * <p><b>绝不 System.exit</b>：真机冒烟要能在同 JVM 里直调 run()，进程内退出会杀死它；
     * 退出决定权归调用方——TUI 的 main 判 null 后 return（原「打印+return」语义不变），
     * headless 的 Runner 判 null 返回 1、由 main System.exit。</p>
     *
     * <p><b>失败路径的资源纪律</b>：McpRegistry.init 之后的装配步骤抛异常时，catch 内先关
     * MCP 与 goal 池再原样 rethrow——init 已可能拉起子进程，不能让它们变孤儿；成功路径不关
     * （资源交给调用方用：TUI 整场、headless 一回合），故是 catch-关闭-rethrow 而非 finally。</p>
     *
     * <p>public：headless 包生产消费（非为测试放宽）。</p>
     *
     * @param args      启动参数（权限开关、-c 等从中解析）
     * @param root      工作区根目录
     * @param listener  UI 接缝：TUI 传 ConversationState，headless 传它自己的监听器
     * @param notice    开场通告通道：TUI 传 {@code state::pushInfo}，headless 传 {@code System.err::println}
     * @param tuiMode   true=TUI（key 缺失走 stdout、接 goal/todo 提醒线）；false=headless（key 缺失走 stderr）
     * @param sessionId 会话 id（会话选择在两模式共用段完成，由调用方传入）
     * @return 装配产物；key 缺失时 null（文案已按 {@code tuiMode} 选通道打印）
     */
    public static Assembled assemble(String[] args, Path root, AgentListener listener,
                                      Consumer<String> notice, boolean tuiMode, String sessionId) {
        return assemble(args, root, listener, notice, tuiMode, sessionId, System.getenv());
    }

    /**
     * 同 {@link #assemble(String[], Path, AgentListener, Consumer, boolean, String)}，
     * 但 provider 的 key / base-url / 模型清单从给定 {@code env} 读取而非进程环境变量。
     *
     * <p><b>为什么需要这个重载</b>：桌面端允许在设置面板里填 key（用户双击 exe 时手上没有终端，
     * 没法 export 变量）。写进配置文件后必须能<b>立即生效</b>——让用户配完再重启一次进程，
     * 是「配了没反应」的经典体验。调用方把 {@code System.getenv()} 与设置文件合并后传进来即可。
     *
     * <p>只影响 provider 这一层：联网搜索 key、并发数、钩子等仍读 {@code System.getenv()}，
     * 那些是进阶开关，桌面端暂不暴露。
     */
    public static Assembled assemble(String[] args, Path root, AgentListener listener,
                                      Consumer<String> notice, boolean tuiMode, String sessionId,
                                      Map<String, String> env) {
        // 多家 provider：谁配了 key 谁 available。至少需一家可用（通常 DeepSeek）。
        // base-url 可选：配了 *_BASE_URL 就覆盖，否则用各家内置默认（便于走代理/私有网关）。
        // 模型清单可选：配了 *_MODELS（逗号分隔，首项为默认模型）就覆盖，否则用各家内置清单。
        // 状态目录迁移（幂等）：把旧版本写在 <root>/.codetui 里的会话/记忆/偏好复制到用户目录。
        // 必须早于任何读取（会话仓库、记忆工具、模型偏好），否则第一次启动会看起来「历史全丢了」。
        io.github.javaside.springai.codetui.agent.storage.CodeTuiHome.ensureProjectState(root);
        TokenUsageAccumulator usageAccumulator = new TokenUsageAccumulator();   // 会话级 token 采集（主/子/摘要共享）
        // 执行追踪：与 usage 同层，主/子/摘要三条路径共用一份（都经 provider 装饰链）。
        // 旁挂功能——记录器只在内存追加，不碰 IO，任何一环失败都不该影响对话。
        TraceRecorder traceRecorder = new TraceRecorder();
        ProviderRegistry registry;
        try {
            registry = createProviderRegistry(root, env, usageAccumulator, traceRecorder);
        } catch (IllegalStateException e) {
            // key 缺失：双模式统一「打印中文文案 + return null」，绝不 System.exit（退出决定权归调用方，
            // 见方法 javadoc）。通道按 tuiMode 分流——TUI 保持原 stdout 文案；headless 的 stdout 只有
            // 最终回复，提示类输出全走 stderr（spec 定案）。
            // 边缘差异（有意接受）：key 检测原在 main 的会话选择之前，抽出后随调用方落位到会话选择之后——
            // 无 key 且 --resume/-c 冲突的机器上报错先后翻转、无 key 机器也会先扫会话目录；两者都以退出收场，无害。
            if (tuiMode) {
                System.out.println("⚠️  未检测到任何可用大模型 key。请至少配置一个：" +
                        "DEEPSEEK_API_KEY / ZHIPU_API_KEY / DASHSCOPE_API_KEY / ANTHROPIC_API_KEY / OPENAI_API_KEY / OPENCODE_GO_API_KEY，再运行。");
            } else {
                System.err.println("⚠️  未检测到任何可用大模型 key。请至少配置一个：" +
                        "DEEPSEEK_API_KEY / ZHIPU_API_KEY / DASHSCOPE_API_KEY / ANTHROPIC_API_KEY / OPENAI_API_KEY / OPENCODE_GO_API_KEY，再运行。");
            }
            return null;
        }

        restoreLastModel(registry, root, notice);                 // 上次用的模型（~/.codetui/model.json）
        // 进程级共享：重连/换模型重新 assemble 时回合 id 继续递增，不回到 0（见 TURN_IDS 注释）
        AtomicLong activeTurnId = TURN_IDS;

        // 权限引擎：整个进程<b>只有这一个</b>，三处装配点（AgentTools 装饰循环 / buildMemoryTools /
        // McpRegistry.decorate）共用它。必须建在 McpRegistry.init <b>之前</b>——MCP 工具在 init 里
        // 就被发现并装饰，那时就得拿到引擎；「MCP 工具延迟装饰」不是替代方案（运行期 /mcp 新启用的
        // server 会漏掉整层权限）。
        // 顺序上还有两件事在这之前落定：① --dangerously-skip-permissions 在任何工具可能执行之前就已解析，
        // ② 配置加载不会抛（PermissionConfigLoader 的降级契约：文件坏了就整份跳过并 WARN），
        // 故没有「引擎还没读到配置就先放行了几次」的窗口。
        boolean skipPermissions = hasBypassFlag(args);
        PermissionConfig permissionConfig = PermissionConfigLoader.load(root);
        PermissionMode cliMode = startupMode(args);
        // 优先级：--dangerously-skip-permissions > --permission-mode > 配置文件 defaultMode。
        // 前者是显式的「我知道我在做什么」，不该被一个同时出现的 --permission-mode plan 悄悄改掉语义。
        PermissionMode startMode = skipPermissions ? PermissionMode.BYPASS
                : (cliMode != null ? cliMode : permissionConfig.defaultMode());
        PermissionEngine permissionEngine = new PermissionEngine(root, permissionConfig, startMode);
        if (skipPermissions) {
            notice.accept("⚠ 已启用 --dangerously-skip-permissions：除 deny 规则与内置危险检查外，"
                    + "全部工具调用不再询问。");
            if (cliMode != null) {
                notice.accept("• 已忽略 --permission-mode " + cliMode.label()
                        + "：--dangerously-skip-permissions 优先级更高。");
            }
        } else if (startMode == PermissionMode.PLAN) {
            notice.accept("⏸ 已进入计划模式：只能读取和探索，产出计划后经你批准才会动手。");
        }
        String rootNotice = overBroadRootNotice(root);
        if (!rootNotice.isEmpty()) {
            notice.accept(rootNotice);
        }

        // 诊断开关可见性（Terminal.app 崩溃诱因二分）：任一开关开启时开场明示，
        // 避免「以为开了其实没开」让二分结论失真。三个开关默认全关=行为与主线一致。
        String diagToggles = diagnosticTogglesNotice();
        if (!diagToggles.isEmpty()) {
            notice.accept("⚠ 渲染诊断开关生效中：" + diagToggles + "（用于 Terminal.app 崩溃定位，勿长期开启）");
        }

        // 生命周期钩子（hooks）：两层加载 + 项目层信任判定（活单实例，信任态可运行期翻转）。
        // 建在 McpRegistry.init 之前：goal 三件之前均可，放 init 前保持「init 已可能拉起子进程」的
        // 孤儿防线边界不变——registry 不起进程，位置无资源约束。SessionStart 同步跑（阻塞可接受）；
        // 未信任通告/mtime 警告/钩子失败回执经 notice 通道，TUI 落 scrollback / headless 走 stderr 天然分流。
        io.github.javaside.springai.codetui.agent.hooks.HookRegistry hookRegistry =
                io.github.javaside.springai.codetui.agent.hooks.HookRegistry.load(root);
        if (hookRegistry.projectLayerUntrusted()) {
            notice.accept("⚠ 项目层 hooks.json 未信任，其钩子已跳过——/hooks 查看并信任");
        } else {
            String mtimeWarn = hookRegistry.projectFileMtimeNotice();
            if (!mtimeWarn.isEmpty()) notice.accept(mtimeWarn);
        }
        hookRegistry.runNotify(io.github.javaside.springai.codetui.agent.hooks.HookEvent.SESSION_START, notice);

        // MCP：启动期全量加载 .codetui/mcp.json（两层，含禁用项）→ 并行连接 enabled 项 → 发现+装饰工具。
        // 运行期 /mcp 可启停（详见 McpRegistry）。连接失败进 error 态、静默降级。
        // init 立即返回，连接在后台跑：实测一个远程 HTTP server 就要 5~8 秒，等它等的是一块空屏。
        // 「已发现 N 个工具」那行改由 registry 在全部连完时经 AgentListener.onMcpReady 回调补上
        // ——在这里同步算只会数到 0。
        // 追踪装饰器包在 UI 接缝外：所有回调原样转发给 listener，同时记一条事件。
        // 三处使用点（MCP 就绪通知 / 工具事件 / CodingAgent 主链）必须传同一份包装后的实例，
        // 否则工具事件会绕过追踪，时间线上只剩模型请求。
        AgentListener tracedListener = new TracingAgentListener(listener, traceRecorder);
        McpRegistry mcpRegistry = McpRegistry.init(root, tracedListener, permissionEngine);

        // goal 循环（spec §6/§7）：配置读 env 一次，状态机 / 评估调度器 / 评估器在此建成<b>唯一实例</b>，随后共享：
        // goalManager 经 build 第 7 参 → runtime.goalManager()（View goal 槽与 wireGoal 的 bindGoal
        // 都从这一份取）；goalRunner（评估线程池）与 goalEvaluator（裸 client 评估器）由 wireGoal 接进
        // agent。另建一个等于 UI 永远看不到真相（同 AgentRuntime.interjections 字段的先例措辞）。
        // goalRunner 建在 try 之外，失败路径 catch 里 close（与 mcpRegistry.close() 同一纪律）。
        GoalConfig goalConfig = GoalConfig.fromEnv();
        GoalManager goalManager = new GoalManager(goalConfig, usageAccumulator);
        GoalEvaluationRunner goalRunner = new GoalEvaluationRunner(goalConfig);
        GoalEvaluator goalEvaluator = ChatClientGoalEvaluator.create(registry, goalConfig);

        // 开场提示块要的两组会话事实（经 Assembled 带给调用方）：从 args/root 现算——签名里没有
        // 这两项，而 headless 调用方手里也没有 main 的局部变量。会话目录扫描只读文件名+mtime（瞬时），
        // 与 main 会话选择段里 catalog/latest 那两次扫描同类，不算新量级的开销。
        boolean wantContinue = hasContinueFlag(args);
        boolean latestPresent = FileSessionRepository
                .latestSessionId(io.github.javaside.springai.codetui.agent.storage.CodeTuiHome.sessions(root))
                .isPresent();

        // 从此处起装配 runtime/agent 直至 return：init() 已可能拉起子进程，任一装配步骤抛异常也不能
        // 让它们变孤儿（catch 内关闭后原样 rethrow，见方法 javadoc 的资源纪律）。
        AgentTools.AgentRuntime runtime;
        CodingAgent agent;
        try {
            // 唯一一次读 CODETUI_STREAM_RETRY：同一 cfg 同时喂给 build（L1 三元）与 CodingAgent 构造
            // （L2 白名单），结构上保证两层开关永不漂移（勿在此处或 build 内再 fromEnv 一次）。
            StreamRetryConfig cfg = StreamRetryConfig.fromEnv();
            runtime = AgentTools.build(registry, root, tracedListener, mcpRegistry, permissionEngine, cfg, goalManager,
                    hookRegistry);
            agent = new CodingAgent(registry, runtime.clients(), tracedListener, sessionId, activeTurnId,
                    runtime.sessionService(), runtime.manualStrategy(), runtime.tokenCountEstimator(),
                    runtime.skills(), runtime.skillTool(), runtime.sessionRepository(),
                    runtime.reloadableSkill(), runtime.subagentRunner(), runtime.fileExternalizer(),
                    mcpRegistry, runtime.permissionEngine(), runtime.visionModels(),
                    runtime.backgroundRegistry(), runtime.backgroundResults(), runtime.interjections(),
                    // 子 agent 重载协调者必须传 runtime 那一份（持有生产 Task/ParallelTasks 两代理）——
                    // 漏传不报错（null 合法），但 /reload 从此不重载子 agent、subagentsSummary() 恒空。
                    usageAccumulator, runtime.systemPromptTokens(), cfg, runtime.subagentReloader());
            // L1 两段式桥接线：装配期 build 已把 runtime.bridge() 包进主链 RetryingStreamChatModel，
            // 这里在 CodingAgent 构造完成后 bind（agent::onL1Retry 是包私有方法，跨包方法引用编译失败，
            // 故必须经 AgentTools.wireL1 在 agent 包内接线——见 wireL1 javadoc）。
            AgentTools.wireL1(runtime, agent);
            if (tuiMode) {
                // goal 三件套同一形状的两段式接线（bindGoal 包私有，经 wireGoal 在 agent 包内转接）：
                // agent 从此把回合错误/完成/清空通知 goal 状态机，并能倒扫会话尾供评估器取素材。
                // headless 不接——非交互回合没有 goal/todo 面板可喂。
                AgentTools.wireGoal(runtime, agent, goalRunner, goalEvaluator);
                // 任务面板过期提醒接线（镜像 wireGoal）：/clear 时 CodingAgent 经此清空装饰链共用的那份快照。
                AgentTools.wireTodoReminder(runtime, agent);
            }
            // 钩子 Stop 接线（bindHooks 包私有，经 wireHooks 在 agent 包内转接）：刻意在 if(tuiMode) 外——
            // headless 也走 assemble，Stop/SessionStart 须两模式都生效（spec 定案）。
            AgentTools.wireHooks(runtime, agent);
        } catch (Throwable t) {
            mcpRegistry.close();
            goalRunner.close();
            throw t;
        }
        return new Assembled(registry, usageAccumulator, mcpRegistry, goalRunner, runtime, agent,
                wantContinue, latestPresent, traceRecorder);
    }

    /** 按环境变量构建全部 provider 并加载工作区思考配置。供 main 与测试共用。 */
    static ProviderRegistry createProviderRegistry(Path root, Map<String, String> env) {
        return createProviderRegistry(root, env, new TokenUsageAccumulator());
    }

    /** 同 {@link #createProviderRegistry(Path, Map)}，额外注入会话级 token 累加器，并给每家 provider 包采集装饰器。 */
    static ProviderRegistry createProviderRegistry(Path root, Map<String, String> env,
                                                   TokenUsageAccumulator usageAccumulator) {
        return createProviderRegistry(root, env, usageAccumulator, new TraceRecorder());
    }

    /** 同上，外加执行追踪记录器（装配期唯一实例，主/子/摘要三条路径共享）。 */
    static ProviderRegistry createProviderRegistry(Path root, Map<String, String> env,
                                                   TokenUsageAccumulator usageAccumulator,
                                                   TraceRecorder traceRecorder) {
        Duration idleTimeout = LlmTimeouts.from(env::get).readTimeout();
        return new ProviderRegistry(java.util.List.of(
                wrap(new DeepSeekProvider(env.get("DEEPSEEK_API_KEY"), env.get("DEEPSEEK_BASE_URL"), env.get("DEEPSEEK_MODELS")), usageAccumulator, idleTimeout, traceRecorder),
                wrap(new ZhipuProvider(env.get("ZHIPU_API_KEY"), env.get("ZHIPU_BASE_URL"), env.get("ZHIPU_MODELS")), usageAccumulator, idleTimeout, traceRecorder),
                wrap(new QwenProvider(env.get("DASHSCOPE_API_KEY"), env.get("DASHSCOPE_BASE_URL"), env.get("DASHSCOPE_MODELS")), usageAccumulator, idleTimeout, traceRecorder),
                wrap(new AnthropicProvider(env.get("ANTHROPIC_API_KEY"), env.get("ANTHROPIC_BASE_URL"), env.get("ANTHROPIC_MODELS")), usageAccumulator, idleTimeout, traceRecorder),
                wrap(new OpenAiProvider(env.get("OPENAI_API_KEY"), env.get("OPENAI_BASE_URL"), env.get("OPENAI_MODELS")), usageAccumulator, idleTimeout, traceRecorder),
                wrap(new OpencodeGoProvider(env.get("OPENCODE_GO_API_KEY"), env.get("OPENCODE_GO_BASE_URL"), env.get("OPENCODE_GO_MODELS")), usageAccumulator, idleTimeout, traceRecorder)),
                io.github.javaside.springai.codetui.agent.thinking.ThinkingConfigStore.load(root));
    }

    /**
     * 装饰链由外到内：usage 采集 → 空闲超时 → 执行追踪 → provider。
     *
     * <p>usage 在最外层：超时前看到的最后一笔 usage 仍在错误传播前提交。
     * 追踪在超时内层：超时切断流时 {@code TracingChatModel} 会收到取消/错误信号并正常收口，
     * 时间线上留下一条「已取消」而不是凭空消失。
     */
    static LlmProvider wrap(LlmProvider provider, TokenUsageAccumulator accumulator, Duration idleTimeout) {
        return wrap(provider, accumulator, idleTimeout, new TraceRecorder());
    }

    static LlmProvider wrap(LlmProvider provider, TokenUsageAccumulator accumulator, Duration idleTimeout,
                            TraceRecorder traceRecorder) {
        return new UsageRecordingProvider(
                new StreamIdleTimeoutProvider(new TracingProvider(provider, traceRecorder), idleTimeout),
                accumulator);
    }

    /**
     * 过宽工作区的启动提示；正常 root 返回空串。
     *
     * <p><b>必须有这一行</b>：过宽时判定会变严格（工作区豁免失效），用户会突然多出很多审批。
     * 不说明原因的话，表现出来就是「这程序今天怎么老弹窗」——<b>静默变严格与静默失效同样糟</b>。
     */
    static String overBroadRootNotice(Path root) {
        if (!DangerousPaths.isOverBroadRoot(root)) {
            return "";
        }
        return "⚠ 当前工作区过宽（" + root + "）：「工作区内」不再作为豁免依据，"
                + "涉及系统位置的操作会照常询问。建议切到一个具体的项目目录再运行。";
    }

    /**
     * 诊断开关取值：system property 优先（启动参数 {@code --force-fullredraw} 等在 main 顶部
     * 落成 property，早于任何 UI 类加载），env 兜底；1/true/yes 为开。
     * （Boolean.parseBoolean 只认 "true"，"1" 会被静默判 false——历史事故，勿再用。）
     */
    public static boolean envFlag(String name) {
        String v = System.getProperty(name);
        if (v == null || v.isBlank()) {
            v = System.getenv(name);
        }
        return v != null && (v.equalsIgnoreCase("true") || v.equals("1") || v.equalsIgnoreCase("yes"));
    }

    /** 收集生效中的渲染诊断开关名；空串=无。 */
    static String diagnosticTogglesNotice() {
        return envFlag("CODETUI_INSERT_LINES") ? "INSERT_LINES(旧插行模式)" : "";
    }

    /**
     * 恢复上次用的模型（{@code <root>/.codetui/model.json}）。
     *
     * <p><b>为什么是「构造完 registry 之后 select」而不是做成构造入参</b>：
     * {@link ProviderRegistry} 不该认识磁盘，且改构造签名要牵动全部调用点与测试。
     * 构造后 select 还白送一个失效检测——{@code select()} 对未知模型是<b>静默忽略</b>的，
     * 所以 select 完比一下 {@code activeModelId()} 是不是等于要恢复的那个，
     * 不等就说明「这个模型现在用不了了」。不需要新增任何 API。
     * （那条静默忽略的行为由 {@code ProviderRegistryTest.selectUnknownModelIsIgnored} 钉着。）
     *
     * <p><b>必须在调用方建好通告器之后调用</b>：回退提示要经 {@code notice} 落进开场
     * scrollback（TUI 传 {@code state::pushInfo}，与权限模式的开场提示同一条路）或
     * stderr（headless）。
     *
     * <p><b>与 {@code -c} 正交</b>：模型记忆独立于会话恢复，不带 {@code -c} 的默认启动
     * 照样生效——那正是这个功能存在的理由。
     *
     * <p><b>回退时刻意不清掉盘上那条记录</b>，于是只要用户不再选一次模型，
     * 每次启动都会看到同一句「已回退」。这是<b>有意的</b>：清掉的代价是——你只是临时
     * 注释掉一个 key 跑一次，回头把 key 加回来，记忆已经没了。让提示重复出现，
     * 远好过替用户「忘掉」他明确选过的东西。
     *
     * <p><b>也该留在 {@code AgentTools.build} 之前（潜伏约束，今天还咬不到人）</b>：
     * {@code build} 会把 {@code registry.active().id()} <b>快照</b>进
     * {@code AgentRuntime.activeProviderId}。挪到 build 之后，跨家恢复时那份快照就是恢复<b>前</b>
     * 那一家。今天没有实际后果——读这个快照的只有 {@code AgentRuntime.client()}，
     * 而它<b>只在测试里</b>被调用；生产路径每回合现取
     * （{@code CodingAgent.submit} 走 {@code clientsByProvider.get(active.id())}）。
     * 写在这里是因为「哪天有人让生产代码用上 {@code client()}」和「哪天有人挪动这行」
     * 是两件独立的事，凑到一起才出事，而那时谁都不会想到看这个方法。
     */
    static void restoreLastModel(ProviderRegistry registry, Path root, Consumer<String> notice) {
        Optional<ModelPreference.Choice> remembered = ModelPreference.read(root);
        if (remembered.isEmpty()) {
            return;                            // 首次运行：走原有行为，一个字都不多说
        }
        ModelPreference.Choice choice = remembered.get();
        if (choice.providerId() != null) {
            // 新格式：精确按 provider + model 恢复，避免同名模型恢复到靠前的那家。
            registry.select(choice.providerId(), choice.modelId());
            if (!choice.modelId().equals(registry.activeModelId())
                    || !choice.providerId().equals(registry.active().id())) {
                notice.accept("• 上次用的模型 " + choice.providerId() + "/" + choice.modelId()
                        + " 现在不可用，已回退到 " + registry.active().id() + "/"
                        + registry.activeModelId() + "。");
            }
            return;
        }
        // 旧格式：只有裸 modelId，provider 未知，回退到「列表序靠前」的 provider（与旧行为一致）。
        String id = choice.modelId();
        registry.select(id);
        if (!id.equals(registry.activeModelId())) {
            notice.accept("• 上次用的模型 " + id + " 现在不可用，已回退到 "
                    + registry.activeModelId() + "。");
        }
    }

    /** 是否带续跑启动选项（仿 Claude Code 的 -c / --continue）。 */
    private static boolean hasContinueFlag(String[] args) {
        for (String a : args) {
            if ("-c".equals(a) || "--continue".equals(a)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 是否带「跳过权限检查」启动选项（仿 Claude Code 的 {@code --dangerously-skip-permissions}）。
     *
     * <p><b>必须整串精确相等</b>：前缀相近的参数（{@code --dangerously-skip}）不得误判成开了裸奔模式。
     *
     * <p><b>它只决定「起步于 BYPASS」，不再是唯一入口</b>：BYPASS 已在 {@code Shift+Tab} 环上四档平权
     * （见 {@link PermissionMode#next()}），运行期不带本参数也切得进去。本参数保留的意义只剩
     * 「启动即裸奔」——半无人值守的脚本化启动仍需要它。
     */
    static boolean hasBypassFlag(String[] args) {
        for (String a : args) {
            if ("--dangerously-skip-permissions".equals(a)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 解析 {@code --permission-mode <值>} 或 {@code --permission-mode=<值>}；无/非法/想进 BYPASS 一律返回 null
     * （调用方回退到配置文件的 {@code defaultMode}）。
     *
     * <p><b>刻意不认 {@code bypass}</b>：<b>启动即裸奔</b>只该有一个显眼的开关
     * （{@code --dangerously-skip-permissions}）。这里认了它，那道开关就多出一个不显眼的同义词——
     * 用户看着命令行以为只是「选了个模式」。运行期切进 BYPASS 是另一回事：用户当面按 {@code Shift+Tab}、
     * 在场、有意图，那条路四档平权、不受本方法约束。
     *
     * <p><b>必须整串精确相等</b>：{@code --permission-modex} 这种前缀相近的参数不得误判
     * （与 {@link #hasBypassFlag} 同纪律）。
     */
    static PermissionMode startupMode(String[] args) {
        String raw = null;
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (PERMISSION_MODE_FLAG.equals(a)) {
                if (i + 1 >= args.length) {
                    return null;                       // 缺值：别读到越界，也别猜
                }
                // 下一个参数是另一个选项（如 `--permission-mode --continue`）→ 当缺值处理。
                // 否则会把 `--continue` 当成模式名，认不出后静默回退——而 hasContinueFlag 仍会
                // 独立扫到它，于是「模式被忽略、continue 照常生效」，用户看不出自己漏写了值。
                if (args[i + 1] != null && args[i + 1].startsWith("--")) {
                    log.warn("--permission-mode 后面跟的是另一个选项（{}），当作没给值处理。", args[i + 1]);
                    return null;
                }
                raw = args[i + 1];
                break;
            }
            if (a != null && a.startsWith(PERMISSION_MODE_FLAG + "=")) {
                raw = a.substring(PERMISSION_MODE_FLAG.length() + 1);
                break;
            }
        }
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String v = raw.trim();
        if (PermissionMode.BYPASS.name().equalsIgnoreCase(v)) {
            log.warn("--permission-mode 不接受 bypass：--dangerously-skip-permissions 已经是"
                    + "「启动即进该档」的写法，不再设第二条等价路径（运行期 Shift+Tab 切进去是允许的）。已忽略。");
            return null;
        }
        for (PermissionMode m : PermissionMode.values()) {
            if (m.name().equalsIgnoreCase(v)) {
                return m;
            }
        }
        if ("acceptEdits".equalsIgnoreCase(v)) {       // 兼容 Claude Code 风格的小驼峰
            return PermissionMode.ACCEPT_EDITS;
        }
        log.warn("未知 --permission-mode='{}'，已忽略。可选值：default / acceptEdits / plan。", v);
        return null;
    }

}
