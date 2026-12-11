package io.github.javaside.springai.codetui.desktop.view;

import io.github.javaside.springai.codetui.agent.seam.AskRequest;
import io.github.javaside.springai.codetui.agent.seam.ModalRequest;
import io.github.javaside.springai.codetui.agent.seam.PermissionOutcome;
import io.github.javaside.springai.codetui.agent.seam.PermissionRequest;
import io.github.javaside.springai.codetui.agent.seam.PlanOutcome;
import io.github.javaside.springai.codetui.agent.seam.PlanRequest;
import io.github.javaside.springai.codetui.desktop.DesktopSessionBridge;
import io.github.javaside.springai.codetui.desktop.render.ModalActionCodec;
import io.github.javaside.springai.codetui.desktop.render.ModalCard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 内联卡片的宿主：登记请求、收回点击、应答、把卡片收成结论。
 *
 * <p><b>与弹窗的根本区别</b>：卡片是对话流的一部分，不抢焦点、不盖住上下文，答完留在历史里。
 * 因此这里没有「窗口」概念，只有「请求 → 卡片 id」的映射。
 *
 * <p><b>动作回传走拉取</b>：JS 把点击压进 {@code window.__modalActions}，Java 每帧取一次
 * （见 {@link ConversationView#takeModalActions()}）。不用 {@code JSObject} 回调是刻意的——
 * 那要把 Java 对象暴露给 JS 引擎（反射调用），在 jpackage 出来的运行时里多一层假设。
 *
 * <p><b>应答恰好一次</b>仍由 {@link DesktopSessionBridge#answerModal} 保证：这里移除映射后
 * 再应答，重复点击只会在 {@code pending} 里查不到而变成 no-op。
 */
public final class InlineModals {

    private static final Logger log = LoggerFactory.getLogger(InlineModals.class);

    private final DesktopSessionBridge bridge;
    private final ConversationView view;
    /** 卡片答完后的回调（协调器用来释放闸门）。 */
    private final Runnable onResolved;

    /** 卡片 id → 请求。只在 FX 线程访问。 */
    private final Map<Long, ModalRequest> pending = new LinkedHashMap<>();
    private long nextId = 1;

    public InlineModals(DesktopSessionBridge bridge, ConversationView view, Runnable onResolved) {
        this.bridge = bridge;
        this.view = view;
        this.onResolved = onResolved == null ? () -> { } : onResolved;
    }

    /**
     * 展示一张卡片。
     *
     * @return false = 这个请求类型没有卡片实现（调用方应按取消应答，别把队列堵住）
     */
    public boolean show(ModalRequest request) {
        long id = nextId++;
        String html = render(id, request);
        if (html == null) {
            return false;
        }
        pending.put(id, request);
        view.appendModal(html);
        return true;
    }

    /** 处理卡片上积压的点击（每帧一次）。 */
    public void pollActions() {
        for (ModalActionCodec.Action action : ModalActionCodec.decode(view.takeModalActions())) {
            ModalRequest request = pending.remove(action.id());
            if (request == null) {
                continue;                    // 已应答 / 已取消：重复点击的幂等出口
            }
            String summary;
            try {
                summary = answer(request, action);
            } catch (RuntimeException e) {
                // 应答出口抛异常也必须把卡片收掉：否则它会永远停在「可点」状态，误导用户
                log.warn("卡片应答失败，按取消处理（{}）", e.toString());
                bridge.answerModal(request, ModalRequest::cancel);
                summary = "已取消";
            }
            view.resolveModal(action.id(), summary);
            onResolved.run();
        }
    }

    /** 换会话 / 清屏：丢掉旧的登记表（旧卡片的点击也不该再被应答）。 */
    public void reset() {
        pending.clear();
    }

    /**
     * 请求已从模态队列消失（回合被取消 / 会话切换）：把卡片收成结论，别让它留在那儿可点。
     */
    public void abandon(ModalRequest request, String summary) {
        Long found = null;
        for (Map.Entry<Long, ModalRequest> entry : pending.entrySet()) {
            if (entry.getValue() == request) {
                found = entry.getKey();
                break;
            }
        }
        if (found == null) {
            return;
        }
        pending.remove(found);
        view.resolveModal(found, summary);
    }

    private String render(long id, ModalRequest request) {
        if (request instanceof PermissionRequest permission) {
            return ModalCard.permission(id, permission);
        }
        if (request instanceof AskRequest ask) {
            return ModalCard.ask(id, ask);
        }
        if (request instanceof PlanRequest plan) {
            return ModalCard.plan(id, plan);
        }
        return null;
    }

    /** 把一次点击翻译成应答，返回给用户看的结论文案。 */
    private String answer(ModalRequest request, ModalActionCodec.Action action) {
        if (request instanceof PermissionRequest permission) {
            return answerPermission(permission, action);
        }
        if (request instanceof AskRequest ask) {
            return answerAsk(ask, action);
        }
        return answerPlan((PlanRequest) request, action);
    }

    private String answerPermission(PermissionRequest request, ModalActionCodec.Action action) {
        PermissionOutcome outcome = switch (action.action()) {
            case "allow_once" -> PermissionOutcome.ALLOW_ONCE;
            case "allow_session" -> PermissionOutcome.ALLOW_SESSION;
            case "allow_always" -> PermissionOutcome.ALLOW_ALWAYS;
            case "deny" -> PermissionOutcome.DENY;
            default -> PermissionOutcome.CANCEL;     // 未知动作 / 取消回合：失败关闭
        };
        bridge.answerModal(request, r -> ((PermissionRequest) r).responder().respond(outcome));
        return switch (outcome) {
            case ALLOW_ONCE -> "已允许这一次";
            case ALLOW_SESSION -> "已允许，本会话不再询问";
            case ALLOW_ALWAYS -> "已允许，并写入永久规则";
            case DENY -> "已拒绝（模型会换个做法）";
            case CANCEL -> "已取消本回合";
        };
    }

    private String answerAsk(AskRequest request, ModalActionCodec.Action action) {
        if (!"submit".equals(action.action())) {
            bridge.answerModal(request, r -> ((AskRequest) r).responder().cancel());
            return "已取消提问";
        }
        Map<Integer, String> byIndex = ModalActionCodec.answers(action.payload());
        Map<String, String> answers = new LinkedHashMap<>();
        for (int i = 0; i < request.questions().size(); i++) {
            answers.put(request.questions().get(i).question(), byIndex.getOrDefault(i, ""));
        }
        bridge.answerModal(request, r -> ((AskRequest) r).responder().answer(answers));
        return "已回答";
    }

    private String answerPlan(PlanRequest request, ModalActionCodec.Action action) {
        PlanOutcome outcome = switch (action.action()) {
            case "approve_accept" -> PlanOutcome.APPROVE_ACCEPT_EDITS;
            case "approve_default" -> PlanOutcome.APPROVE_DEFAULT;
            case "keep_planning" -> PlanOutcome.KEEP_PLANNING;
            default -> PlanOutcome.CANCEL;
        };
        String feedback = outcome == PlanOutcome.KEEP_PLANNING ? action.payload() : "";
        bridge.answerModal(request, r -> ((PlanRequest) r).responder().respond(outcome, feedback));
        return switch (outcome) {
            case APPROVE_ACCEPT_EDITS -> "已批准（自动接受工作区内的编辑）";
            case APPROVE_DEFAULT -> "已批准（每个编辑逐个确认）";
            case KEEP_PLANNING -> "已提交反馈，继续完善计划";
            case CANCEL -> "已取消计划";
        };
    }
}
