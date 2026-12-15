package io.github.javaside.springai.codetui.desktop;

import io.github.javaside.springai.codetui.CodeTuiApplication;
import io.github.javaside.springai.codetui.agent.goal.GoalManager;
import io.github.javaside.springai.codetui.agent.goal.GoalStateSnapshot;
import io.github.javaside.springai.codetui.agent.permission.PermissionMode;
import io.github.javaside.springai.codetui.agent.session.ContextStats;
import io.github.javaside.springai.codetui.desktop.view.ComposerPane;
import io.github.javaside.springai.codetui.desktop.view.ConversationView;
import io.github.javaside.springai.codetui.desktop.view.ModalCoordinator;
import io.github.javaside.springai.codetui.desktop.view.ModelPicker;
import io.github.javaside.springai.codetui.desktop.view.StatusBarPane;
import io.github.javaside.springai.codetui.desktop.view.TracePanel;
import io.github.javaside.springai.codetui.desktop.trace.TraceIds;
import io.github.javaside.springai.codetui.desktop.trace.TraceStore;
import io.github.javaside.springai.codetui.agent.state.ConversationState;
import io.github.javaside.springai.codetui.agent.state.ReplayTurn;
import javafx.animation.AnimationTimer;
import javafx.application.Platform;
import javafx.stage.Window;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.Message;
import reactor.core.Disposable;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 桌面端的帧驱动控制器：把 {@code ConversationState} 的脏位翻译成 WebView 更新，
 * 并承接输入、停止与排队出队。
 *
 * <p><b>为什么用 AnimationTimer 拉取而不是事件推送</b>：流式 token 每 token 一次回调，
 * 逐条 {@code Platform.runLater} 会打爆 FX 事件队列（界面越跑越卡直到无响应）。
 * 这里每帧只取一次脏位、一次 drain，代价恒定。
 *
 * <p><b>线程纪律</b>：{@link #tick()} 与 UI 方法都在 FX 线程；
 * {@code state.pushInfo} 可从任意线程调用（内部同步 + publish）；
 * 装配在后台线程完成，结果经 {@code Platform.runLater} 回到 FX 线程。
 */
public final class DesktopController {

    private static final Logger log = LoggerFactory.getLogger(DesktopController.class);

    private final ConversationState state;
    private final DesktopUiListener listener;
    private final ConversationView conversation;
    private final ComposerPane composer;
    private final DesktopSessionBridge bridge;
    private final ModalCoordinator modal;
    private final StatusBarPane statusBar;
    private final AnimationTimer timer;

    private volatile CodeTuiApplication.Assembled assembled;
    /**
     * 装配代次：每次发起装配自增，worker 回来时对不上就丢弃。
     *
     * <p>切换会话是「先清屏、再异步装配」。用户快速连点两条历史会话时会有两个 worker 并发，
     * 先发的那次完全可能后回来——它会把 {@code assembled} 覆盖成<b>上一个会话</b>的装配，
     * 而回放用的是 {@code currentSessionId}（新会话），于是「历史加载不出来 / 内容对不上」。
     * 迟到的结果还会把旧会话的 MCP 子进程与 goal 线程池带进来，所以必须显式关掉再丢弃。
     */
    private volatile long assembleSeq;
    private volatile Disposable currentTurn;
    private volatile Path root;
    private volatile String currentSessionId;
    /**
     * 最近一次装配用的合并环境（设置文件 + 进程环境）。
     *
     * <p>换会话、重连都必须沿用它：桌面端的 key 通常填在设置面板里、写进
     * {@code ~/.codetui/desktop-settings.env}，进程环境里并没有。退回 {@code System.getenv()}
     * 会让装配因「没有 key」返回 null——表现就是「点历史会话，历史不加载」。
     */
    private volatile Map<String, String> env = System.getenv();
    /**
     * 设置页生成的装配启动参数（当前只有 {@code --permission-mode}）。
     * 起装配线程前取快照，避免与设置保存并发时读到半个数组。
     */
    private volatile String[] launchArgs = new String[0];
    /** 思考增量基线：核心的 {@code reasoning} 是回合级累积串，这里只负责算出「这一帧该追加什么」。 */
    private final ReasoningBaseline reasoningBaseline = new ReasoningBaseline();
    /** 当前是否有一个展开中的思考块（已推送过、还没折叠）。 */
    private boolean reasoningOpen;
    /**
     * 历史重放待注入的思考（按用户轮次）。只在重放后的第一帧消费一次。
     *
     * <p>放在这里而不是直接改 {@code ConversationState}：核心只认 {@code Message}，
     * 思考过程根本不在消息里（见 {@code ReasoningLog} 的类注释）。
     */
    private List<String> pendingHistoryReasoning;
    /** 装配完成时是否重放会话历史：换会话要重放，仅改设置重连不要（对话区已有内容）。 */
    private volatile boolean replayOnAttach = true;
    /** 装配落定通知（成功/无 key/异常都算）：冒烟种子靠它排在清屏之后，默认空操作。 */
    private Runnable onAssembleSettled = () -> { };
    /**
     * 用户主动切到了某个会话：这次装配若读不到历史，必须说出来。
     *
     * <p>静默的空白无法与「这个会话本来就是空的」区分——用户看到的是「记录没了」，
     * 而真正的原因（文件读失败 / 会话 id 对不上）只留在日志里，而桌面端没有控制台。
     */
    private boolean expectHistory;
    private Consumer<String> onSessionChanged = id -> { };
    /** 右侧追踪面板；未接入时为 null（冒烟与早期启动路径都可能还没建）。 */
    private TracePanel tracePanel;
    /** 点用户气泡追踪按钮时显示面板（显隐逻辑在 Launcher，这里只触发）。 */
    private Runnable onOpenTrace = () -> { };
    /** 本回合的追踪存档 ID（跨重启唯一，由 submitNow 生成；-1 表示还没开始回合）。 */
    private long currentTraceId = -1L;
    /** 关闭面板：面板 ✕ 或再点同一条消息时触发（清高亮 + 隐藏）。 */
    private Runnable onCloseTrace = () -> { };
    /** 显隐决策：点同一条关掉、点另一条切换，纯状态机可单测。 */
    private final io.github.javaside.springai.codetui.desktop.view.TraceToggle traceToggle =
            new io.github.javaside.springai.codetui.desktop.view.TraceToggle();
    private boolean wasIdle = true;
    private boolean lastBusy;
    /** 状态行节流计数：无脏位时每 10 帧刷一次（配额倒计时/后台任务数需要周期性更新）。 */
    private int statusFrame;
    private long turnStartedNanos;
    private java.time.Instant turnStartedAt;
    private io.github.javaside.springai.codetui.agent.session.TokenUsageAccumulator.Snapshot usageAtTurnStart;
    private int completedTurns;
    private long totalTurnNanos;

    public DesktopController(ConversationState state, DesktopUiListener listener,
                             ConversationView conversation, ComposerPane composer,
                             StatusBarPane statusBar, Window owner) {
        this.state = state;
        this.listener = listener;
        this.conversation = conversation;
        this.composer = composer;
        this.statusBar = statusBar;
        this.bridge = new DesktopSessionBridge(state, this::submitNow);
        // 审批 / 提问 / 计划都铺在对话流里（不再弹独立窗口），所以这里要的是对话区而不是 owner
        this.modal = new ModalCoordinator(bridge, conversation);

        state.setUiChangeListener(listener);
        composer.setOnSend(this::submit);
        composer.setOnStop(this::stop);
        composer.setOnCommand(this::submit);

        this.timer = new AnimationTimer() {
            @Override
            public void handle(long now) {
                tick();
            }
        };
    }

    public void start() {
        timer.start();
    }

    /**
     * 装配 Agent（后台线程；失败与无 key 都只提示，不弹异常框）。
     *
     * <p>沿用最近一次合并环境，而不是 {@code System.getenv()}：见 {@link #env}。
     */
    public void assembleAsync(Path root, String sessionId) {
        assembleAsync(root, sessionId, env);
    }

    /**
     * 同 {@link #assembleAsync(Path, String)}，但 provider 的 key 从 {@code env} 取。
     *
     * <p>桌面端把「设置面板里填的值 + 进程环境变量」合并后传进来，所以用户在面板里保存完
     * 就能直接重连，不必重启进程。
     */
    /**
     * 注册装配落定通知：成功 attach、无 key 返回 null、装配异常三条路径都会触发。
     *
     * <p>冒烟的种子灌入靠它排在 {@code attach} 的清屏之后——早于清屏灌的种子会被整体冲掉。
     * 回调在 JavaFX Application Thread 执行（与 attach 同一线程），可直接操作对话区。
     */
    public void setOnAssembleSettled(Runnable listener) {
        this.onAssembleSettled = listener == null ? () -> { } : listener;
    }

    public void assembleAsync(Path root, String sessionId, Map<String, String> env) {
        this.root = root;
        this.currentSessionId = sessionId;
        this.env = env == null ? System.getenv() : env;
        long seq = ++assembleSeq;
        String[] argsSnapshot = launchArgs.clone();
        log.info("发起装配：session={}，seq={}，args={}", sessionId, seq, String.join(" ", argsSnapshot));
        Thread worker = new Thread(() -> {
            try {
                CodeTuiApplication.Assembled result = CodeTuiApplication.assemble(
                        argsSnapshot, root, state, state::pushInfo, true, sessionId, env);
                if (result == null) {
                    // 走输入区上方的引导条，不进对话流：写进对话流就是一条永久记录，用户配好 key、
                    // 连上模型之后它还挂在那儿，每重连一次再多一条，自相矛盾。
                    Platform.runLater(() -> {
                        if (seq == assembleSeq) {
                            composer.showKeyHint(
                                    "尚未配置任何模型 API Key：点左下角「⚙ 设置」填一家（如 DeepSeek）即可开始。");
                        }
                        onAssembleSettled.run();     // 无 key 也是一次落定：此后不会再有清屏
                    });
                    return;
                }
                Platform.runLater(() -> {
                    if (seq != assembleSeq) {
                        log.info("丢弃迟到装配：seq={}（当前 {}）", seq, assembleSeq);
                        discardStale(result);   // 用户已经切走：迟到的那份不能接管界面
                        return;
                    }
                    attach(result);
                    onAssembleSettled.run();        // attach 里的清屏已跑完，此时灌种子才留得住
                });
            } catch (Throwable t) {
                if (seq == assembleSeq) {
                    log.error("桌面端装配失败", t);
                    state.pushInfo("装配失败：" + t);
                    // 这里还在 worker 线程，种子要碰 WebView DOM，必须切回 FX 线程再通知
                    Platform.runLater(() -> onAssembleSettled.run());
                }
            }
        }, "desktop-assemble");
        worker.setDaemon(true);
        worker.start();
    }

    /** 设置页更新权限模式后写入的装配启动参数（下次装配生效）。 */
    public void setLaunchArgs(String[] args) {
        this.launchArgs = args == null ? new String[0] : args.clone();
    }

    /**
     * 运行期应用权限模式（设置页保存后即时生效，不必重连）。
     * 还没装配/已断开时是 no-op：下次装配会带着 {@link #setLaunchArgs} 里的参数重新生效。
     */
    public void applyPermissionMode(PermissionMode mode) {
        CodeTuiApplication.Assembled current = assembled;
        if (current == null || mode == null) {
            return;
        }
        current.runtime().permissionEngine().setMode(mode);
    }

    /**
     * 按新设置重新装配（设置面板保存后调用）。
     *
     * <p>必须先关掉旧装配的 MCP 子进程与 goal 线程池：它们挂在旧 registry 上，
     * 不关就每保存一次泄漏一批进程。
     *
     * <p>不重放会话历史——用户只是改了 key，对话区里已有的内容不该再刷一遍。
     */
    public void reassemble(Map<String, String> env) {
        Path workspace = root;
        String sessionId = currentSessionId;
        if (workspace == null || sessionId == null) {
            return;                                    // 还没完成首次装配，等首次装配走完即可
        }
        SessionSwitchGuard.cancelRunningTurn(state);
        CodeTuiApplication.Assembled old = assembled;
        this.assembled = null;
        composer.setAssembled(false);                  // 重连期间禁用能力面板，避免命令打到旧装配
        if (old != null) {
            old.mcpRegistry().close();
            old.goalRunner().close();
        }
        this.replayOnAttach = false;
        this.expectHistory = false;                    // 重连不重放，别把用户的会话清空误报成「记录没了」
        state.pushInfo("正在按新设置重新连接模型…");
        assembleAsync(workspace, sessionId, env);
    }

    /**
     * 迟到的装配结果：用户已经切到别的会话了，这份不能接管界面。
     *
     * <p>但仍必须关掉它拉起的资源——{@code assemble} 可能已经起了 MCP 子进程与 goal 线程池，
     * 直接丢掉就是每快速切一次会话泄漏一批进程（与 {@code reassemble} 的收尾纪律同一理由）。
     */
    private static void discardStale(CodeTuiApplication.Assembled stale) {
        try {
            stale.mcpRegistry().close();
            stale.goalRunner().close();
        } catch (RuntimeException e) {
            log.warn("关闭迟到装配的资源失败（{}）", e.toString());
        }
    }

    void attach(CodeTuiApplication.Assembled result) {
        log.info("装配完成：session={}，重放历史={}", currentSessionId, replayOnAttach);
        this.assembled = result;
        composer.setAssembled(true);                   // 能力面板据此启用只读/写命令
        composer.hideKeyHint();                        // 已连上模型，「去配 key」的引导就没有意义了
        if (replayOnAttach) {
            // 清屏放在这里而不是 switchSession：装配是异步的，清屏与回放之间隔着一整个装配期。
            // 装配慢、读历史为空、回放抛异常——任何一种都会留下「一片空白且旧内容已不可恢复」，
            // 这正是用户看到「切个会话记录全没了」的原因。清屏必须在确认拿到装配结果之后。
            //
            // 连 Error 一起兜：追踪/回放链路里缺 class（NoClassDefFoundError）不会走 RuntimeException 分支，
            // 以前就那样直接从 runLater 逃掉——桌面端没有控制台，用户只看到一片空白，连日志都没有。
            try {
                resetViewForSession();
                replayIfResumed(result);
            } catch (RuntimeException | Error e) {
                log.warn("恢复会话历史失败（{}）", e.toString());
                state.pushInfo("恢复会话历史失败：" + e);
            }
        }
        // 显示中文家名而不是 provider id：`qwen/deepseek-v4.1-flash` 这种「通义千问配了
        // deepseek 模型名」的组合，用 id 显示几乎看不出问题，中文名一眼就能发现填错了页签。
        state.pushInfo("已连接模型：" + providerLabel(result.registry().active().id())
                + " / " + result.registry().activeModelId());
        Path workspace = root;
        if (workspace != null) {
            composer.setModelPicker(new ModelPicker(result.registry(), workspace));
        }
    }

    /** provider id → 设置面板里显示的中文名；未知 id 原样返回。 */
    private static String providerLabel(String providerId) {
        for (DesktopSettings.Provider provider : DesktopSettings.PROVIDERS) {
            if (provider.id().equals(providerId)) {
                return provider.label();
            }
        }
        return providerId;
    }

    /**
     * 恢复历史：与 {@code CodeTuiApplication.main} 的 -c 分支同一套口径
     * （goal 快照 {@code restoreFrom} 后交给 {@code replayHistory}）。
     *
     * <p>新会话没有历史文件，{@code getMessages} 返回空表，直接跳过——不能凭空打出
     * 「已恢复会话（0 轮对话）」的头尾两行。
     *
     * <p>顺带把该会话已有的追踪存档号按时间顺序交给回放：重启前存下的那些回合，
     * 历史气泡同样要能点开追踪。号不够配的行宁可不挂按钮（见 {@code HistoryReplay}）。
     */
    private void replayIfResumed(CodeTuiApplication.Assembled result) {
        String sessionId = currentSessionId;
        if (sessionId == null) {
            return;
        }
        List<Message> history;
        try {
            history = result.runtime().sessionService().getMessages(sessionId);
        } catch (RuntimeException e) {
            log.warn("读取会话历史失败（{}）", e.toString());
            state.pushInfo("读取会话历史失败：" + e);
            return;
        }
        log.info("读取历史：session={}，消息={}", sessionId, history.size());
        if (history.isEmpty()) {
            if (expectHistory) {
                expectHistory = false;
                // 用户点的是侧栏里一条已有会话，读回 0 条只可能是文件读不到 / id 对不上。
                // 不说出来的话，对话区就是一片空白——和「记录被删了」看不出区别。
                state.pushInfo("该会话没有可回放的历史记录（文件可能不存在、为空或已损坏）。");
            }
            return;
        }
        expectHistory = false;
        // goal 快照与追踪存档都是「锦上添花」的旁挂数据，任何一份读不出来都不能把正文回放一起拖死。
        // 之前两者裸调：goal 快照损坏 / 存档目录异常时，异常从这里逃到 FX 线程被静默吞掉，
        // 用户看到的现象就是「读到 82 条历史，然后对话区一片空白，日志里什么都没有」。
        GoalStateSnapshot restored = null;
        try {
            GoalManager goalManager = result.agent().goal();
            restored = (goalManager != null && goalManager.restoreFrom(sessionId))
                    ? goalManager.snapshot()
                    : null;
        } catch (RuntimeException e) {
            log.warn("恢复 goal 快照失败（{}），继续回放正文", e.toString());
        }
        // 存档读回来的 TurnTrace.turnId() 就是文件名里的 traceId——正好是气泡要带的那套键。
        // 带上该轮用户原话交给核心配对：消息比存档多（追踪上线前的老回合）时，按序硬配会串号。
        List<ReplayTurn> turns;
        try {
            turns = TraceStore.load(sessionId).stream()
                    .map(t -> new ReplayTurn(t.turnId(), TraceStore.userText(t)))
                    .toList();
        } catch (RuntimeException e) {
            // 追踪存档读不出来只是「历史气泡没有 ⏱ 按钮」，正文照样要回放
            log.warn("读取追踪存档失败（{}），历史气泡不挂追踪按钮", e.toString());
            turns = List.of();
        }
        log.info("回放：消息={}，追踪存档={}", history.size(), turns.size());
        state.replayHistory(history, "已恢复会话", restored, turns);
        // 思考过程不在会话消息里（核心落盘时丢弃 metadata / reasoning），
        // 由桌面端旁挂存档补回来；轮数对不上时 ReasoningLog.inject 会整批放弃。
        try {
            pendingHistoryReasoning = ReasoningLog.load(root, sessionId);
        } catch (RuntimeException e) {
            log.warn("读取思考存档失败（{}），本次不回放思考块", e.toString());
            pendingHistoryReasoning = null;
        }
    }

    /**
     * 切换 / 新建会话：先取消旧回合并关闭旧装配，再以新 sessionId 重新装配。
     *
     * <p>顺序不能反：旧装配不关会留下 MCP 子进程与 goal 线程池；旧回合不取消，
     * 它的迟到事件会写进新会话（见 {@link SessionSwitchGuard}）。
     */
    public void switchSession(String sessionId) {
        switchSession(sessionId, true);
    }

    /**
     * @param expectHistory 这次切换是不是「打开一条已有会话」。新建会话时传 false——
     *                      否则空历史会被当成异常，每开一个新会话都弹一句「没有可回放的历史」。
     */
    public void switchSession(String sessionId, boolean expectHistory) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        log.info("切换会话：session={}，expectHistory={}", sessionId, expectHistory);
        SessionSwitchGuard.cancelRunningTurn(state);

        CodeTuiApplication.Assembled old = assembled;
        this.assembled = null;
        if (old != null) {
            old.mcpRegistry().close();
            old.goalRunner().close();
        }

        state.drainPending();          // 丢弃旧会话残留输出，避免串到新会话
        completedTurns = 0;
        totalTurnNanos = 0L;
        turnStartedNanos = 0L;
        turnStartedAt = null;
        usageAtTurnStart = null;
        onSessionChanged.accept(sessionId);

        Path workspace = root;
        if (workspace != null) {
            this.replayOnAttach = true;              // 换会话要重放新会话的历史
            this.expectHistory = expectHistory;      // 打开已有会话时，读不到历史必须说出来
            assembleAsync(workspace, sessionId);
        }
    }

    /**
     * 换会话后、回放之前清空对话区。
     *
     * <p>原先这段在 {@code switchSession} 里，紧跟着就是一次异步装配——清屏与回放之间隔着一整个
     * 装配期。装配迟到、读历史为空、回放抛异常、装配返回 null（key 被删）……任何一条成立，
     * 用户看到的就是「旧记录已被清空、新记录又没补上」的空白界面，而且没有任何提示。
     * 挪到装配结果到手之后，最坏情况也还留着旧对话，能看出「这次没切成功」。
     */
    private void resetViewForSession() {
        reasoningBaseline.resetTo("");   // 思考块随对话区一起清掉，增量基线也要归零
        reasoningOpen = false;
        conversation.clear();
        modal.reset();                   // 旧会话的卡片登记一并丢掉，别让迟到的点击答到新会话上
        traceToggle.close();
        conversation.setActiveTrace(-1L);
        currentTraceId = -1L;            // 旧会话的存档号不能带到新会话的气泡上
        if (tracePanel != null) {
            tracePanel.show(null);       // 换会话：清掉上一会话的追踪与高亮
        }
    }

    /** 会话 id 变化时回调（顶栏标题、侧栏高亮）。 */
    public void setOnSessionChanged(Consumer<String> listener) {
        this.onSessionChanged = listener == null ? id -> { } : listener;
    }

    /** 接入右侧追踪面板：回合结束时推送当前回合快照，换会话时清空。 */
    public void setTracePanel(TracePanel panel) {
        this.tracePanel = panel;
    }

    public String currentSessionId() {
        return currentSessionId;
    }

    /** 用户气泡追踪按钮触发面板显示；显隐逻辑（managed/visible）在 Launcher。 */
    public void setOnOpenTrace(Runnable onOpenTrace) {
        this.onOpenTrace = onOpenTrace == null ? () -> { } : onOpenTrace;
    }

    public void setOnCloseTrace(Runnable onCloseTrace) {
        this.onCloseTrace = onCloseTrace == null ? () -> { } : onCloseTrace;
    }

    /** 面板右上角 ✕：关掉面板并取消气泡高亮。 */
    public void closeTrace() {
        traceToggle.close();
        conversation.setActiveTrace(-1L);
        onCloseTrace.run();
    }

    /**
     * 点用户气泡 ⏱：同一条再点关掉，点另一条切换过去。
     *
     * <p>{@code traceId} 从 {@code data-turn-id} 来（不是核心的进程内 turnId，见 {@link TraceRetag}）；
     * 追踪存档优先，回合进行中还没落盘时用内存快照兜底。
     */
    public void showTraceForTurn(long traceId) {
        // 一行日志是这条链路上唯一的可观测点：气泡按钮 → JS 队列 → 每帧取走 → 这里。
        // 桌面端没有控制台，用户报「点了没反应」时，有这行才分得清「点击没传过来」和「面板没显示」。
        log.info("追踪按钮：turnId={}，面板={}，本回合 traceId={}", traceId,
                tracePanel == null ? "未接入" : "已接入", currentTraceId);
        if (tracePanel == null || traceId < 0L) {
            return;
        }
        if (traceToggle.click(traceId) == io.github.javaside.springai.codetui.desktop.view.TraceToggle.Decision.CLOSE) {
            closeTrace();
            return;
        }
        var trace = TraceStore.loadTurn(currentSessionId, traceId).orElse(null);
        if (trace == null && traceId == currentTraceId) {
            // 本回合还在跑：存档要到回合结束才写，先拿内存里那份顶上
            CodeTuiApplication.Assembled current = assembled;
            if (current != null) {
                var snapshot = current.trace().snapshot();
                if (!snapshot.isEmpty()) {
                    trace = snapshot;
                }
            }
        }
        onOpenTrace.run();
        tracePanel.show(trace);
        conversation.setActiveTrace(traceId);
        // 「点了没反应」有两种完全不同的走法：面板没显示，和面板显示了却是空的。
        // 打出可见性与事件数，一次就能分清（宽高说明它是不是被挤成了 0）。
        log.info("追踪面板：事件={}，可见={}，managed={}，宽={}，高={}，父节点={}",
                trace == null ? 0 : trace.events().size(), tracePanel.isVisible(), tracePanel.isManaged(),
                Math.round(tracePanel.getWidth()), Math.round(tracePanel.getHeight()),
                tracePanel.getParent() == null ? "无" : tracePanel.getParent().getClass().getSimpleName());
    }

    /** 装配是否完成（冒烟用）。 */
    public boolean isAssembled() {
        return assembled != null;
    }

    /** 当前回合已采集的追踪事件数（冒烟用：非 0 才说明采集链路真的接上了）。 */
    public int traceEventCount() {
        CodeTuiApplication.Assembled current = assembled;
        return current == null ? 0 : current.trace().snapshot().events().size();
    }

    /** 发送一条消息（忙时排队）。 */
    public void submit(String text) {
        if (text != null && text.strip().equals("/context")) {
            CodeTuiApplication.Assembled current = assembled;
            state.pushInfo(io.github.javaside.springai.codetui.desktop.view.ReadOnlyViews.context(
                    current == null ? null : current.agent().contextStats()));
            return;
        }
        if (text != null && text.strip().equals("/skills")) {
            CodeTuiApplication.Assembled current = assembled;
            if (current == null) { state.pushInfo("模型尚未装配完成。"); return; }
            state.pushInfo(io.github.javaside.springai.codetui.desktop.view.ReadOnlyViews.skills(
                    current.agent().skills()));
            return;
        }
        if (text != null && text.strip().equals("/skills-reload")) {
            CodeTuiApplication.Assembled current = assembled;
            if (current == null) { state.pushInfo("模型尚未装配完成。"); return; }
            current.agent().reloadSkills();
            state.pushInfo(io.github.javaside.springai.codetui.desktop.view.BackgroundActions.skillsReloaded(
                    current.agent().skills().size()));
            return;
        }
        if (text != null && text.strip().equals("/tasks")) {
            // 用 ConversationState 的镜像而不是 registry.all()：镜像带耗时与结果摘要（BackgroundView），
            // registry 的 BackgroundTask 刻意不记时间，见其类注释。
            state.pushInfo(io.github.javaside.springai.codetui.desktop.view.ReadOnlyViews.tasks(
                    state.backgroundTasks(), System.currentTimeMillis()));
            return;
        }
        if (text != null && text.strip().startsWith("/task-kill ")) {
            CodeTuiApplication.Assembled current = assembled;
            String taskId = text.strip().substring(11).strip();
            String blocker = io.github.javaside.springai.codetui.desktop.view.BackgroundActions.killBlocker(
                    current != null, taskId);
            if (blocker != null) { state.pushInfo(blocker); return; }
            // 真相源是 registry.kill；成功后再补 UI 镜像，否则 ⏱ 面板会一直转且结果永远不到达。
            boolean killed = current.runtime().backgroundRegistry().kill(taskId);
            if (killed) {
                state.markBackgroundKilled(taskId);
                state.pushInfo(io.github.javaside.springai.codetui.desktop.view.BackgroundActions.killAccepted(taskId));
            } else {
                state.pushInfo(io.github.javaside.springai.codetui.desktop.view.BackgroundActions.killRejected(taskId));
            }
            return;
        }
        if (text != null && text.strip().equals("/compact")) {
            CodeTuiApplication.Assembled current = assembled;
            String blocker = io.github.javaside.springai.codetui.desktop.view.SessionActions.compactBlocker(
                    current != null, state.isIdle());
            if (blocker != null) { state.pushInfo(blocker); return; }
            // 压缩结果/失败由 ConversationState.onCompactionFinished/Failed 推 pending 行，无需在此重复提示。
            current.agent().compact();
            return;
        }
        if (text != null && text.strip().startsWith("/interject ")) {
            CodeTuiApplication.Assembled current = assembled;
            if (current == null) { state.pushInfo("模型尚未装配完成。"); return; }
            current.agent().interject(text.strip().substring(10).strip());
            state.pushInfo("插话已加入队列。");
            return;
        }
        if (text != null && text.strip().startsWith("/goal ")) {
            CodeTuiApplication.Assembled current = assembled;
            if (current == null || current.agent().goal() == null) { state.pushInfo("目标循环不可用。"); return; }
            current.agent().goal().activate(text.strip().substring(6).strip());
            return;
        }
        if (text != null && text.strip().equals("/goal-status")) {
            CodeTuiApplication.Assembled current = assembled;
            if (current == null || current.agent().goal() == null) { state.pushInfo("目标循环不可用。"); return; }
            state.pushInfo("目标状态：" + current.agent().goal().snapshot());
            return;
        }
        if (text != null && java.util.Set.of("/goal-pause", "/goal-resume", "/goal-stop").contains(text.strip())) {
            CodeTuiApplication.Assembled current = assembled;
            if (current == null || current.agent().goal() == null) { state.pushInfo("目标循环不可用。"); return; }
            switch (text.strip()) {
                case "/goal-pause" -> current.agent().goal().pauseByCommand();
                case "/goal-resume" -> current.agent().goal().resume();
                default -> current.agent().goal().clear("desktop");
            }
            return;
        }
        if (text != null && text.strip().equals("/hooks")) {
            CodeTuiApplication.Assembled current = assembled;
            if (current == null || current.runtime().hookRegistry() == null) { state.pushInfo("当前没有可用的钩子。"); return; }
            var hooks = current.runtime().hookRegistry();
            java.util.List<io.github.javaside.springai.codetui.agent.hooks.HookDefinition> all =
                    new java.util.ArrayList<>();
            for (io.github.javaside.springai.codetui.agent.hooks.HookEvent event
                    : io.github.javaside.springai.codetui.agent.hooks.HookEvent.values()) {
                all.addAll(hooks.allFor(event));
            }
            state.pushInfo(io.github.javaside.springai.codetui.desktop.view.HooksView.list(
                    all, !hooks.projectLayerUntrusted()));
            return;
        }
        if (text != null && text.strip().equals("/hooks-trust")) {
            CodeTuiApplication.Assembled current = assembled;
            if (current == null || current.runtime().hookRegistry() == null) { state.pushInfo("当前没有可用的钩子。"); return; }
            current.runtime().hookRegistry().trustProjectLayer();
            state.pushInfo("当前项目钩子已信任。");
            return;
        }
        if (text != null && text.strip().equals("/fork")) {
            CodeTuiApplication.Assembled current = assembled;
            String blocker = io.github.javaside.springai.codetui.desktop.view.SessionActions.forkBlocker(
                    current != null, currentSessionId != null);
            if (blocker != null) { state.pushInfo(blocker); return; }
            javafx.scene.control.Alert confirm = new javafx.scene.control.Alert(
                    javafx.scene.control.Alert.AlertType.CONFIRMATION, "从当前会话创建分支并切换到新会话？",
                    javafx.scene.control.ButtonType.CANCEL, javafx.scene.control.ButtonType.OK);
            confirm.setTitle("分叉会话");
            confirm.setHeaderText("创建会话分支");
            if (confirm.showAndWait().orElse(javafx.scene.control.ButtonType.CANCEL) == javafx.scene.control.ButtonType.OK) {
                final String source = currentSessionId;
                current.agent().forkSession(source).ifPresentOrElse(
                        this::switchSession,
                        () -> state.pushInfo(io.github.javaside.springai.codetui.desktop.view.SessionActions.forkFailed()));
            } else {
                state.pushInfo(io.github.javaside.springai.codetui.desktop.view.SessionActions.forkCancelled());
            }
            return;
        }
        if (assembled == null) {
            state.pushInfo("模型尚未装配完成，请稍候…");
            return;
        }
        if (!bridge.submitOrEnqueue(text, null)) {
            state.pushInfo("（忙碌中，已排队；当前回合结束后自动发送）");
        }
    }

    /** 停止当前回合：顺序与 TUI 一致——先取消（唤醒阻塞的工具线程），再 dispose。 */
    public void stop() {
        state.cancelCurrent();
        Disposable turn = currentTurn;
        if (turn != null) {
            turn.dispose();
        }
    }

    /** 窗口关闭时收尾：停帧、断回合、关 MCP 与 goal 线程池。 */
    public void shutdown() {
        timer.stop();
        Disposable turn = currentTurn;
        if (turn != null) {
            turn.dispose();
        }
        CodeTuiApplication.Assembled a = assembled;
        if (a != null) {
            a.mcpRegistry().close();
            a.goalRunner().close();
        }
    }

    private void refreshStatus() {
        statusBar.update(StatusText.format(state.status(), state.activeTool(), state.retryLabel(),
                state.quotaWaitDeadline(), state.isCompacting(),
                state.backgroundRunningCount(), System.currentTimeMillis()));
    }

    private Disposable submitNow(String text) {
        CodeTuiApplication.Assembled a = assembled;
        if (a == null) {
            throw new IllegalStateException("模型尚未装配完成");
        }
        // 新回合开始：上一次重放没消费掉的思考注入到此作废——拿它往新回合的输出里插，
        // 只会把旧会话的思考挂到新问题上（inject 只校验轮数，校验不出内容归属）
        pendingHistoryReasoning = null;
        // 追踪存档用跨重启唯一的 traceId（不是进程内 turnId）：重启后不复用旧号，历史存档不被覆盖。
        currentTraceId = TraceIds.next();
        turnStartedNanos = System.nanoTime();
        turnStartedAt = java.time.Instant.now();
        usageAtTurnStart = a.usage().snapshot();
        Disposable turn = a.agent().submit(text);
        currentTurn = turn;
        // 新回合的思考基线按核心的实际值对齐（onTurnStarted 已清空 reasoning → 基线归零）；
        // 读实际值而不是直接置空，是为了万一核心还没清就取到旧串时也不会把它当成新思考重放。
        reasoningBaseline.resetTo(state.reasoning());
        return turn;
    }

    private void tick() {
        int dirty = listener.takeDirty();
        if (dirty != 0) {
            List<io.github.javaside.springai.codetui.agent.state.ConversationState.OutputLine> lines =
                    bridge.drainOutput();
            if (pendingHistoryReasoning != null) {
                // 历史重放的第一帧：把旁挂的思考按轮次插回去（轮数对不上时 inject 原样返回）
                lines = ReasoningLog.inject(lines, pendingHistoryReasoning);
                pendingHistoryReasoning = null;
            }
            lines = retagUserLinesWithTraceId(lines);
            conversation.appendAll(lines);
            String streaming = state.streaming();
            if (!streaming.isEmpty()) {
                conversation.updateStreaming(streaming);
            }
            // 思考过程单独一块：只有本回合真的收到 reasoning 才出现，不支持思考的模型不会多出空格。
            // 推增量而不是整段：同一回合里模型可能想一段、调个工具、再想一段，
            // 整段覆盖会让第二块把第一块的内容重复一遍（state.reasoning 只累积不重置）。
            String delta = reasoningBaseline.next(state.reasoning());
            if (!delta.isEmpty()) {
                conversation.appendReasoning(delta);
                reasoningOpen = true;
            }
            // 思考结束的边界只能推断：正文开始写、开始调工具、或回合已经结束，都意味着这段思考结束了。
            // 少了 idle 这一条，任何在回合结束后才到的思考都会留下一个永远「思考中…」的块。
            if (reasoningOpen
                    && (state.isIdle() || !state.streaming().isEmpty() || !state.activeTool().isEmpty())) {
                conversation.finishReasoning();      // 自动折叠，内容保留供回看
                reasoningOpen = false;
            }
            refreshStatus();
        } else if (++statusFrame >= 10) {
            statusFrame = 0;
            refreshStatus();          // 无脏位时也要周期性刷新：配额倒计时与后台任务数会自己变
        }

        boolean idle = state.isIdle();
        if (idle && !wasIdle) {
            conversation.finishStreaming();     // 回合结束：清掉「生成中」区
            CodeTuiApplication.Assembled current = assembled;
            // 回合真正跑过（不是压缩/重连这类忙闲抖动）才记一回合，否则旁挂存档的序号
            // 会与用户轮次错位，重放时 inject 会因为对不上而整批放弃。
            if (turnStartedNanos != 0L) {
                ReasoningLog.save(root, currentSessionId, state.reasoning());
                if (current != null) {
                    var trace = current.trace().snapshot();
                    // 存档按 traceId 命名（不是 trace.turnId()）：后者进程内递增、重启归零，
                    // 用它命名会让重启后的第一轮覆盖上一轮的存档。
                    TraceStore.save(currentSessionId, trace, currentTraceId);
                    // 只刷新面板正在看的那一轮：用户若点了历史回合，别让新回合结束把它顶掉。
                    // 面板关着时不塞内容——下次点按钮会从磁盘读到完整存档。
                    if (tracePanel != null && traceToggle.isOpen()
                            && traceToggle.shownTurnId() == currentTraceId) {
                        tracePanel.show(trace);
                    }
                }
            }
            if (current != null) {
                long elapsed = turnStartedNanos == 0L ? 0L : System.nanoTime() - turnStartedNanos;
                var now = current.usage().snapshot();
                var before = usageAtTurnStart == null
                        ? io.github.javaside.springai.codetui.agent.session.TokenUsageAccumulator.Snapshot.empty()
                        : usageAtTurnStart;
                long input = Math.max(0, now.promptTokens() - before.promptTokens());
                long output = Math.max(0, now.completionTokens() - before.completionTokens());
                long cache = Math.max(0, now.cacheReadTokens() - before.cacheReadTokens());
                double seconds = elapsed / 1_000_000_000.0;
                double rate = seconds == 0 ? 0 : output / seconds;
                String at = turnStartedAt == null ? "--:--" : turnStartedAt.atZone(java.time.ZoneId.systemDefault())
                        .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"));
                completedTurns++;
                totalTurnNanos += elapsed;
                state.pushInfo("本轮 · 输入 " + String.format(java.util.Locale.ROOT, "%,d", input)
                        + " / 输出 " + String.format(java.util.Locale.ROOT, "%,d", output) + " tok · 缓存命中 "
                        + String.format(java.util.Locale.ROOT, "%,d", cache) + " tok · "
                        + String.format(java.util.Locale.ROOT, "%.1f", seconds) + " 秒 · "
                        + String.format(java.util.Locale.ROOT, "%.1f", rate) + " tok/s · " + at);
                statusBar.updateUsage(current.agent().contextStats(), completedTurns, totalTurnNanos, elapsed, rate, now);
                turnStartedNanos = 0L;
            }
            if (reasoningOpen) {
                conversation.finishReasoning();  // 兜底：思考块收成「已思考」，内容保留供回看
                reasoningOpen = false;
            }
            // 注意：这里**不能**把思考基线清空。核心的 reasoning 累积串要等下一回合 onTurnStarted
            // 才清零，此时清空基线，下一帧就会把上一轮整段思考当成新思考再插一块——对话底部于是
            // 多出一个永远「思考中…」的块（用户实测截图）。基线归零放在 submitNow 里。
        }
        wasIdle = idle;

        boolean busy = !idle;
        if (busy != lastBusy) {
            composer.setBusy(busy);
            lastBusy = busy;
        }

        // 先处理模态再出队：对话框展示期间若有排队消息被提交，会出现「新回合 + 待审批请求」并发，
        // 工具线程与 UI 都难以对齐。
        modal.poll();

        // 用户气泡旁的追踪按钮：JS 只压 traceId（气泡的 data-turn-id），这里每帧取走并显示对应回合的追踪。
        String traceActions = conversation.takeTraceActions();
        if (!traceActions.isBlank()) {
            for (String line : traceActions.split("\\R")) {
                if (line.isBlank()) {
                    continue;
                }
                try {
                    showTraceForTurn(Long.parseLong(line.strip()));
                } catch (RuntimeException e) {
                    // 追踪是旁挂功能，异常绝不能从这里逃出去：AnimationTimer 的 handle 一抛，
                    // 整个每帧循环就停了——表现是「点了按钮没反应，之后界面也再不刷新」。
                    log.warn("处理追踪按钮动作失败（turnId 行 {}）：{}", line, e.toString());
                }
            }
        }

        ConversationState.Queued next = QueueDrain.nextIfReady(state);
        if (next != null) {
            try {
                submitNow(next.text());
            } catch (RuntimeException e) {
                log.warn("排队消息提交失败（{}）", e.toString());
                state.pushInfo("排队消息提交失败：" + e.getMessage());
            }
        }
    }

    /** 每帧 drain 之后、写屏之前调用：把本回合用户行的键换成 traceId（判据见 {@link TraceRetag}）。 */
    private List<ConversationState.OutputLine> retagUserLinesWithTraceId(List<ConversationState.OutputLine> lines) {
        return TraceRetag.apply(lines, currentTraceId);
    }

    /**
     * 用户行换号：把本回合用户行上的进程内 turnId 换成本回合的 traceId。
     *
     * <p><b>为什么必须换</b>：气泡的 {@code data-turn-id} 就是点按钮时去磁盘取存档的键，
     * 而存档按 traceId 命名。核心填的是 {@code CodingAgent.activeTurnId}（进程内计数器，
     * 重启归零），拿它当键会在重启后指到别的回合的存档上。
     *
     * <p><b>判据是「号是不是 traceId」，不是「号在不在某个集合里」</b>：{@code TraceStore} 把老档
     * 也迁移成 traceId 命名，所以「大号 ⇒ 回放行、小号 ⇒ 本回合」是键空间的不变量。曾经用过
     * 「本次回放用过的号集合」，但集合一旦没填上（装配失败、换会话的时序），整批历史行就会被
     * 改写成当前回合的号——用户实测：4 条相同的消息，点哪条都显示同一轮。
     *
     * <p><b>为什么不改核心</b>：{@code OutputLine.turnId} 还有迟到事件过滤等用途，核心的 turnId
     * 语义不动；换号只是桌面端把「同一个回合」翻译成自己那套键。
     */
    static final class TraceRetag {

        private TraceRetag() {
        }

        /** 只在需要改写时复制列表；没有可改的行就返回原列表（每帧都会走这里，别白复制）。 */
        static List<ConversationState.OutputLine> apply(List<ConversationState.OutputLine> lines, long traceId) {
            if (lines == null || lines.isEmpty() || traceId < 0L) {
                return lines;
            }
            List<ConversationState.OutputLine> out = null;
            for (int i = 0; i < lines.size(); i++) {
                ConversationState.OutputLine line = lines.get(i);
                if (line.kind() != ConversationState.OutputLine.Kind.USER || line.turnId() < 0L) {
                    continue;                     // 只有用户行挂追踪按钮，其余行本来就没有回合归属
                }
                if (TraceIds.isTraceId(line.turnId())) {
                    continue;                     // 回放行：已经是存档键
                }
                if (out == null) {
                    out = new java.util.ArrayList<>(lines);
                }
                out.set(i, line.withTurnId(traceId));
            }
            return out == null ? lines : out;
        }
    }

    /**
     * 思考增量基线：核心的 {@code reasoning()} 是「本回合累积串」，这里负责算出这一帧该追加什么。
     *
     * <p><b>回合结束不清空基线</b>（这是踩过的坑）：核心要等下一回合 {@code onTurnStarted} 才把
     * {@code reasoning} 清零，若在回合结束时清空基线，下一帧就会把上一轮整段思考当成「新思考」
     * 再插一块——对话底部于是多出一个永远「思考中…」的块，且位置在统计行之后，看起来完全错乱。
     *
     * <p>抽成独立状态机而不是两个字段，是为了让这条判断能脱离整套装配单测。
     */
    static final class ReasoningBaseline {

        private String last = "";

        /** 本帧要追加的增量；空串表示没有新思考（同一段重复推送、或回合已结束后的重放）。 */
        String next(String reasoning) {
            if (reasoning == null || reasoning.isEmpty() || reasoning.equals(last)) {
                return "";
            }
            String delta = reasoning.startsWith(last) ? reasoning.substring(last.length()) : reasoning;
            last = reasoning;
            return delta;
        }

        /** 新回合/换会话：把基线对齐到核心的实际值（核心已清空时即空串）。 */
        void resetTo(String reasoning) {
            last = reasoning == null ? "" : reasoning;
        }
    }
}
