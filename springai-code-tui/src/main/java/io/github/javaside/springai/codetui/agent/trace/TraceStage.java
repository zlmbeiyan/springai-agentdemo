package io.github.javaside.springai.codetui.agent.trace;

/**
 * 追踪时间线上的阶段。
 *
 * <p>阶段是给<b>初学者</b>看的：中文名 + 一句人话，而不是框架里的类名。
 * 枚举顺序即真实执行顺序（输入 → 模型 → 思考 → 工具 → … → 回复）。
 *
 * <p><b>面板不能只按记录顺序渲染</b>：{@link #MODEL_REQUEST} 要等流终止才知道总耗时，
 * 是<b>事后补记</b>的，记录顺序里会排在它自己触发的 {@link #FIRST_TOKEN} 之后。
 * 渲染时按 {@code TraceEvent#startMillis()} 稳定排序，才是真实发生顺序。
 */
public enum TraceStage {

    INPUT("输入", "用户的话进入系统"),
    MODEL_REQUEST("模型请求", "把上下文发给模型，等它开始回答"),
    FIRST_TOKEN("首 token", "模型吐出第一个字（TTFT）"),
    REASONING("思考", "模型在内部推理，还没开始写答复"),
    TOOL("工具", "执行一次工具调用"),
    APPROVAL("审批", "停下来等用户确认"),
    COMPACT("压缩上下文", "历史太长，先把旧对话摘要掉"),
    RETRY("重试", "上一次请求失败，重新发一次"),
    RESPONSE("回复", "本回合收尾"),
    ERROR("出错", "本回合异常结束"),
    NOTE("说明", "追踪器自己的提示（例如事件过多被截断）");

    private final String label;
    private final String hint;

    TraceStage(String label, String hint) {
        this.label = label;
        this.hint = hint;
    }

    /** 面板上显示的中文名。 */
    public String label() {
        return label;
    }

    /** 一句话说明「这一步在干什么」，给初学者看。 */
    public String hint() {
        return hint;
    }
}
