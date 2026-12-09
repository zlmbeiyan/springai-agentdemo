package io.github.javaside.springai.codetui.desktop;

import io.github.javaside.springai.codetui.CodeTuiApplication;
import io.github.javaside.springai.codetui.desktop.view.ComposerPane;
import io.github.javaside.springai.codetui.desktop.view.ConversationView;
import io.github.javaside.springai.codetui.desktop.view.ModalCoordinator;
import io.github.javaside.springai.codetui.desktop.view.ModelPicker;
import io.github.javaside.springai.codetui.desktop.view.StatusBarPane;
import io.github.javaside.springai.codetui.ui.ConversationState;
import io.github.javaside.springai.codetui.ui.ConversationState.OutputLine;
import javafx.animation.AnimationTimer;
import javafx.application.Platform;
import javafx.stage.Window;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.Disposable;

import java.nio.file.Path;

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

    /** 装配 Agent（后台线程；失败与无 key 都只提示，不弹异常框）。 */
    public void assembleAsync(Path root, String sessionId) {
        this.root = root;
        Thread worker = new Thread(() -> {
            try {
                CodeTuiApplication.Assembled result = CodeTuiApplication.assemble(
                        new String[0], root, state, state::pushInfo, true, sessionId);
                if (result == null) {
                    state.pushInfo("未检测到任何可用大模型 key，请在环境变量中配置后重启。");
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

    void attach(CodeTuiApplication.Assembled result) {
        this.assembled = result;
        state.pushInfo("已连接模型：" + result.registry().active().id()
                + "/" + result.registry().activeModelId());
        Path workspace = root;
        if (workspace != null) {
            composer.setModelPicker(new ModelPicker(result.registry(), workspace));
        }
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
            for (OutputLine line : bridge.drainOutput()) {
                conversation.append(line);
            }
            String streaming = state.streaming();
            if (!streaming.isEmpty()) {
                conversation.updateStreaming(streaming);
            }
            refreshStatus();
        } else if (++statusFrame >= 10) {
            statusFrame = 0;
            refreshStatus();          // 无脏位时也要周期性刷新：配额倒计时与后台任务数会自己变
        }

        boolean idle = state.isIdle();
        if (idle && !wasIdle) {
            conversation.finishStreaming();     // 回合结束：清掉「生成中」区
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
