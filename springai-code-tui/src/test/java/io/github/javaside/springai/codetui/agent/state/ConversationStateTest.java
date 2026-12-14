package io.github.javaside.springai.codetui.agent.state;

import io.github.javaside.springai.codetui.agent.state.ConversationState.OutputLine;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** ConversationState 行内滚动模型的并发/取消过滤/状态机/分类 行为断言。 */
class ConversationStateTest {

    private static List<String> texts(List<OutputLine> lines) {
        return lines.stream().map(OutputLine::text).toList();
    }

    /** 1. 并发写在建助手行无异常 + 一致读 + 完成后定稿成一行（数量守恒）。 */
    @Test
    void concurrentTokens_noException_flushToOnePendingLine() throws Exception {
        ConversationState state = new ConversationState();
        long turn = 1L;
        state.onTurnStarted(turn);

        int threads = 8, perThread = 500;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicBoolean failed = new AtomicBoolean(false);

        for (int i = 0; i < threads; i++) {
            new Thread(() -> {
                try {
                    start.await();
                    for (int j = 0; j < perThread; j++) state.onAssistantToken(turn, "x");
                } catch (Throwable t) {
                    failed.set(true);
                } finally {
                    done.countDown();
                }
            }).start();
        }
        Thread reader = new Thread(() -> {
            try {
                start.await();
                while (done.getCount() > 0) state.streaming().length();
            } catch (Throwable t) {
                failed.set(true);
            }
        });
        reader.start();

        start.countDown();
        assertTrue(done.await(30, TimeUnit.SECONDS), "writers should finish");
        reader.join(5000);
        assertFalse(failed.get(), "no exception during concurrent read/write");

        assertEquals(threads * perThread, state.streaming().length(), "在建行累积所有 token");
        state.onTurnComplete(turn);
        assertEquals("", state.streaming(), "完成后在建行清空");
        List<OutputLine> drained = state.drainPending();
        assertEquals(1, drained.size(), "定稿成唯一一行");
        assertEquals(threads * perThread, drained.get(0).text().length(), "token 数量守恒");
        assertEquals(OutputLine.Kind.ASSISTANT, drained.get(0).kind(), "助手正文类型");
    }

    /**
     * 1.5 残行上限：超长残行（模型长时间不换行）会被切行下沉，残行预览永远 ≤ 上限。
     *
     * <p>回归：渲染线程每帧拿残行做预览/高亮/折行，若残行无限累积（实测百万字符单行），
     * 渲染线程被 O(百万) 的每帧字符串操作拖死，打字即卡。上限保证残行预览只面对有限长度。
     */
    @Test
    void streamingTail_capsOversizedPartialLine_bySinkingExcess() {
        ConversationState state = new ConversationState();
        state.onTurnStarted(1L);
        // 一次性灌入远超上限的残行（含换行，确保可切分）。
        String big = ("a".repeat(150_000) + "\n") + ("b".repeat(150_000));
        state.onAssistantToken(1L, big);
        // 残行回到上限内，且换行前的完整行已下沉定稿。
        assertTrue(state.streaming().length() <= 200_000, "残行不得超上限，实际=" + state.streaming().length());
        assertTrue(state.streaming().startsWith("b"), "残行保留最后一段，实际前缀=" + state.streaming().substring(0, 1));
        List<OutputLine> drained = state.drainPending();
        assertEquals(1, drained.size(), "超限完整行已定稿下沉");
        assertEquals(150_000, drained.get(0).text().length(), "下沉的是换行前那一段");
    }

    /** 2. 取消：在建行定稿进 pending，之后同回合迟到 token 被丢弃。 */
    @Test
    void cancel_flushesPartial_thenDropsLateTokens() {
        ConversationState state = new ConversationState();
        state.onTurnStarted(1L);
        state.onAssistantToken(1L, "abc");

        state.cancelCurrent();
        assertEquals("", state.streaming());
        assertEquals(List.of("abc"), texts(state.drainPending()), "取消把已产出的部分定稿");

        state.onAssistantToken(1L, "DEF");
        assertEquals("", state.streaming());
        assertTrue(state.drainPending().isEmpty(), "取消后迟到 token 不产生输出");
    }

    /** 2b. 切到新回合后，旧回合迟到 token 被丢弃，新回合正常。 */
    @Test
    void switchTurn_dropsOldLateTokens() {
        ConversationState state = new ConversationState();
        state.onTurnStarted(1L);
        state.onAssistantToken(1L, "old");
        state.onTurnComplete(1L);
        state.onTurnStarted(2L);
        state.onAssistantToken(1L, "late");
        state.onAssistantToken(2L, "new");
        state.onTurnComplete(2L);

        List<String> drained = texts(state.drainPending());
        assertTrue(drained.contains("old"), "旧回合 old 定稿");
        assertTrue(drained.contains("new"), "新回合 new 定稿");
        assertTrue(drained.stream().noneMatch(l -> l.contains("late")), "旧回合迟到 token 丢弃");
    }

    /** 2c. 思考过程：本回合累积，新回合清空，旧回合迟到增量丢弃。 */
    @Test
    void reasoning_accumulatesInTurnAndResetsOnNextTurn() {
        ConversationState state = new ConversationState();
        state.onTurnStarted(1L);
        state.onReasoningToken(1L, "先看目录");
        state.onReasoningToken(1L, "，再看构建");
        assertEquals("先看目录，再看构建", state.reasoning(), "思考增量应按到达顺序累积");

        state.onTurnStarted(2L);
        assertEquals("", state.reasoning(), "新回合必须清空，否则界面会残留上一问的思考");
    }

    @Test
    void reasoning_fromStaleTurnIsDropped() {
        ConversationState state = new ConversationState();
        state.onTurnStarted(1L);
        state.onTurnStarted(2L);
        state.onReasoningToken(1L, "迟到");
        assertEquals("", state.reasoning(), "旧回合的思考内容不能写进新回合");
    }

    /** 3. 状态机：ToolStarted→RUNNING_TOOL；ToolFinished→THINKING；TurnComplete→IDLE。 */
    @Test
    void statusMachine_tools_andComplete() {
        ConversationState state = new ConversationState();
        state.onTurnStarted(1L);
        assertEquals(ConversationState.Status.THINKING, state.status());
        state.onToolStarted(1L, "read", "file.txt");
        assertEquals(ConversationState.Status.RUNNING_TOOL, state.status());
        assertEquals("read", state.activeTool());
        state.onToolFinished(1L, "read", "ok", true);
        assertEquals(ConversationState.Status.THINKING, state.status());
        state.onTurnComplete(1L);
        assertEquals(ConversationState.Status.IDLE, state.status());
    }

    /** 4. 单飞判据：初始 idle；start 后非 idle；complete/error/cancel 后回 idle。 */
    @Test
    void singleFlight_isIdleTransitions() {
        ConversationState c = new ConversationState();
        assertTrue(c.isIdle());
        c.onTurnStarted(1L);
        assertFalse(c.isIdle());
        c.onTurnComplete(1L);
        assertTrue(c.isIdle());

        ConversationState e = new ConversationState();
        e.onTurnStarted(1L);
        e.onError(1L, new RuntimeException("boom"));
        assertTrue(e.isIdle());

        ConversationState x = new ConversationState();
        x.onTurnStarted(1L);
        x.cancelCurrent();
        assertTrue(x.isIdle());
    }

    /** 各类定稿行进 pending 且带正确类型（供 UI 分色）。 */
    @Test
    void finalizedLines_goToPending_withKinds() {
        ConversationState state = new ConversationState();
        state.onTurnStarted(1L);
        state.onUserMessage(1L, "hello");
        state.onToolStarted(1L, "grep", "foo");
        state.onToolFinished(1L, "grep", "out", true);
        state.onTodoUpdated(1L, List.of("a", "b"));
        state.onError(1L, new RuntimeException("bad"));

        List<OutputLine> p = state.drainPending();
        assertTrue(p.stream().anyMatch(l -> l.kind() == OutputLine.Kind.USER && l.text().contains("hello")));
        assertTrue(p.stream().anyMatch(l -> l.kind() == OutputLine.Kind.TOOL_START && l.text().contains("grep") && l.text().contains("foo")));
        assertTrue(p.stream().anyMatch(l -> l.kind() == OutputLine.Kind.TOOL_OK && l.text().contains("grep")));
        assertTrue(p.stream().anyMatch(l -> l.kind() == OutputLine.Kind.ERROR && l.text().contains("bad")));
        assertEquals(List.of("a", "b"), state.todoSnapshot(), "todo 进固定面板而非 scrollback");
    }

    /** 用户行透传 turnId：气泡旁的追踪按钮据此定位是哪一轮（其余行 -1）。 */
    @Test
    void userLineCarriesTurnId() {
        ConversationState state = new ConversationState();
        state.onTurnStarted(7L);
        state.onUserMessage(7L, "介绍下自己");

        List<OutputLine> lines = state.drainPending();
        OutputLine user = lines.stream().filter(l -> l.kind() == OutputLine.Kind.USER).findFirst().orElseThrow();
        assertEquals(7L, user.turnId(), "用户行的 turnId 必须透传，气泡追踪按钮靠它定位回合");
        assertTrue(lines.stream().filter(l -> l.kind() != OutputLine.Kind.USER)
                .allMatch(l -> l.turnId() == -1L), "非用户行不带回合归属");
        assertEquals(-1L, new OutputLine("x", OutputLine.Kind.INFO).turnId(), "旧构造器不传 turnId 时填 -1");
    }

    /** 回放按真实回合顺序赋 traceId：插话行不占号，两条真实用户行拿到各自的号。 */
    @Test
    void replayAssignsTraceIdsByRealUserTurn() {
        ConversationState state = new ConversationState();
        List<Message> history = List.of(
                new UserMessage("第一问"),
                new AssistantMessage("答一"),
                new UserMessage(io.github.javaside.springai.codetui.agent.interjection.InterjectionText
                        .wrap("中途插话")),
                new UserMessage("第二问"),
                new AssistantMessage("答二"));

        state.replayHistory(history, "已恢复会话", null,
                List.of(new ReplayTurn(101L, "第一问"), new ReplayTurn(102L, "第二问")));

        List<OutputLine> users = state.drainPending().stream()
                .filter(l -> l.kind() == OutputLine.Kind.USER).toList();
        assertEquals(3, users.size(), "插话也是 USER 行，共 3 条");
        assertEquals(101L, users.get(0).turnId(), "第一条真实用户行拿第一个 traceId");
        assertEquals(-1L, users.get(1).turnId(), "插话不产生新回合，不挂追踪");
        assertEquals(102L, users.get(2).turnId(), "第二条真实用户行拿第二个 traceId");
    }

    /** 流式按真实换行下沉：遇到 \n 的完整逻辑行下沉 scrollback，只留最后未换行残行。 */
    @Test
    void takeCompleteStreamingLines_splitsOnNewline_keepsPartial() {
        ConversationState state = new ConversationState();
        state.onTurnStarted(1L);
        state.onAssistantToken(1L, "L1\nL2\npart");
        assertEquals(List.of("L1", "L2"), state.takeCompleteStreamingLines(), "换行完整行下沉");
        assertEquals("part", state.streaming(), "未换行残行留在 live 区");
        assertTrue(state.takeCompleteStreamingLines().isEmpty(), "无新换行则不下沉");
        state.onTurnComplete(1L);
        assertEquals(List.of("part"), texts(state.drainPending()), "完成时残行定稿");
    }

    @Test
    void compaction_started_setsFlagAndReason() {
        ConversationState s = new ConversationState();
        assertFalse(s.isCompacting(), "初始不在压缩");

        s.onCompactionStarted("manual");

        assertTrue(s.isCompacting(), "started 后应处于压缩中");
        assertEquals("manual", s.compactReason());
        assertTrue(s.compactElapsedNanos() >= 0, "经过时间应可读且非负");
    }

    @Test
    void compaction_finished_clearsFlagAndPushesSummaryLine() {
        ConversationState s = new ConversationState();
        s.onCompactionStarted("auto");

        s.onCompactionFinished(7, 1234);

        assertFalse(s.isCompacting(), "finished 后应退出压缩中");
        assertTrue(s.drainPending().stream().anyMatch(l -> l.text().contains("7") && l.text().contains("1234")),
                "完成行应含移除事件数与节省 token");
    }

    @Test
    void compaction_finished_zeroRemoved_pushesNothingToCompactLine() {
        ConversationState s = new ConversationState();
        s.onCompactionStarted("manual");

        s.onCompactionFinished(0, 0);

        assertFalse(s.isCompacting());
        assertTrue(s.drainPending().stream().anyMatch(l -> l.text().contains("无可压缩")),
                "0 移除应提示无可压缩");
    }

    @Test
    void compaction_failed_clearsFlagAndPushesErrorLine() {
        ConversationState s = new ConversationState();
        s.onCompactionStarted("manual");

        s.onCompactionFailed("boom");

        assertFalse(s.isCompacting(), "failed 后应退出压缩中");
        assertTrue(s.drainPending().stream().anyMatch(l ->
                        l.text().contains("boom") && l.kind() == ConversationState.OutputLine.Kind.ERROR),
                "失败行应含原因且为 ERROR 类型");
    }

    @Test
    void compactElapsedNanos_isZero_whenNotCompacting() {
        ConversationState s = new ConversationState();
        assertEquals(0L, s.compactElapsedNanos(), "未压缩时经过时间应为 0");

        s.onCompactionStarted("manual");
        s.onCompactionFinished(1, 1);
        assertEquals(0L, s.compactElapsedNanos(), "压缩结束后经过时间应回到 0");
    }

    @Test
    void subagentEvents_produceNestedOutputLines() {
        ConversationState st = new ConversationState();
        st.onTurnStarted(1L);
        st.onSubagentStarted(1L, "task_1", "explore", "分析认证模块");
        st.onToolStarted(1L, "task_1", "Grep", "{\"pattern\":\"auth\"}");   // 4-arg (taskId) overload
        st.onSubagentFinished(1L, "task_1", "认证走 JWT\n（更多细节）");
        List<ConversationState.OutputLine> out = st.drainPending();
        // 找到三类子 agent 行
        assertTrue(out.stream().anyMatch(o -> o.kind() == ConversationState.OutputLine.Kind.SUBAGENT_START
                && o.text().contains("Task(explore)")));
        assertTrue(out.stream().anyMatch(o -> o.kind() == ConversationState.OutputLine.Kind.SUBAGENT_TOOL
                && o.text().contains("Grep")));
        assertTrue(out.stream().anyMatch(o -> o.kind() == ConversationState.OutputLine.Kind.SUBAGENT_END
                && o.text().contains("认证走 JWT") && !o.text().contains("更多细节")));  // 只取首行
    }

    @Test
    void mainFlowTool_withNullTaskId_usesNormalPath() {
        ConversationState st = new ConversationState();
        st.onTurnStarted(1L);
        st.onToolStarted(1L, null, "Bash", "{\"cmd\":\"ls\"}");   // taskId=null → 委托主流
        List<ConversationState.OutputLine> out = st.drainPending();
        assertTrue(out.stream().anyMatch(o -> o.kind() == ConversationState.OutputLine.Kind.TOOL_START
                && o.text().contains("Bash")));
    }

    @Test
    void toolStartCarriesRawArgumentsForEveryTool() {
        // 桌面端按原始入参取「读取哪个文件 / 执行什么命令」，而行文本里的入参被 summarize
        // 截断到 80 显示列（长路径只剩半截、文件名直接没了），所以 raw 不能再只给写文件工具。
        ConversationState st = new ConversationState();
        st.onTurnStarted(1L);
        String args = "{\"filePath\":\"f:\\\\AI\\\\springai-agentdemo\\\\springai-code-tui-desktop\\\\src\\\\main"
                + "\\\\java\\\\io\\\\github\\\\javaside\\\\ConversationView.java\"}";
        st.onToolStarted(1L, "Read", args);

        List<ConversationState.OutputLine> out = st.drainPending();
        ConversationState.OutputLine start = out.stream()
                .filter(o -> o.kind() == ConversationState.OutputLine.Kind.TOOL_START)
                .findFirst()
                .orElseThrow();
        assertEquals(args, start.raw(), "raw 必须是未截断的原始入参");
        assertFalse(start.text().contains("ConversationView.java"),
                "行文本仍按 80 显示列截断（长路径的文件名本来就进不去）：" + start.text());
    }

    /** 假的 Spring HTTP 异常：只暴露 {@code getResponseBodyAsString()}（ProviderErrors 用反射取正文）。 */
    private static final class FakeHttpError extends RuntimeException {

        private final String body;

        FakeHttpError(String message, String body) {
            super(message);
            this.body = body;
        }

        public String getResponseBodyAsString() {
            return body;
        }
    }

    @Test
    void formatErrorShowsProviderResponseBody() {
        // 用户实际看到的「⚠ 出错：400 Bad Request from POST ...」只有状态码，等于没说；
        // 服务商给的原因在响应正文里，必须提出来。
        String shown = ConversationState.formatError(new FakeHttpError(
                "400 Bad Request from POST https://api.deepseek.com/chat/completions",
                "{\"error\":{\"message\":\"Invalid request: messages[1] must have role\"}}"));

        assertTrue(shown.contains("messages[1] must have role"), "正文里的原因要显示出来：" + shown);
        assertFalse(shown.contains("400 Bad Request"), "不要只显示状态码：" + shown);
    }

    @Test
    void isBusy_trueWhenTurnActive_orCompacting_elseFalse() {
        ConversationState s = new ConversationState();
        assertFalse(s.isBusy(), "初始空闲、未压缩：不忙");

        s.onTurnStarted(1L);
        assertTrue(s.isBusy(), "回合进行中：忙");
        s.onTurnComplete(1L);
        assertFalse(s.isBusy(), "回合结束：不忙");

        s.onCompactionStarted("manual");
        assertTrue(s.isBusy(), "压缩中：忙（即便无活跃回合）");
        s.onCompactionFinished(1, 1);
        assertFalse(s.isBusy(), "压缩结束：不忙");
    }

    // ── todo 面板（主 agent 的 todo，taskId==null）vs 任务面板（子 agent 状态） ──

    @Test
    void todoPanel_onlyTakesMainAgentTodo_discardsSubagentTodo() {
        // taskId==null 是主 agent 的 todo → 进 todo 面板；taskId!=null 是子 agent 内部 todo → 丢弃
        ConversationState s = new ConversationState();
        s.onTurnStarted(1L);
        s.onTodoUpdated(1L, null, List.of("▶ 计划1", "○ 计划2"));      // 主 agent todo
        s.onSubagentStarted(1L, "t1", "implementer", "实现计划1");
        s.onTodoUpdated(1L, "t1", List.of("✓ 写测试", "▶ 实现"));      // 子 agent 内部 todo：应被丢弃
        assertEquals(List.of("▶ 计划1", "○ 计划2"), s.todoSnapshot(), "todo 面板只显主 agent todo，不被子 agent 覆盖");
    }

    @Test
    void taskPanel_started_addsRunningEntry() {
        ConversationState s = new ConversationState();
        s.onTurnStarted(1L);
        s.onSubagentStarted(1L, "t1", "explore", "分析认证模块");
        List<ConversationState.SubtaskView> snap = s.subtaskSnapshot();
        assertEquals(1, snap.size());
        assertEquals("explore", snap.get(0).agentName());
        assertEquals("分析认证模块", snap.get(0).description());
        assertEquals(ConversationState.SubtaskStatus.RUNNING, snap.get(0).status());
    }

    @Test
    void taskPanel_finishedOk_marksDone() {
        ConversationState s = new ConversationState();
        s.onTurnStarted(1L);
        s.onSubagentStarted(1L, "t1", "explore", "d");
        s.onToolStarted(1L, "t1", "Grep", "{}");
        s.onSubagentFinished(1L, "t1", "结论文本", true);
        assertEquals(ConversationState.SubtaskStatus.DONE, s.subtaskSnapshot().get(0).status());
        assertEquals("", s.subtaskSnapshot().get(0).currentTool(), "完成后清空当前工具");
    }

    @Test
    void taskPanel_finishedFail_marksFailed() {
        ConversationState s = new ConversationState();
        s.onTurnStarted(1L);
        s.onSubagentStarted(1L, "t1", "explore", "d");
        s.onSubagentFinished(1L, "t1", "子 agent 执行失败：boom", false);
        assertEquals(ConversationState.SubtaskStatus.FAILED, s.subtaskSnapshot().get(0).status());
    }

    @Test
    void taskPanel_toolStart_updatesCurrentTool() {
        ConversationState s = new ConversationState();
        s.onTurnStarted(1L);
        s.onSubagentStarted(1L, "t1", "explore", "d");
        s.onToolStarted(1L, "t1", "Grep", "{\"pattern\":\"auth\"}");
        assertEquals("Grep", s.subtaskSnapshot().get(0).currentTool());
    }

    @Test
    void taskPanel_multipleSubagents_accumulate() {
        // 子 agent 逐个派发逐个累积（动态）：任务面板显全部已派子 agent 状态
        ConversationState s = new ConversationState();
        s.onTurnStarted(1L);
        s.onSubagentStarted(1L, "t1", "implementer", "d1");
        s.onSubagentFinished(1L, "t1", "done", true);
        s.onSubagentStarted(1L, "t2", "reviewer", "d2");
        List<ConversationState.SubtaskView> snap = s.subtaskSnapshot();
        assertEquals(2, snap.size(), "两个子 agent 都在任务面板");
        assertEquals(ConversationState.SubtaskStatus.DONE, snap.get(0).status(), "第一个已完成");
        assertEquals(ConversationState.SubtaskStatus.RUNNING, snap.get(1).status(), "第二个运行中");
    }

    @Test
    void taskPanel_turnStart_clearsBothPanels() {
        ConversationState s = new ConversationState();
        s.onTurnStarted(1L);
        s.onTodoUpdated(1L, null, List.of("▶ 计划1"));
        s.onSubagentStarted(1L, "t1", "implementer", "d");
        s.onTurnStarted(2L);
        assertTrue(s.todoSnapshot().isEmpty(), "新回合清空 todo 面板");
        assertTrue(s.subtaskSnapshot().isEmpty(), "新回合清空任务面板");
    }

    @Test
    void taskPanel_unknownTaskId_noCrashNoEntry() {
        ConversationState s = new ConversationState();
        s.onTurnStarted(1L);
        s.onToolStarted(1L, "ghost", "Grep", "{}");         // 无对应子任务
        s.onSubagentFinished(1L, "ghost", "x", true);       // 无对应子任务
        assertTrue(s.subtaskSnapshot().isEmpty(), "未知 taskId 不产生面板条、不抛异常");
    }

    @Test
    void subagentEvents_stillCoexistWithScrollbackLines() {
        // 回归：面板机制变了，但 scrollback 内联详情行不受影响（共存形态）
        ConversationState s = new ConversationState();
        s.onTurnStarted(1L);
        s.onSubagentStarted(1L, "t1", "explore", "分析认证");
        s.onToolStarted(1L, "t1", "Grep", "{\"pattern\":\"auth\"}");
        s.onSubagentFinished(1L, "t1", "认证走 JWT", true);
        List<ConversationState.OutputLine> out = s.drainPending();
        assertTrue(out.stream().anyMatch(o -> o.kind() == ConversationState.OutputLine.Kind.SUBAGENT_START));
        assertTrue(out.stream().anyMatch(o -> o.kind() == ConversationState.OutputLine.Kind.SUBAGENT_TOOL));
        assertTrue(out.stream().anyMatch(o -> o.kind() == ConversationState.OutputLine.Kind.SUBAGENT_END));
    }

    @Test
    void taskPanel_startedWithModel_showsModelInScrollbackAndPanel() {
        ConversationState s = new ConversationState();
        s.onTurnStarted(1L);
        s.onSubagentStarted(1L, "t1", "explore", "审查文档", "deepseek:deepseek-v4-pro");
        List<ConversationState.OutputLine> out = s.drainPending();
        assertTrue(out.stream().anyMatch(o -> o.kind() == ConversationState.OutputLine.Kind.SUBAGENT_START
                && o.text().contains("deepseek:deepseek-v4-pro")));
        assertEquals("deepseek:deepseek-v4-pro", s.subtaskSnapshot().get(0).model());
    }

    @Test
    void taskPanel_modelLabelWithEmbeddedNewline_foldedToSingleLine() {
        ConversationState s = new ConversationState();
        s.onTurnStarted(1L);
        s.onSubagentStarted(1L, "t1", "explore", "d", "openai:gpt-5.6-sol\nEVIL");
        List<ConversationState.OutputLine> out = s.drainPending();
        ConversationState.OutputLine startLine = out.stream()
                .filter(o -> o.kind() == ConversationState.OutputLine.Kind.SUBAGENT_START)
                .findFirst().orElseThrow();
        assertTrue(!startLine.text().contains("\n"), "模型标签里的换行必须被折叠，否则撕裂 scrollback 物理行，实际=" + startLine.text());
    }

    // ── -c 恢复时重建 todo 面板 ──

    @Test
    void replayHistorySeedsTodoPanelFromLastTodoWriteCall() {
        ConversationState state = new ConversationState();
        List<Message> history = List.of(
                new UserMessage("开始任务"),
                AssistantMessage.builder()
                        .toolCalls(List.of(new AssistantMessage.ToolCall("c1", "function", "TodoWrite",
                                "{\"todos\":[{\"content\":\"步骤一\",\"activeForm\":\"正在步骤一\",\"status\":\"completed\"},"
                                + "{\"content\":\"步骤二\",\"activeForm\":\"正在步骤二\",\"status\":\"in_progress\"}]}")))
                        .build());
        state.replayHistory(history);
        assertEquals(List.of("✓ 步骤一", "▶ 步骤二"), state.todoSnapshot(), "恢复应从历史重建 todo 面板");
    }

    @Test
    void replayHistoryLeavesTodoPanelEmptyWhenHistoryHasNoTodoWrite() {
        ConversationState state = new ConversationState();
        state.replayHistory(List.of(new UserMessage("问题"), new AssistantMessage("回答")));
        assertTrue(state.todoSnapshot().isEmpty(), "历史无 TodoWrite 时面板应保持空");
    }

    // ── /continue 续跑时保留 todo 面板 ──

    @Test
    void preserveTodoOnNextTurn_keepsTodoAcrossTurnStart() {
        ConversationState s = new ConversationState();
        s.onTurnStarted(1L);
        s.onTodoUpdated(1L, null, List.of("✓ 步骤一", "▶ 步骤二"));

        s.preserveTodoOnNextTurn();
        s.onTurnStarted(2L);

        assertEquals(List.of("✓ 步骤一", "▶ 步骤二"), s.todoSnapshot(), "/continue 续跑不应清空上一份计划");
    }

    @Test
    void preserveTodoOnNextTurn_isOneShot() {
        ConversationState s = new ConversationState();
        s.onTurnStarted(1L);
        s.onTodoUpdated(1L, null, List.of("▶ 计划1"));

        s.preserveTodoOnNextTurn();
        s.onTurnStarted(2L);          // 消费掉这次保留标记
        s.onTurnStarted(3L);          // 未再声明保留：应恢复默认清空

        assertTrue(s.todoSnapshot().isEmpty(), "保留标记只管一次，之后的新回合仍要清空");
    }

    @Test
    void preserveTodoOnNextTurn_stillClearsSubtaskPanel() {
        ConversationState s = new ConversationState();
        s.onTurnStarted(1L);
        s.onTodoUpdated(1L, null, List.of("▶ 计划1"));
        s.onSubagentStarted(1L, "t1", "implementer", "d");

        s.preserveTodoOnNextTurn();
        s.onTurnStarted(2L);

        assertTrue(s.subtaskSnapshot().isEmpty(), "子 agent 任务面板仍按回合清空，不受 todo 保留影响");
    }

}
