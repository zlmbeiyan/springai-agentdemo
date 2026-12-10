package io.github.javaside.springai.codetui.desktop;

import io.github.javaside.springai.codetui.CodeTuiApplication;
import io.github.javaside.springai.codetui.agent.goal.GoalManager;
import io.github.javaside.springai.codetui.agent.goal.GoalStateSnapshot;
import io.github.javaside.springai.codetui.desktop.view.ComposerPane;
import io.github.javaside.springai.codetui.desktop.view.ConversationView;
import io.github.javaside.springai.codetui.desktop.view.ModalCoordinator;
import io.github.javaside.springai.codetui.desktop.view.ModelPicker;
import io.github.javaside.springai.codetui.desktop.view.StatusBarPane;
import io.github.javaside.springai.codetui.agent.state.ConversationState;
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
    /** 上一次推给对话区的思考过程，避免每帧重推同一段文本。 */
    private String lastReasoning = "";
    /** 装配完成时是否重放会话历史：换会话要重放，仅改设置重连不要（对话区已有内容）。 */
    private volatile boolean replayOnAttach = true;
    private Consumer<String> onSessionChanged = id -> { };
    private boolean wasIdle = true;
    private boolean lastBusy;
    /** 状态行节流计数：无脏位时每 10 帧刷一次（配额倒计时/后台任务数需要周期性更新）。 */
    private int statusFrame;

    public DesktopController(ConversationState state, DesktopUiListener listener,
                             ConversationView conversation, ComposerPane composer,
                             StatusBarPane statusBar, Window owner) {
        this.state = state;
        this.listener = listener;
        this.conversation = conversation;
        this.composer = composer;
        this.statusBar = statusBar;
        this.bridge = new DesktopSessionBridge(state, this::submitNow);
        this.modal = new ModalCoordinator(bridge, owner);

        state.setUiChangeListener(listener);
        composer.setOnSend(this::submit);
        composer.setOnStop(this::stop);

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
    public void assembleAsync(Path root, String sessionId, Map<String, String> env) {
        this.root = root;
        this.currentSessionId = sessionId;
        this.env = env == null ? System.getenv() : env;
        Thread worker = new Thread(() -> {
            try {
                CodeTuiApplication.Assembled result = CodeTuiApplication.assemble(
                        new String[0], root, state, state::pushInfo, true, sessionId, env);
                if (result == null) {
                    // 走输入区上方的引导条，不进对话流：写进对话流就是一条永久记录，用户配好 key、
                    // 连上模型之后它还挂在那儿，每重连一次再多一条，自相矛盾。
                    Platform.runLater(() -> composer.showKeyHint(
                            "尚未配置任何模型 API Key：点右上角「⚙ 设置」填一家（如 DeepSeek）即可开始。"));
                    return;
                }
                Platform.runLater(() -> attach(result));
            } catch (Throwable t) {
                log.error("桌面端装配失败", t);
                state.pushInfo("装配失败：" + t);
            }
        }, "desktop-assemble");
        worker.setDaemon(true);
        worker.start();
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
        if (old != null) {
            old.mcpRegistry().close();
            old.goalRunner().close();
        }
        this.replayOnAttach = false;
        state.pushInfo("正在按新设置重新连接模型…");
        assembleAsync(workspace, sessionId, env);
    }

    void attach(CodeTuiApplication.Assembled result) {
        this.assembled = result;
        composer.hideKeyHint();                        // 已连上模型，「去配 key」的引导就没有意义了
        if (replayOnAttach) {
            replayIfResumed(result);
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
     * （goal 快照 {@code restoreFrom} 后交给 {@code replayHistory} 三参重载）。
     *
     * <p>新会话没有历史文件，{@code getMessages} 返回空表，直接跳过——不能凭空打出
     * 「已恢复会话（0 轮对话）」的头尾两行。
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
            return;
        }
        if (history.isEmpty()) {
            return;
        }
        GoalManager goalManager = result.agent().goal();
        GoalStateSnapshot restored = (goalManager != null && goalManager.restoreFrom(sessionId))
                ? goalManager.snapshot()
                : null;
        state.replayHistory(history, "已恢复会话", restored);
    }

    /**
     * 切换 / 新建会话：先取消旧回合并关闭旧装配，再以新 sessionId 重新装配。
     *
     * <p>顺序不能反：旧装配不关会留下 MCP 子进程与 goal 线程池；旧回合不取消，
     * 它的迟到事件会写进新会话（见 {@link SessionSwitchGuard}）。
     */
    public void switchSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        SessionSwitchGuard.cancelRunningTurn(state);

        CodeTuiApplication.Assembled old = assembled;
        this.assembled = null;
        if (old != null) {
            old.mcpRegistry().close();
            old.goalRunner().close();
        }

        state.drainPending();          // 丢弃旧会话残留输出，避免串到新会话
        conversation.clear();
        onSessionChanged.accept(sessionId);

        Path workspace = root;
        if (workspace != null) {
            this.replayOnAttach = true;              // 换会话要重放新会话的历史
            assembleAsync(workspace, sessionId);
        }
    }

    /** 会话 id 变化时回调（顶栏标题、侧栏高亮）。 */
    public void setOnSessionChanged(Consumer<String> listener) {
        this.onSessionChanged = listener == null ? id -> { } : listener;
    }

    public String currentSessionId() {
        return currentSessionId;
    }

    /** 装配是否完成（冒烟用）。 */
    public boolean isAssembled() {
        return assembled != null;
    }

    /** 发送一条消息（忙时排队）。 */
    public void submit(String text) {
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
        Disposable turn = a.agent().submit(text);
        currentTurn = turn;
        return turn;
    }

    private void tick() {
        int dirty = listener.takeDirty();
        if (dirty != 0) {
            conversation.appendAll(bridge.drainOutput());
            String streaming = state.streaming();
            if (!streaming.isEmpty()) {
                conversation.updateStreaming(streaming);
            }
            // 思考过程单独一块：只有本回合真的收到 reasoning 才出现，不支持思考的模型不会多出空格
            String reasoning = state.reasoning();
            if (!reasoning.isEmpty() && !reasoning.equals(lastReasoning)) {
                conversation.updateReasoning(reasoning);
                lastReasoning = reasoning;
            }
            refreshStatus();
        } else if (++statusFrame >= 10) {
            statusFrame = 0;
            refreshStatus();          // 无脏位时也要周期性刷新：配额倒计时与后台任务数会自己变
        }

        boolean idle = state.isIdle();
        if (idle && !wasIdle) {
            conversation.finishStreaming();     // 回合结束：清掉「生成中」区
            if (!lastReasoning.isEmpty()) {
                conversation.finishReasoning();  // 思考块收成「已思考」，内容保留供回看
                lastReasoning = "";
            }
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
}
