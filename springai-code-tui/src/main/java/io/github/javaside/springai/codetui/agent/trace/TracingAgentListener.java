package io.github.javaside.springai.codetui.agent.trace;

import io.github.javaside.springai.codetui.agent.seam.AgentListener;
import io.github.javaside.springai.codetui.agent.seam.AskRequest;
import io.github.javaside.springai.codetui.agent.seam.PermissionRequest;
import io.github.javaside.springai.codetui.agent.seam.PlanRequest;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 监听器装饰器：把每个回调<b>原样转发</b>给 delegate，同时按语义打点。
 *
 * <p><b>转发是硬约束</b>。追踪是旁挂功能，一旦它改变了对话行为，就比没有追踪更糟。
 * 尤其两条：
 * <ul>
 *   <li>审批类回调（{@code onPermissionRequested} / {@code onPlanSubmitted} / {@code onQuestionAsked}）
 *       只转发、<b>绝不应答</b>。顺手调一次 {@code super} 会触发接口默认实现的立即应答
 *       （DENY / KEEP_PLANNING），一次性的应答口被消费掉，用户随后的真实选择被丢弃。</li>
 *   <li>带 {@code taskId} / {@code modelLabel} 的重载必须逐个覆写。接口的默认实现是
 *       「委托给短版本」，若装饰器只实现短版本，带 taskId 的调用就会被降级——
 *       {@code ConversationState} 里那些按 taskId 分流的覆写将永远不被调用，
 *       子 agent 的工具与委派在 UI 上失去归属。</li>
 * </ul>
 *
 * <p><b>不逐 token 落事件</b>：{@code onAssistantToken} / {@code onReasoningToken} 每秒上百次，
 * 逐条记会把时间线淹掉。思考只在 flush 点（工具开始 / 正文开始 / 回合结束）聚合成一条。
 *
 * <p>线程安全：思考增量来自 reactor 线程，工具与回合事件来自 agent 线程，
 * 故聚合状态用锁保护、工具起点用 {@link ConcurrentHashMap}。
 */
public final class TracingAgentListener implements AgentListener {

    private static final String SELF = "TracingAgentListener#";

    private final AgentListener delegate;
    private final TraceRecorder recorder;

    /** 工具起点：key 见 {@link #toolKey}，子 agent 的同名工具靠 taskId 区分。 */
    private final Map<String, ToolStart> toolStarts = new ConcurrentHashMap<>();

    private final Object reasoningLock = new Object();
    private long reasoningStartMillis;
    private long reasoningStartNanos;
    private long reasoningChars;
    /** 思考正文（封顶 {@link TraceText#MAX_DETAIL}，超了只留前面并打标）。 */
    private final StringBuilder reasoningText = new StringBuilder();
    private boolean reasoningOverflow;

    private volatile long compactionStartMillis;
    private volatile long compactionStartNanos;

    public TracingAgentListener(AgentListener delegate, TraceRecorder recorder) {
        this.delegate = Objects.requireNonNull(delegate, "delegate 不可为 null：追踪不能替代真正的落地端");
        this.recorder = Objects.requireNonNull(recorder, "recorder 不可为 null");
    }

    // ── 回合 ──

    @Override
    public void onTurnStarted(long turnId) {
        recorder.startTurn(turnId);
        delegate.onTurnStarted(turnId);
    }

    @Override
    public void onUserMessage(long turnId, String text) {
        recorder.add(TraceEvent.point(TraceStage.INPUT, SELF + "onUserMessage", "用户输入", text, ""));
        delegate.onUserMessage(turnId, text);
    }

    @Override
    public void onAssistantToken(long turnId, String token) {
        flushReasoning();   // 正文一开始，思考就结束了
        delegate.onAssistantToken(turnId, token);
    }

    @Override
    public void onReasoningToken(long turnId, String token) {
        delegate.onReasoningToken(turnId, token);
        if (token == null || token.isEmpty()) {
            return;
        }
        synchronized (reasoningLock) {
            if (reasoningChars == 0L) {
                reasoningStartMillis = System.currentTimeMillis();
                reasoningStartNanos = System.nanoTime();
            }
            reasoningChars += token.length();
            int room = TraceText.MAX_DETAIL - reasoningText.length();
            if (room <= 0) {
                reasoningOverflow = true;
            } else {
                int take = Math.min(room, token.length());
                reasoningText.append(token, 0, take);
                if (take < token.length()) {
                    reasoningOverflow = true;
                }
            }
        }
    }

    // ── 工具 ──

    @Override
    public void onToolStarted(long turnId, String toolName, String input) {
        flushReasoning();   // 先落思考，时间线上「想 → 做」的顺序才对
        toolStarts.put(toolKey(null, toolName),
                new ToolStart(input, System.currentTimeMillis(), System.nanoTime()));
        delegate.onToolStarted(turnId, toolName, input);
    }

    @Override
    public void onToolFinished(long turnId, String toolName, String output, boolean ok) {
        recordToolSpan(null, toolName, output, ok);
        delegate.onToolFinished(turnId, toolName, output, ok);
    }

    @Override
    public void onToolStarted(long turnId, String taskId, String toolName, String input) {
        // 不 flush 思考：子 agent 的工具不该截断主 agent 的思考聚合（一期只保证主干顺序）
        toolStarts.put(toolKey(taskId, toolName),
                new ToolStart(input, System.currentTimeMillis(), System.nanoTime()));
        delegate.onToolStarted(turnId, taskId, toolName, input);
    }

    @Override
    public void onToolFinished(long turnId, String taskId, String toolName, String output, boolean ok) {
        recordToolSpan(taskId, toolName, output, ok);
        delegate.onToolFinished(turnId, taskId, toolName, output, ok);
    }

    // ── 子 agent ──

    @Override
    public void onSubagentStarted(long turnId, String taskId, String agentName, String description) {
        recorder.add(TraceEvent.point(TraceStage.TOOL, SELF + "onSubagentStarted",
                "委派子 agent " + agentName + "：" + description, description, ""));
        delegate.onSubagentStarted(turnId, taskId, agentName, description);
    }

    @Override
    public void onSubagentStarted(long turnId, String taskId, String agentName, String description,
                                  String modelLabel) {
        recorder.add(TraceEvent.point(TraceStage.TOOL, SELF + "onSubagentStarted",
                "委派子 agent " + agentName + "（" + modelLabel + "）：" + description, description, ""));
        delegate.onSubagentStarted(turnId, taskId, agentName, description, modelLabel);
    }

    @Override
    public void onSubagentFinished(long turnId, String taskId, String finalText) {
        recorder.add(TraceEvent.point(TraceStage.TOOL, SELF + "onSubagentFinished",
                "子 agent 返回", "", finalText));
        delegate.onSubagentFinished(turnId, taskId, finalText);
    }

    @Override
    public void onSubagentFinished(long turnId, String taskId, String finalText, boolean ok) {
        recorder.add(TraceEvent.point(TraceStage.TOOL, SELF + "onSubagentFinished",
                ok ? "子 agent 正常返回" : "子 agent 失败返回", "", finalText,
                ok ? TraceEvent.OK : TraceEvent.FAIL));
        delegate.onSubagentFinished(turnId, taskId, finalText, ok);
    }

    // ── Todo ──

    @Override
    public void onTodoUpdated(long turnId, List<String> todoLines) {
        delegate.onTodoUpdated(turnId, todoLines);
    }

    @Override
    public void onTodoUpdated(long turnId, String taskId, List<String> todoLines) {
        delegate.onTodoUpdated(turnId, taskId, todoLines);
    }

    // ── 收尾 ──

    @Override
    public void onTurnComplete(long turnId) {
        flushReasoning();
        TurnTrace trace = recorder.snapshot();   // 先取快照，收尾事件本身不计入耗时
        recorder.add(TraceEvent.point(TraceStage.RESPONSE, SELF + "onTurnComplete",
                "回合结束 · 共 " + trace.totalMillis() + " ms · " + trace.events().size() + " 个步骤",
                "", ""));
        delegate.onTurnComplete(turnId);
    }

    @Override
    public void onError(long turnId, Throwable error) {
        flushReasoning();
        recorder.add(TraceEvent.point(TraceStage.ERROR, SELF + "onError",
                "回合异常：" + (error == null ? "未知错误" : error.getMessage()), "", "",
                TraceEvent.FAIL));
        delegate.onError(turnId, error);
    }

    // ── 重试 / 限额等待 ──

    @Override
    public void onRetryScheduled(long turnId, int attempt, int maxAttempts, long backoffMs, String reason) {
        recorder.add(TraceEvent.point(TraceStage.RETRY, SELF + "onRetryScheduled",
                "第 " + attempt + "/" + maxAttempts + " 次重试 · " + backoffMs + " ms 后 · " + reason,
                "", ""));
        delegate.onRetryScheduled(turnId, attempt, maxAttempts, backoffMs, reason);
    }

    @Override
    public void onQuotaWaitScheduled(long turnId, long resetAtEpochMs, String reason) {
        recorder.add(TraceEvent.point(TraceStage.RETRY, SELF + "onQuotaWaitScheduled",
                "限额等待到重置 · " + reason, "", ""));
        delegate.onQuotaWaitScheduled(turnId, resetAtEpochMs, reason);
    }

    // ── 人工介入 ──

    @Override
    public void onQuestionAsked(long turnId, AskRequest request) {
        recorder.add(TraceEvent.point(TraceStage.APPROVAL, SELF + "onQuestionAsked",
                "等待用户回答 · " + request.questions().size() + " 个问题", "", ""));
        delegate.onQuestionAsked(turnId, request);
    }

    /**
     * 只转发、只打点，<b>绝不应答</b>——详见类注释。
     */
    @Override
    public void onPermissionRequested(long turnId, PermissionRequest request) {
        recorder.add(TraceEvent.point(TraceStage.APPROVAL, SELF + "onPermissionRequested",
                "等待授权 · " + request.toolName() + " · " + request.reason(), request.target(), ""));
        delegate.onPermissionRequested(turnId, request);
    }

    /**
     * 只转发、只打点，<b>绝不应答</b>——详见类注释。
     */
    @Override
    public void onPlanSubmitted(long turnId, PlanRequest request) {
        recorder.add(TraceEvent.point(TraceStage.APPROVAL, SELF + "onPlanSubmitted",
                "等待计划审批", "", request.plan()));
        delegate.onPlanSubmitted(turnId, request);
    }

    @Override
    public void onRuleRecorded(long turnId, boolean ok, String message) {
        delegate.onRuleRecorded(turnId, ok, message);
    }

    @Override
    public void onGuardrailBypassed(long turnId, String what) {
        recorder.add(TraceEvent.point(TraceStage.NOTE, SELF + "onGuardrailBypassed",
                "BYPASS 放行了危险操作：" + what, "", ""));
        delegate.onGuardrailBypassed(turnId, what);
    }

    // ── 后台任务 ──

    @Override
    public void onBackgroundTaskStarted(String taskId, String agentName, String description) {
        recorder.add(TraceEvent.point(TraceStage.TOOL, SELF + "onBackgroundTaskStarted",
                "后台任务启动 · " + agentName + "：" + description, description, ""));
        delegate.onBackgroundTaskStarted(taskId, agentName, description);
    }

    @Override
    public void onBackgroundTaskStarted(String taskId, String agentName, String description,
                                        String modelLabel) {
        recorder.add(TraceEvent.point(TraceStage.TOOL, SELF + "onBackgroundTaskStarted",
                "后台任务启动 · " + agentName + "（" + modelLabel + "）：" + description, description, ""));
        delegate.onBackgroundTaskStarted(taskId, agentName, description, modelLabel);
    }

    @Override
    public void onBackgroundTaskFinished(String taskId, String finalText, boolean ok) {
        recorder.add(TraceEvent.point(TraceStage.TOOL, SELF + "onBackgroundTaskFinished",
                ok ? "后台任务完成" : "后台任务失败", "", finalText,
                ok ? TraceEvent.OK : TraceEvent.FAIL));
        delegate.onBackgroundTaskFinished(taskId, finalText, ok);
    }

    @Override
    public void onMcpReady(int serverCount, int toolCount) {
        recorder.add(TraceEvent.point(TraceStage.NOTE, SELF + "onMcpReady",
                "MCP 就绪 · " + serverCount + " 个 server / " + toolCount + " 个工具", "", ""));
        delegate.onMcpReady(serverCount, toolCount);
    }

    // ── 会话压缩 ──

    @Override
    public void onCompactionStarted(String reason) {
        compactionStartMillis = System.currentTimeMillis();
        compactionStartNanos = System.nanoTime();
        delegate.onCompactionStarted(reason);
    }

    @Override
    public void onCompactionFinished(int eventsRemoved, int tokensSaved) {
        recorder.add(TraceEvent.span(TraceStage.COMPACT, SELF + "onCompactionFinished",
                "压缩完成 · 移除 " + eventsRemoved + " 条 · 省 " + tokensSaved + " tokens",
                "", "", compactionStartMillis, elapsed(compactionStartNanos), TraceEvent.OK));
        delegate.onCompactionFinished(eventsRemoved, tokensSaved);
    }

    @Override
    public void onCompactionFailed(String message) {
        recorder.add(TraceEvent.span(TraceStage.COMPACT, SELF + "onCompactionFailed",
                "压缩失败：" + message, "", "", compactionStartMillis,
                elapsed(compactionStartNanos), TraceEvent.FAIL));
        delegate.onCompactionFailed(message);
    }

    // ── 钩子回执 ──

    @Override
    public void onHookNotice(String message) {
        recorder.add(TraceEvent.point(TraceStage.NOTE, SELF + "onHookNotice", message, "", ""));
        delegate.onHookNotice(message);
    }

    // ── 内部 ──

    private void recordToolSpan(String taskId, String toolName, String output, boolean ok) {
        ToolStart start = toolStarts.remove(toolKey(taskId, toolName));
        if (start == null) {
            // 没有配对的开始（例如中途接管）：宁可不记，也不能因为追踪抛异常打断对话
            return;
        }
        String who = taskId == null ? "" : "子 agent " + taskId + " 的";
        recorder.add(TraceEvent.span(TraceStage.TOOL, SELF + "onToolFinished",
                who + "工具 " + toolName + (ok ? " 完成" : " 失败"), start.input(), output,
                start.startMillis(), elapsed(start.startNanos()),
                ok ? TraceEvent.OK : TraceEvent.FAIL));
    }

    /** 把累积的思考落成一条事件（带思考正文）；没有思考时什么也不做。 */
    private void flushReasoning() {
        long chars;
        long startMillis;
        long startNanos;
        String text;
        boolean overflow;
        synchronized (reasoningLock) {
            if (reasoningChars == 0L) {
                return;
            }
            chars = reasoningChars;
            startMillis = reasoningStartMillis;
            startNanos = reasoningStartNanos;
            text = reasoningText.toString();
            overflow = reasoningOverflow;
            reasoningChars = 0L;
            reasoningText.setLength(0);
            reasoningOverflow = false;
        }
        String detail = text;
        if (overflow) {
            // 标记本身也要落在 MAX_DETAIL 以内，否则 TraceEvent 的二次截断会把这句话切掉。
            // 留 48 字符给「…（思考过长，只保留前 NNNNN 字符）」，再把正文裁到剩下的额度。
            int room = Math.max(0, TraceText.MAX_DETAIL - 48);
            String kept = text.length() > room ? text.substring(0, room) : text;
            detail = kept + "…（思考过长，只保留前 " + kept.length() + " 字符）";
        }
        recorder.add(TraceEvent.span(TraceStage.REASONING, SELF + "onReasoningToken",
                "思考 " + chars + " 字", "", detail, startMillis, elapsed(startNanos), TraceEvent.OK));
    }

    private static String toolKey(String taskId, String toolName) {
        return taskId == null ? toolName : taskId + "|" + toolName;
    }

    private static long elapsed(long startNanos) {
        return Math.max(0L, System.nanoTime() - startNanos);
    }

    private record ToolStart(String input, long startMillis, long startNanos) {
    }
}
