package io.github.javaside.springai.codetui.desktop.view;

import io.github.javaside.springai.codetui.agent.seam.ModalRequest;
import io.github.javaside.springai.codetui.desktop.DesktopSessionBridge;
import io.github.javaside.springai.codetui.desktop.ModalGate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 模态协调器：每帧取队首请求，在对话流里铺一张卡片，答完收成结论。
 *
 * <p><b>为什么从弹窗改成内联卡片</b>：审批要基于上下文判断，弹窗会把上下文盖住；
 * 弹窗也不进历史，事后完全看不到自己批过什么。卡片留在 {@code #log} 里，答完收成一行结论。
 *
 * <p><b>异步、不阻塞</b>（沿袭原来的纪律）：{@link #poll()} 由 {@code AnimationTimer.handle}
 * 每帧调用，处在 JavaFX 的 pulse 里——那里绝不能 {@code showAndWait()}，也不能等用户点击。
 * 现在只做「铺卡片」，点击由 {@link InlineModals#pollActions()} 在后续帧里取回。
 *
 * <p><b>三条纪律</b>：
 * <ol>
 *   <li>不在回调里阻塞——工具线程早已 park 在一次性应答口上；</li>
 *   <li>应答恰好一次——统一走 {@code bridge.answerModal}，它内部有已应答集合；</li>
 *   <li>请求被排空（回合取消）也必须收卡片——否则它永远停在「可点」状态，
 *       用户点了也没人接收，看起来就是界面坏了。</li>
 * </ol>
 */
public final class ModalCoordinator {

    private static final Logger log = LoggerFactory.getLogger(ModalCoordinator.class);

    private final DesktopSessionBridge bridge;
    private final InlineModals inline;

    /** 一次只展示一个请求：未应答前不能再铺下一张，否则两张卡片同时在等，用户会以为都要处理。 */
    private final ModalGate gate = new ModalGate();

    public ModalCoordinator(DesktopSessionBridge bridge, ConversationView view) {
        this.bridge = bridge;
        this.inline = new InlineModals(bridge, view, gate::release);
    }

    /** 换会话 / 清屏：丢掉卡片登记表（闸门由下一次 poll 按队列状态自行收敛）。 */
    public void reset() {
        inline.reset();
    }

    /** 每帧调用（FX 线程）。无待处理请求、或已有一张卡片在等用户操作时立即返回。 */
    public void poll() {
        inline.pollActions();                    // 先处理点击：答完才有资格铺下一张

        ModalRequest next = bridge.nextModal();
        ModalRequest current = gate.current();
        if (current != null && current != next) {
            // 请求已不在队列里（回合取消 / 会话切换把它排空了）：把卡片收掉，别再接受点击
            inline.abandon(current, "已取消");
            gate.release();
        }
        if (!gate.tryAcquire(next)) {
            return;                              // next 为 null，或已有卡片在展示
        }
        try {
            if (!inline.show(next)) {
                // 未知实现：按取消处理，避免队列被一条无法展示的请求永久堵住
                gate.release();
                bridge.answerModal(next, ModalRequest::cancel);
            }
        } catch (RuntimeException e) {
            // 铺卡片本身失败不能把回合挂死：直接按取消应答，让 agent 走「换个做法」分支
            gate.release();
            log.warn("卡片渲染失败，已按取消应答（{}）", e.toString());
            bridge.answerModal(next, ModalRequest::cancel);
        }
    }
}
