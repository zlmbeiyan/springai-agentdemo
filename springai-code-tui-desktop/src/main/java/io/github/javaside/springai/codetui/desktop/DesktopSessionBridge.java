package io.github.javaside.springai.codetui.desktop;

import io.github.javaside.springai.codetui.agent.seam.ModalRequest;
import io.github.javaside.springai.codetui.agent.state.ConversationState;
import io.github.javaside.springai.codetui.agent.state.ConversationState.OutputLine;
import reactor.core.Disposable;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Consumer;

/**
 * 桌面端与 {@link ConversationState} 之间的适配层：纯逻辑、不含任何 JavaFX 类型，因此可单测。
 *
 * <p>职责只有四件：取输出行、忙闲分流的提交、取模态请求、恰好一次地应答模态。
 * 业务状态一律留在 {@code ConversationState}（它是本设计复用的 ViewModel）。
 */
public final class DesktopSessionBridge {

    /** 提交一次回合；返回值与 {@code CodingAgent.submit} 一致（用于取消）。 */
    @FunctionalInterface
    public interface Submitter {
        Disposable submit(String text);
    }

    private final ConversationState state;
    private final Submitter submitter;

    /**
     * 已应答过的模态请求。
     *
     * <p>用弱引用集合：请求对象随队列移除后即可被 GC 回收，避免长期运行下集合无限增长；
     * 同步包装是因为应答可能来自 FX 线程之外的收尾路径（取消排空）。
     */
    private final Set<ModalRequest> answered =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    public DesktopSessionBridge(ConversationState state, Submitter submitter) {
        this.state = state;
        this.submitter = submitter;
    }

    /** 取走全部待渲染的输出行。 */
    public List<OutputLine> drainOutput() {
        return state.drainPending();
    }

    /**
     * 空闲则直接提交，忙则排队（回合结束后由控制器出队）。
     *
     * <p>忙的判定用 {@code state.isBusy()}（回合进行 / 压缩中 / 有待处理模态）。
     * TUI 的 {@code busy()} 还多一条「已取消子 agent 仍在收尾」，那一份属于控制器的职责，
     * 由 Task 4 的 {@code DesktopController} 在外层补齐——桥接层保持只依赖 ViewModel。
     *
     * @return true = 已提交；false = 已排队
     */
    public boolean submitOrEnqueue(String text, String skill) {
        if (!state.isBusy()) {
            submitter.submit(text);
            return true;
        }
        state.enqueue(text, skill);
        return false;
    }

    /** 队首模态请求；空队列返回 null。 */
    public ModalRequest nextModal() {
        return state.peekModal();
    }

    /**
     * 应答并移出队列；同一请求只允许应答一次。
     *
     * <p>顺序固定为「应答 → 移除」：先应答才能唤醒阻塞的工具线程，
     * 移除只影响 UI 侧可见性。反过来写会让「已移除但仍未应答」的窗口里
     * 请求永远消失，工具线程永久 park。
     *
     * <p>{@code answer} 抛异常时仍然移除：继续留在队列里只会被反复弹出、反复失败。
     */
    public void answerModal(ModalRequest request, Consumer<ModalRequest> answer) {
        if (request == null) {
            return;
        }
        if (!answered.add(request)) {
            return;                      // 已应答过：一次性应答口的纪律，重复调用必须被忽略
        }
        try {
            answer.accept(request);
        } finally {
            state.removeModal(request);
        }
    }
}
