package io.github.javaside.springai.codetui.agent.session;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.session.SessionEvent;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 会话事件的纯逻辑工具（无状态）。供 {@code CodingAgent}（中断裁剪）与 {@link FileSessionRepository}（加载裁剪）共用，
 * 避免仓库反向依赖 CodingAgent。
 *
 * <p><b>内部类型</b>：升 public 仅为跨包装配，勿在 agent 包外依赖。
 */
public final class SessionEvents {

    private SessionEvents() {
    }

    /**
     * 最长干净前缀长度：扫到某处时，之前每个 {@code assistant(tool_calls)} 的 id 都已被后续 tool 结果覆盖
     * （pending 为空）——该处即可安全截断。按 id <b>集合</b>配平：一条 {@link ToolResponseMessage} 可含多个
     * 结果，一次多 tool_call 也可由多条结果覆盖。正常完成的回合以「无 tool_calls 的助手终答」结尾，pending 恒空，
     * 返回等于 {@code events.size()}（裁剪成 no-op）。
     *
     * <p><b>内部类型</b>：升 public 仅为跨包装配，勿在 agent 包外依赖。
     */
    public static int cleanPrefixLength(List<SessionEvent> events) {
        Set<String> pending = new HashSet<>();
        int cleanLen = 0;
        for (int i = 0; i < events.size(); i++) {
            // 官方 2.1.0 的非 MESSAGE 事件（如压缩 boundary）无消息，getMessage() 会抛——
            // 视作中性：不参与配平也不打断配平（pending 已空时同样算已配平，尾部 boundary 不被误裁）。
            if (!events.get(i).hasMessage()) {
                if (pending.isEmpty()) cleanLen = i + 1;
                continue;
            }
            Message m = events.get(i).getMessage();
            if (m instanceof AssistantMessage am && am.hasToolCalls()) {
                for (AssistantMessage.ToolCall tc : am.getToolCalls()) pending.add(tc.id());
            } else if (m instanceof ToolResponseMessage trm) {
                for (ToolResponseMessage.ToolResponse tr : trm.getResponses()) pending.remove(tr.id());
            }
            if (pending.isEmpty()) cleanLen = i + 1;   // 到此 tool_calls 全部配平 = 可安全截断处
        }
        return cleanLen;
    }

    /**
     * 把事件序列净化成 OpenAI/DeepSeek 可接受的合法对话：既裁掉尾部<b>悬空 tool_calls</b>（assistant 发了调用但没结果），
     * 也丢掉<b>孤儿 tool 结果</b>（{@code role:tool} 消息的 id 在其之前并无对应的 assistant {@code tool_calls}）。
     *
     * <p>为什么需要后者：{@link #cleanPrefixLength} 只按「pending 是否清空」找可截断点，对「id 从未入过 pending」的
     * 孤儿 tool 结果是 no-op（remove 不存在的 id 什么也不做），于是孤儿会被原样保留。而 API 要求每条 tool 消息都必须
     * 紧跟一个含匹配 {@code tool_call_id} 的 assistant 消息，否则 {@code 400 Bad Request}。恢复会话（{@code -c}）时若历史里
     * 残留这种孤儿（曾观测到 AskUserQuestion 被中断留下的孤儿结果），首个请求就会 400——本方法在加载时把它清掉。
     *
     * <p>做法：三遍纯函数流水线，每遍无改动时都返回<b>同一引用</b>，故整体在无需改动时亦返回入参同引用：
     * <ol>
     *   <li>{@link #removeOrphanToolResults}：丢孤儿 tool 结果 / 重建部分孤儿；</li>
     *   <li>{@link #collapseConsecutiveSameRole}：折叠连续同角色（user↔user、普通 assistant↔assistant）——修复
     *       「gpt 回合 {@code after()} 抛 No session ID 致 assistant 不落盘，堆出连续 USER」被 DeepSeek 拒收的 400；
     *       排在删孤儿<b>之后</b>，因删掉夹在两 user 间的孤儿 tool 会新暴露出连续 user；</li>
     *   <li>{@link #trimToCleanPrefix}：{@link #cleanPrefixLength} 裁尾部悬空 tool_calls（折叠只动纯文本、不碰 tool 配对，故不影响此步）。</li>
     * </ol>
     *
     * <p><b>内部类型</b>：升 public 仅为跨包装配，勿在 agent 包外依赖。
     */
    public static List<SessionEvent> sanitize(List<SessionEvent> events) {
        // 先修「调用与结果不相邻」：这一步会剥掉悬空 tool_calls，随之产生的孤儿结果交给下一遍清理
        List<SessionEvent> fixed = repairToolAdjacency(events);
        List<SessionEvent> a = removeOrphanToolResults(fixed);
        // 官方 2.1.0 append-only：boundary payload 按事件 id 引用 summary/preserved 集合，
        // 折叠会把多个事件合并成一个（只留首条 id），被引用的 id 随之消失——活跃视图就只剩 summary。
        // 但「整段跳过」又放过了边界<b>之后</b>的连续同角色（实测：压缩边界后跟着两条 assistant，
        // DeepSeek 同样 400）。折中：边界之前的区间原样不动，只折叠最后一条边界之后的尾部——
        // 那段事件还没被任何 boundary 引用，合并是安全的。
        List<SessionEvent> b = collapseTailAfterLastBoundary(a);
        return trimToCleanPrefix(b);
    }

    /** 只对最后一条非 MESSAGE 事件之后的区间做折叠；无 boundary 时整段折叠。无改动返回同一引用。 */
    static List<SessionEvent> collapseTailAfterLastBoundary(List<SessionEvent> events) {
        int lastBoundary = -1;
        for (int i = 0; i < events.size(); i++) {
            if (!events.get(i).hasMessage()) {
                lastBoundary = i;
            }
        }
        if (lastBoundary < 0) {
            return collapseConsecutiveSameRole(events);
        }
        List<SessionEvent> tail = events.subList(lastBoundary + 1, events.size());
        List<SessionEvent> collapsedTail = collapseConsecutiveSameRole(tail);
        if (collapsedTail == tail) {
            return events;                       // 尾部无改动：整体也不动，保持同一引用
        }
        List<SessionEvent> out = new ArrayList<>(events.subList(0, lastBoundary + 1));
        out.addAll(collapsedTail);
        return out;
    }

    /**
     * 修复「{@code assistant(tool_calls)} 与它的 tool 结果不相邻」的历史。
     *
     * <p><b>为什么需要这一遍</b>：{@link #removeOrphanToolResults} 只丢「id 从没被任何 assistant 声明过」
     * 的孤儿结果；{@link #cleanPrefixLength} 只裁尾部。两者都看不见<b>中间</b>被打断的配对——
     * 实测坏形状（用户会话 {@code 20261211T154731-4987bd.json}）：
     * <pre>
     * 26 ASSISTANT toolCalls=4  →  27 COMPACTION 边界  →  28 USER  →  29 ASSISTANT  →  30 TOOL(正是 26 的 4 条结果)
     * </pre>
     * 每个 id 都能对上，所以孤儿清理放过它；而 DeepSeek 要求 tool 结果紧跟声明的 assistant，于是整条请求 400，
     * 且坏历史常驻内存、之后每条请求都 400。
     *
     * <p><b>做法：剥调用而不是搬结果</b>。把被打断那条 assistant 的 tool_calls 去掉（保留它的正文）；
     * 正文为空则整条丢弃——空 assistant 同样会被厂商拒收。这样处理过的历史在<b>压缩视图</b>里也安全：
     * 搬动结果可能把它挪到压缩边界之前而被视图隐藏，反而制造新的悬空调用。
     */
    static List<SessionEvent> repairToolAdjacency(List<SessionEvent> events) {
        List<SessionEvent> out = new ArrayList<>(events.size());
        Set<String> open = new HashSet<>();
        int opener = -1;                       // 声明 open 里那些 id 的 assistant 在 out 中的下标
        boolean changed = false;
        for (SessionEvent ev : events) {
            if (!ev.hasMessage()) {
                out.add(ev);                   // 非 MESSAGE 事件（压缩边界等）：不打断配对，也不算「相邻内容」
                continue;
            }
            Message m = ev.getMessage();
            if (m instanceof ToolResponseMessage trm) {
                out.add(ev);
                for (ToolResponseMessage.ToolResponse tr : trm.getResponses()) {
                    open.remove(tr.id());
                }
                if (open.isEmpty()) {
                    opener = -1;
                }
                continue;
            }
            if (!open.isEmpty()) {
                // 上一条 assistant 的调用没等到结果就被别的消息打断了 → 剥掉调用
                changed = true;
                if (opener >= 0 && opener < out.size()) {
                    SessionEvent stripped = stripToolCalls(out.get(opener));
                    if (stripped == null) {
                        out.remove(opener);    // 正文为空：整条丢弃，留一条空 assistant 照样 400
                    } else {
                        out.set(opener, stripped);
                    }
                }
                open.clear();
                opener = -1;
            }
            out.add(ev);
            if (m instanceof AssistantMessage am && am.hasToolCalls()) {
                for (AssistantMessage.ToolCall tc : am.getToolCalls()) {
                    open.add(tc.id());
                }
                opener = out.size() - 1;
            }
        }
        return changed ? out : events;
    }

    /** 去掉 assistant 的 tool_calls；正文为空时返回 null（调用方丢弃整条事件）。 */
    private static SessionEvent stripToolCalls(SessionEvent ev) {
        String text = ev.getMessage().getText();
        if (text == null || text.isBlank()) {
            return null;
        }
        SessionEvent.Builder b = SessionEvent.builder()
                .id(ev.getId())
                .sessionId(ev.getSessionId())
                .timestamp(ev.getTimestamp())
                .message(new AssistantMessage(text));
        if (ev.getMetadata() != null) {
            b.metadata(ev.getMetadata());
        }
        return b.build();
    }

    private static boolean hasNonMessageEvent(List<SessionEvent> events) {
        for (SessionEvent e : events) {
            if (!e.hasMessage()) {
                return true;
            }
        }
        return false;
    }

    /**
     * 一遍扫描维护「未被覆盖的 tool_call id 集合 open」。assistant(tool_calls) 把 id 记入 open；每条 tool 消息
     * 只保留 id 命中 open 的结果（并从 open 移除），命中为空则整条丢弃、部分命中则重建为只含命中项。无改动返回同一引用。
     */
    static List<SessionEvent> removeOrphanToolResults(List<SessionEvent> events) {
        List<SessionEvent> filtered = new ArrayList<>(events.size());
        Set<String> open = new HashSet<>();
        boolean changed = false;
        for (SessionEvent ev : events) {
            if (!ev.hasMessage()) {
                filtered.add(ev);   // 非 MESSAGE 事件（压缩 boundary 等）：原样透传，不参与 tool 配平
                continue;
            }
            Message m = ev.getMessage();
            if (m instanceof AssistantMessage am && am.hasToolCalls()) {
                for (AssistantMessage.ToolCall tc : am.getToolCalls()) open.add(tc.id());
                filtered.add(ev);
            } else if (m instanceof ToolResponseMessage trm) {
                List<ToolResponseMessage.ToolResponse> kept = new ArrayList<>();
                for (ToolResponseMessage.ToolResponse tr : trm.getResponses()) {
                    if (open.remove(tr.id())) kept.add(tr);   // 命中一个待覆盖的 tool_call：保留；否则是孤儿，丢弃
                }
                if (kept.isEmpty()) {
                    changed = true;                            // 整条都是孤儿 → 丢弃
                } else if (kept.size() == trm.getResponses().size()) {
                    filtered.add(ev);                          // 全部命中 → 原样保留
                } else {
                    filtered.add(withResponses(ev, kept));     // 部分命中 → 重建为只含命中项
                    changed = true;
                }
            } else {
                filtered.add(ev);
            }
        }
        return changed ? filtered : events;
    }

    /** 尾部悬空 tool_calls 裁剪：截到最长干净前缀。无需裁剪返回同一引用。 */
    static List<SessionEvent> trimToCleanPrefix(List<SessionEvent> events) {
        int clean = cleanPrefixLength(events);
        return clean < events.size() ? new ArrayList<>(events.subList(0, clean)) : events;
    }

    /**
     * 折叠相邻的同角色消息，使会话满足「user/assistant 交替」（严格厂商如 DeepSeek 拒收连续同角色，返回 400）。
     * 只折叠两类：相邻 {@link UserMessage}，以及相邻<b>普通</b> {@link AssistantMessage}（{@code !hasToolCalls()}）；
     * 文本用 {@code "\n\n"} 拼接、<b>不丢内容</b>，保留<b>首条</b>事件的信封（id/时间戳/branch/metadata）以稳定时序。
     *
     * <p>类型判定即安全边界：{@link ToolResponseMessage} 与带 {@code tool_calls} 的 assistant 永不参与合并，
     * 故 tool_call / tool 结果的配对结构（{@link #cleanPrefixLength} / {@link #removeOrphanToolResults} 依赖）分毫不动；
     * {@link org.springframework.ai.chat.messages.SystemMessage} 亦不合并。无改动返回同一引用。
     */
    static List<SessionEvent> collapseConsecutiveSameRole(List<SessionEvent> events) {
        List<SessionEvent> out = new ArrayList<>(events.size());
        boolean changed = false;
        for (SessionEvent ev : events) {
            if (!ev.hasMessage()) {
                out.add(ev);   // 非 MESSAGE 事件（压缩 boundary 等）：不与任何消息合并
                continue;
            }
            if (!out.isEmpty()) {
                SessionEvent last = out.get(out.size() - 1);
                Message prev = last.hasMessage() ? last.getMessage() : null;   // 前一个是 boundary 时不可合并
                Message cur = ev.getMessage();
                if (mergeableUsers(prev, cur) || mergeableAssistants(prev, cur)) {
                    out.set(out.size() - 1, mergeText(out.get(out.size() - 1), ev));   // 保留首条信封
                    changed = true;
                    continue;
                }
            }
            out.add(ev);
        }
        return changed ? out : events;
    }

    private static boolean mergeableUsers(Message prev, Message cur) {
        return prev instanceof UserMessage && cur instanceof UserMessage;
    }

    /**
     * 相邻 assistant 可合并，但<b>两条都带 tool_calls</b>时不行——各自的结果必须紧跟各自的声明。
     *
     * <p>「普通 assistant + 带 tool_calls 的 assistant」是实测到的坏形状（压缩边界后紧跟
     * 一条正文、再跟一条带调用的 assistant）：DeepSeek 同样按「连续同角色」拒收。
     * 合并时保留后一条的 tool_calls，结果仍然紧跟合并后的这一条。
     */
    private static boolean mergeableAssistants(Message prev, Message cur) {
        // 只允许「前一条不带 tool_calls」的合并：
        // 若前一条带调用，它后面本该紧跟结果，出现相邻普通 assistant 说明配对已坏——
        // 合并会把调用吞掉、让结果变孤儿，这类形状交给 repairToolAdjacency 先剥调用。
        return prev instanceof AssistantMessage pa && !pa.hasToolCalls()
                && cur instanceof AssistantMessage;
    }

    /** 把 cur 的文本并入 prevEv，重建同角色消息（user→UserMessage / assistant→AssistantMessage），保留 prevEv 信封。 */
    private static SessionEvent mergeText(SessionEvent prevEv, SessionEvent curEv) {
        String merged = concat(prevEv.getMessage().getText(), curEv.getMessage().getText());
        Message m;
        if (prevEv.getMessage() instanceof UserMessage) {
            m = new UserMessage(merged);
        } else {
            AssistantMessage pa = (AssistantMessage) prevEv.getMessage();
            AssistantMessage ca = (AssistantMessage) curEv.getMessage();
            // 由 mergeableAssistants 保证至少一条不带 tool_calls：有调用的那条说了算
            List<AssistantMessage.ToolCall> calls =
                    ca.hasToolCalls() ? ca.getToolCalls() : pa.getToolCalls();
            m = AssistantMessage.builder().content(merged).toolCalls(calls).build();
        }
        SessionEvent.Builder b = SessionEvent.builder()
                .id(prevEv.getId())
                .sessionId(prevEv.getSessionId())
                .timestamp(prevEv.getTimestamp())
                .message(m);
        if (prevEv.getMetadata() != null) {
            b.metadata(prevEv.getMetadata());
        }
        return b.build();
    }

    /** 用 {@code "\n\n"} 拼接两段文本；任一为空/空白则返回另一段（避免多余分隔符与空内容）。 */
    private static String concat(String a, String b) {
        boolean ae = a == null || a.isBlank();
        boolean be = b == null || b.isBlank();
        if (ae) return b == null ? "" : b;
        if (be) return a;
        return a + "\n\n" + b;
    }

    /** 用给定的（子集）tool 结果重建一条 tool 事件，保留其余元数据（id/sessionId/timestamp/metadata）。 */
    private static SessionEvent withResponses(SessionEvent ev, List<ToolResponseMessage.ToolResponse> kept) {
        SessionEvent.Builder b = SessionEvent.builder()
                .id(ev.getId())
                .sessionId(ev.getSessionId())
                .timestamp(ev.getTimestamp())
                .message(ToolResponseMessage.builder().responses(kept).build());
        if (ev.getMetadata() != null) {
            b.metadata(ev.getMetadata());
        }
        return b.build();
    }
}
