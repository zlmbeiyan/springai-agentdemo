package io.github.javaside.springai.codetui.agent.state;

import io.github.javaside.springai.codetui.agent.AgentTools;
import io.github.javaside.springai.codetui.agent.goal.GoalText;
import io.github.javaside.springai.codetui.agent.interjection.InterjectionText;
import io.github.javaside.springai.codetui.agent.session.UserTextStripper;
// 嵌套类同包也须显式导入：简单名只对同包的顶层类型生效，OutputLine 在 ConversationState 里。
import io.github.javaside.springai.codetui.agent.state.ConversationState.OutputLine;
import io.github.javaside.springai.codetui.agent.state.ConversationState.OutputLine.Kind;
import org.springaicommunity.agent.tools.TodoWriteTool.Todos;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;

/**
 * 把已恢复会话的历史消息转成一批定稿 {@link OutputLine} 交 UI 回放，使重开会话时界面直观重现
 * 上次对话（仿 Claude Code 的 {@code --continue}），而不只是「已恢复 N 条」一行提示。
 *
 * <p>渲染刻意与实时通道一致：用户块 {@code ›} + 助手正文 + 紧凑的工具调用/结果标记
 * （{@code ⏺} / {@code ⎿ ✓}），UI 侧逐行按 {@link OutputLine.Kind} 着色即可。
 * 跳过 {@code SYSTEM}（grounding 提示，本就不显示）。
 * 工具不重绘 diff（{@code raw=null} 即回退单行摘要）——历史里的原文件可能早已改变，重绘会误导。
 */
final class HistoryReplay {

    private HistoryReplay() {}

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 历史消息 → 回放行（不含头尾提示，由调用方补）。null/空返回空列表。 */
    static List<OutputLine> toReplayLines(List<Message> messages) {
        return toReplayLines(messages, List.of());
    }

    /**
     * 同上，但按「真实回合」位置给用户行补 traceId（桌面端追踪按钮用）。
     *
     * <p>只给真实用户回合配号：插话（{@link InterjectionText#OPEN} 包裹）与 goal 合成消息
     * 不占号——它们不产生新的追踪存档，配了会指向错的回合。
     *
     * <p><b>列表是按位对齐的</b>：第 i 个真实回合取 {@code traceIdsByTurn.get(i)}，取到 -1
     * 表示「这轮没有可用存档」，气泡不挂按钮。按位而不是「取到一个才前进」，是因为位置本身就是
     * 回合序号——错一位就会让每条气泡都指向别人的存档（用户实测：4 条相同的消息点开是同一轮）。
     */
    static List<OutputLine> toReplayLines(List<Message> messages, List<Long> traceIdsByTurn) {
        List<OutputLine> out = new ArrayList<>();
        if (messages == null) {
            return out;
        }
        int traceCursor = 0;
        for (Message m : messages) {
            switch (m.getMessageType()) {
                case USER -> {
                    String stored = safe(m.getText());
                    // goal 合成消息（GoalText）：自动轮与评估结论标记都不是用户说的话——
                    // 各渲一行 INFO 指路（详情看 goal 轨迹/评估标记聚合行），不重放正文为用户块，
                    // 否则 -c 之后满屏重复的循环 prompt。
                    if (GoalText.isContinueMessage(stored)) {
                        out.add(new OutputLine("◎ goal 继续（自动轮，详情见评估轨迹）", Kind.INFO));
                        continue;
                    }
                    if (stored.startsWith(GoalText.EVAL_OPEN)) {
                        out.add(new OutputLine("◎ goal 评估："
                                + GoalText.unwrapEvaluation(stored).replaceAll("\\R+", " "), Kind.INFO));
                        continue;
                    }
                    out.add(new OutputLine("", Kind.ASSISTANT));                 // 回合间留白，与 onUserMessage 一致
                    // 会话持久化的是「注入后」的有效文本；实时 UI 只显示用户原文（onUserMessage 传 text 而非
                    // effectiveText），回放须一致，故剥掉 CodingAgent.injectSkill 注入的 <skill_instruction> 前缀。
                    // 贴图注入的引用块同理：存的是八行机器格式，回放须渲成一行 📎。
                    // 先剥技能前缀再剥引用块——两者互不重叠，固定顺序便于推理。
                    // 插话的 [interjection] 包裹同理，且更要紧：里面那段是<b>给模型的行为指引</b>，
                    // 不剥就成了「用户说过这句话」（拆包裹与包裹同住 InterjectionText）。
                    // 单行 OutputLine 即可——userBlock 自身按 \n 拆行、软折（与实时同路径）。
                    // 超长用户块与实时 onUserMessage 同规则折叠（foldUserEcho）：重开会话回放
                    // 照登全文的话，粘贴折叠只是把刷屏从当时挪到了重开之后。
                    // 插话不占回合号；真实回合按顺序取下一个 traceId 挂到气泡上。
                    boolean interjection = stored.startsWith(InterjectionText.OPEN);
                    long traceId = -1L;
                    if (!interjection) {
                        traceId = traceCursor < traceIdsByTurn.size() ? traceIdsByTurn.get(traceCursor) : -1L;
                        traceCursor++;      // 位置即回合序号，取没取到都要前进
                    }
                    out.add(new OutputLine("› " + ConversationState.foldUserEcho(stripFileReferences(
                            stripSkillInstruction(InterjectionText.unwrap(stored)))), Kind.USER, null, null, traceId));
                }
                case ASSISTANT -> {
                    String text = m.getText();
                    if (text != null && !text.isBlank()) {
                        // 逐行拆分——实时通道里助手正文经 flushStreaming 按 \n 拆成「一行一 OutputLine」，
                        // printer.assistant 只处理单行；整块多行喂进去会被 println 塌成一行（截断）。此处照抄该不变量。
                        for (String line : text.split("\n", -1)) {
                            out.add(new OutputLine(stripCr(line), Kind.ASSISTANT));
                        }
                    }
                    if (m instanceof AssistantMessage am && am.hasToolCalls()) {
                        for (AssistantMessage.ToolCall tc : am.getToolCalls()) {
                            String s = summarize(tc.arguments());
                            // raw 给完整入参：行文本里的摘要是截断过的（80 显示列），桌面端按 raw
                            // 取「读取哪个文件 / 搜索什么」，回放与实时才显示一致。
                            out.add(new OutputLine("⏺ " + tc.name() + (s.isEmpty() ? "" : "  " + s),
                                    Kind.TOOL_START, tc.name(), tc.arguments()));
                        }
                    }
                }
                case TOOL -> {
                    if (m instanceof ToolResponseMessage trm) {
                        for (ToolResponseMessage.ToolResponse r : trm.getResponses()) {
                            out.add(new OutputLine("  ⎿ " + r.name() + " ✓", Kind.TOOL_OK));
                        }
                    }
                }
                default -> { /* SYSTEM：grounding 提示，跳过不回放 */ }
            }
        }
        return out;
    }

    /** 恢复会话时重建 todo 面板：找历史里最后一次 TodoWrite 调用，取其参数还原成显示行（格式与
     *  {@link AgentTools#toLines} 完全一致——直接复用，不新写一份格式化逻辑）。找不到、或参数反序列化
     *  失败（容忍老版本残留数据）都返回空列表，不让恢复流程崩掉。 */
    static List<String> lastTodoSnapshot(List<Message> messages) {
        if (messages == null) {
            return List.of();
        }
        String lastArgs = null;
        for (Message m : messages) {
            if (m instanceof AssistantMessage am && am.hasToolCalls()) {
                for (AssistantMessage.ToolCall tc : am.getToolCalls()) {
                    if ("TodoWrite".equals(tc.name())) {
                        lastArgs = tc.arguments();
                    }
                }
            }
        }
        if (lastArgs == null) {
            return List.of();
        }
        try {
            return AgentTools.toLines(MAPPER.readValue(lastArgs, Todos.class));
        } catch (Exception ignore) {
            return List.of();
        }
    }

    /**
     * 历史消息与追踪存档的配对：返回与「真实回合」等长的号表，配对不上的位置填 -1。
     *
     * <p><b>为什么不能按序硬配</b>：追踪存档只覆盖「开启追踪之后」的回合。老会话里历史有 8 条用户
     * 消息、磁盘上只有 5 份存档，左对齐会让第 1 份存档落到第 1 条老消息上，于是每条气泡都指向别人
     * 的存档（用户实测：4 条一模一样的消息，点哪条都显示同一轮）。
     *
     * <p><b>规则：右对齐 + 用户原文逐位相等</b>。右对齐的依据是存档只可能对应最近的那些回合；
     * 文本校验再兜一层——中途有回合没存档时，错位后的文本多半对不上，于是不挂按钮。
     * 任何不确定都退化成「没有按钮」，绝不猜。
     */
    static List<Long> pairTraceIds(List<Message> messages, List<ReplayTurn> traces) {
        List<String> turns = userTurnTexts(messages);
        List<Long> ids = new ArrayList<>(turns.size());
        for (int i = 0; i < turns.size(); i++) {
            ids.add(-1L);
        }
        if (traces == null || traces.isEmpty()) {
            return ids;
        }
        int offset = Math.max(0, turns.size() - traces.size());
        for (int i = 0; i < traces.size(); i++) {
            int slot = offset + i;
            if (slot >= turns.size()) {
                break;
            }
            String said = plainUserText(traces.get(i).userText());
            if (said.isEmpty() || !said.equals(turns.get(slot))) {
                continue;                 // 存档没记原文，或这段历史没有对应存档：不挂按钮
            }
            ids.set(slot, traces.get(i).traceId());
        }
        return ids;
    }

    /** 真实回合的用户原文（顺序），与存档 INPUT 事件记的那份同口径。插话 / goal 合成消息不算回合。 */
    static List<String> userTurnTexts(List<Message> messages) {
        List<String> texts = new ArrayList<>();
        if (messages == null) {
            return texts;
        }
        for (Message m : messages) {
            if (m.getMessageType() != org.springframework.ai.chat.messages.MessageType.USER) {
                continue;
            }
            String stored = safe(m.getText());
            if (stored.startsWith(InterjectionText.OPEN) || GoalText.isContinueMessage(stored)
                    || stored.startsWith(GoalText.EVAL_OPEN)) {
                continue;
            }
            texts.add(plainUserText(stored));
        }
        return texts;
    }

    /**
     * 历史里存的是「注入后的有效文本」，存档里存的是用户原话：两边都过一遍同样的剥离再比，
     * 才不会因为 {@code <skill_instruction>} 前缀或贴图引用块把本来能配对的一条判成对不上。
     */
    private static String plainUserText(String text) {
        return stripFileReferences(stripSkillInstruction(InterjectionText.unwrap(safe(text)))).strip();
    }

    /**
     * 历史里的用户轮数（供头部提示，比原始事件数直观）。
     *
     * <p><b>插话不算一轮</b>：它是回合<b>进行中</b>补的一条 user 消息，属于当时那一轮，
     * 不是新起的一轮。算进去的话「已恢复 N 轮对话」会比用户记得的多出几轮。
     *
     * <p><b>goal 合成消息同样不算</b>（Task 13）：自动轮（{@code [goal 继续 N/M]}）与评估结论
     * 标记（{@code [goal 评估]}）都是程序合成、不是用户说话——一个跑满 25 轮的 goal 会让
     * 「已恢复 N 轮」凭空多出 25+ 条。
     */
    static long userTurns(List<Message> messages) {
        if (messages == null) {
            return 0;
        }
        return messages.stream()
                .filter(m -> m.getMessageType() == org.springframework.ai.chat.messages.MessageType.USER)
                .filter(m -> !safe(m.getText()).startsWith(InterjectionText.OPEN))
                .filter(m -> !GoalText.isContinueMessage(safe(m.getText())))
                .filter(m -> !safe(m.getText()).startsWith(GoalText.EVAL_OPEN))
                .count();
    }

    /**
     * 历史里是否有 goal 痕迹（任一 USER 消息是自动轮或评估结论标记）——恢复方
     * {@code ConversationState.replayHistory} 据此提示「上次会话有未完成 goal，已失效」：
     * goal 只活在进程内存态（spec §1「退出即失」），历史里有痕迹即说明它没跑完就没了。
     */
    static boolean hasGoalTraces(List<Message> messages) {
        if (messages == null) {
            return false;
        }
        for (Message m : messages) {
            if (m.getMessageType() != org.springframework.ai.chat.messages.MessageType.USER) continue;
            String t = safe(m.getText());
            if (GoalText.isContinueMessage(t) || t.startsWith(GoalText.EVAL_OPEN)) return true;
        }
        return false;
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    // 实现已搬至 agent.session.UserTextStripper（单一出处）：agent 侧的会话摘要也要做同样的剥离，
    // 而依赖方向是 ui → agent，搬过去后两边共用。此处保留包级签名委托，toReplayLines 与既有测试零改动。
    static String stripSkillInstruction(String userText) { return UserTextStripper.stripSkillInstruction(userText); }

    static String stripFileReferences(String text) { return UserTextStripper.stripFileReferences(text); }

    private static String stripCr(String s) {
        return s.endsWith("\r") ? s.substring(0, s.length() - 1) : s;
    }

    /** 与 {@code ConversationState.summarize} 等价的紧凑单行（折叠空白、按显示宽度截断）。 */
    private static String summarize(String toolInput) {
        if (toolInput == null) {
            return "";
        }
        String oneLine = toolInput.replaceAll("\\s+", " ").trim();
        if (oneLine.length() > 200) {
            oneLine = oneLine.substring(0, 200);
        }
        if (TextWidth.of(oneLine) <= 80) {
            return oneLine;
        }
        return TextWidth.substringByWidth(oneLine, 79) + "…";
    }
}
