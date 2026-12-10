/**
 * agent 状态域：{@code ConversationState}（agent 事件、回合状态、模态请求队列的唯一落地端）、
 * 历史回放（{@link HistoryReplay}）、diff 渲染（{@link DiffRenderer}）与 {@code update} 的脏位通告协议。
 *
 * <p><b>为什么在 agent 域而不在 UI 域</b>（2026-12-11 从 {@code ui} 迁入）：这些类的<b>生产方</b>全在
 * agent 内部——{@code BackgroundTaskRegistry}、{@code GoalManager}、{@code Interjections}、
 * {@code McpRegistry}、{@code SubagentRunner}、{@code SubmitHandler}、{@code CodingAgent} 七个类实现
 * {@code update.UiChangeSource}，{@code CodingAgent} 与 {@code PermissionRequest} 直接读
 * {@code DiffRenderer}。放在 {@code ui} 包等于让 agent 反向依赖 UI 层；迁入后依赖方向收在域内，
 * {@code ui} 包不再存在。UI 只是<b>订阅方</b>（现唯一实现 {@code update.UiChangeListener} 的是桌面端）。
 *
 * <p><b>接缝纪律</b>：实时事件一律经 {@code agent.seam} 的纯 Java 类型（AgentListener /
 * SubmitHandler / ModalRequest 家族）进出，迟到事件靠 turnId 过滤。本包与 seam 是一对：
 * seam 装「外部如何驱动 agent」，本包装「agent 把状态改成了什么」。
 *
 * <p>{@code HistoryReplay} 与 {@code ConversationState.replayHistory} 是唯一 import Spring AI
 * 类型的地方（历史回放直接吃会话仓库的 {@code List<Message>}）。
 */
package io.github.javaside.springai.codetui.agent.state;
