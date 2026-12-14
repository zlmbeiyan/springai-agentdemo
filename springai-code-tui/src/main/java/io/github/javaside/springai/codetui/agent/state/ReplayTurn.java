package io.github.javaside.springai.codetui.agent.state;

/**
 * 回放配对用的一条追踪存档：存档键 + 该回合用户说的话。
 *
 * <p><b>为什么要带原文</b>：历史消息与追踪存档之间的「第 N 条 ↔ 第 N 份」假设在真实会话里不成立——
 * 追踪功能上线前的老消息没有存档，用户看到 8 条消息、磁盘上只有 5 份存档，按序配对就会把
 * 16:38 那轮的追踪挂到 15:33 的消息上（用户实测：点任意一条都显示同一轮）。
 * 配对改成「右对齐 + 用户原文逐位相等才挂」，所以存档必须带上自己那一轮的用户原话。
 *
 * <p>刻意不做成 {@code TurnTrace} 的别名：core 的 state 包只需要「一个号 + 一句话」，
 * 不该为了配对把 {@code agent.trace} 的整份事件表拖进来。
 *
 * @param traceId  追踪存档键（桌面端用它命名存档，也是气泡 {@code data-turn-id} 的值）
 * @param userText 该回合用户的原话；空串表示未知，此时不参与配对
 */
public record ReplayTurn(long traceId, String userText) {

    public ReplayTurn {
        userText = userText == null ? "" : userText;
    }
}
