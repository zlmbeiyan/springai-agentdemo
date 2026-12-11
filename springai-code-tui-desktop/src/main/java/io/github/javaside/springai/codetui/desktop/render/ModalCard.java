package io.github.javaside.springai.codetui.desktop.render;

import io.github.javaside.springai.codetui.agent.seam.AskRequest;
import io.github.javaside.springai.codetui.agent.seam.OptionSpec;
import io.github.javaside.springai.codetui.agent.seam.PermissionRequest;
import io.github.javaside.springai.codetui.agent.seam.PlanRequest;
import io.github.javaside.springai.codetui.agent.seam.QuestionSpec;

import java.util.List;

/**
 * 把审批 / 提问 / 计划请求渲染成<b>对话流内的卡片</b>（取代原来的模态弹窗）。
 *
 * <p><b>为什么内联</b>：弹窗会盖住上下文——用户要判断「这条 Bash 该不该放行」，
 * 得先看清模型在做什么；弹窗还会脱离对话历史，事后完全看不到自己批过什么。
 * 卡片留在 {@code #log} 里，答复后收成一行结论，天然成为记录的一部分。
 *
 * <p><b>纯函数</b>：不碰 JavaFX、不碰 WebEngine，只产出 HTML 字符串，因此可单测；
 * 按钮行为交给 {@code conversation.html} 的脚本 + {@link ModalActionCodec}。
 *
 * <p><b>按钮集合按 {@code suggested} 决定</b>：引擎给不出建议规则时（内置危险检查、
 * 命令语义无法确定），「本会话不再问 / 永久允许」写下去也永远不会生效——
 * 这种按钮不是便利，是骗人。没有建议就只给「允许一次」，并把原因写在卡片上。
 */
public final class ModalCard {

    /** 审批卡片。 */
    public static String permission(long id, PermissionRequest request) {
        StringBuilder html = new StringBuilder();
        html.append("<div class=\"modal modal-permission\" data-modal-id=\"").append(id).append("\">");
        html.append("<div class=\"modal-head\">需要审批 · ")
                .append(escape(request.toolName())).append("</div>");

        if (request.taskId() != null && !request.taskId().isBlank()) {
            html.append("<div class=\"modal-sub\">来自子 agent：")
                    .append(escape(request.taskId())).append("</div>");
        }
        if (request.reason() != null && !request.reason().isBlank()) {
            html.append("<div class=\"modal-sub\">").append(escape(request.reason())).append("</div>");
        }
        String target = request.target() == null ? "" : request.target();
        if (!target.isBlank()) {
            html.append("<pre class=\"modal-body\">").append(escape(target)).append("</pre>");
        }
        // 原始入参整块不展示：JSON 的花括号与键名对人没有判断价值，真正要看清的是「这条命令/这个路径」，
        // 也就是上面的 target。摊一份完整 JSON 只会把卡片撑高、把注意力从目标上引开。

        html.append("<div class=\"modal-actions\">");
        button(html, "allow_once", "允许一次", "primary");
        if (request.suggested() != null) {
            button(html, "allow_session", "本会话不再问", "");
            button(html, "allow_always", "永久允许", "");
        } else {
            // 内置危险检查 / 命令语义不可解析：规则写不下去，但「同一目标别再问」可以记住，
            // 否则用户只能对着同一条命令反复点「允许一次」。
            button(html, "allow_session", "本会话不再问（仅此目标）", "");
        }
        button(html, "deny", "拒绝（换个做法）", "danger");
        button(html, "cancel", "取消回合", "ghost");
        html.append("</div>");

        if (request.suggested() != null) {
            // 规则 DSL 往往很长（多段命令就是整串），摊开会把卡片撑成一大块；默认收起，想看再点
            html.append("<details class=\"modal-rule\"><summary>将记住的规则</summary><code>")
                    .append(escape(request.suggested().toDsl())).append("</code></details>");
        } else {
            html.append("<div class=\"modal-hint warn\">这次操作无法写入永久规则"
                    + "（内置安全检查、或命令语义无法确定）。选「本会话不再问」只对"
                    + "<b>完全相同的目标</b>生效，换一条命令仍会再问。</div>");
        }
        return html.append("</div>").toString();
    }

    /** 提问卡片：选项按钮 + 提交；多选组按 checkbox 语义工作。 */
    public static String ask(long id, AskRequest request) {
        StringBuilder html = new StringBuilder();
        html.append("<div class=\"modal modal-ask\" data-modal-id=\"").append(id).append("\">");
        html.append("<div class=\"modal-head\">模型提问</div>");

        List<QuestionSpec> questions = request.questions();
        for (int i = 0; i < questions.size(); i++) {
            QuestionSpec question = questions.get(i);
            html.append("<div class=\"q\" data-q=\"").append(i)
                    .append("\" data-multi=\"").append(question.multiSelect()).append("\">");
            if (question.header() != null && !question.header().isBlank()) {
                html.append("<span class=\"q-chip\">").append(escape(question.header())).append("</span>");
            }
            html.append("<div class=\"q-title\">").append(escape(question.question())).append("</div>");
            List<OptionSpec> options = question.options();
            for (int j = 0; j < options.size(); j++) {
                OptionSpec option = options.get(j);
                boolean preselected = !question.multiSelect() && j == 0;   // 单选默认选第一项，等价于原下拉框
                html.append("<button type=\"button\" class=\"opt")
                        .append(preselected ? " sel" : "")
                        .append("\" data-value=\"").append(escape(option.label())).append("\">")
                        .append(escape(labelOf(option)))
                        .append("</button>");
            }
            html.append("</div>");
        }

        html.append("<div class=\"modal-actions\">");
        button(html, "submit", "提交", "primary");
        button(html, "cancel", "取消", "ghost");
        html.append("</div></div>");
        return html.toString();
    }

    /** 计划审批卡片：计划正文 + 反馈框 + 四个出口。 */
    public static String plan(long id, PlanRequest request) {
        StringBuilder html = new StringBuilder();
        html.append("<div class=\"modal modal-plan\" data-modal-id=\"").append(id).append("\">");
        html.append("<div class=\"modal-head\">计划待确认</div>");
        html.append("<pre class=\"modal-body plan\">").append(escape(request.plan())).append("</pre>");
        html.append("<textarea class=\"modal-feedback\" rows=\"2\" ")
                .append("placeholder=\"选「继续完善」时填写反馈（可留空）\"></textarea>");
        html.append("<div class=\"modal-actions\">");
        button(html, "approve_accept", "批准（自动接受编辑）", "primary");
        button(html, "approve_default", "批准（逐个确认）", "");
        button(html, "keep_planning", "继续完善", "");
        button(html, "cancel", "取消", "ghost");
        html.append("</div></div>");
        return html.toString();
    }

    private static void button(StringBuilder html, String action, String label, String extraClass) {
        html.append("<button type=\"button\" class=\"mbtn")
                .append(extraClass.isEmpty() ? "" : " " + extraClass)
                .append("\" data-action=\"").append(action).append("\">")
                .append(escape(label)).append("</button>");
    }

    private static String labelOf(OptionSpec option) {
        String description = option.description();
        return description == null || description.isBlank()
                ? option.label()
                : option.label() + " — " + description;
    }

    private static String escape(String text) {
        return MarkdownHtmlRenderer.escape(text);
    }

    private ModalCard() {
    }
}
