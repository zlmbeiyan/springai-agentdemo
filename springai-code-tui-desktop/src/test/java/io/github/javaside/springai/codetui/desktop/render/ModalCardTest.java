package io.github.javaside.springai.codetui.desktop.render;

import io.github.javaside.springai.codetui.agent.permission.PermissionBehavior;
import io.github.javaside.springai.codetui.agent.permission.PermissionRule;
import io.github.javaside.springai.codetui.agent.permission.RuleScope;
import io.github.javaside.springai.codetui.agent.seam.AskRequest;
import io.github.javaside.springai.codetui.agent.seam.OptionSpec;
import io.github.javaside.springai.codetui.agent.seam.PermissionRequest;
import io.github.javaside.springai.codetui.agent.seam.PlanRequest;
import io.github.javaside.springai.codetui.agent.seam.QuestionSpec;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 内联卡片：<b>按钮集合必须与「能不能记住」一致</b>。
 *
 * <p>这是「选了本会话 / 永久却不生效」的直接修复点：引擎给不出建议规则时，
 * 那两个按钮点下去也写不进任何规则（{@code PermissionCallback.remember} 对 null 直接 return），
 * 所以它们根本不该出现在卡片上。
 */
class ModalCardTest {

    private static PermissionRequest permission(PermissionRule suggested) {
        return new PermissionRequest(1L, null, "Bash", "npm install", "{\"command\":\"npm install\"}",
                "命令不在只读白名单内", suggested, outcome -> { });
    }

    @Test
    @DisplayName("有建议规则：给出「本会话 / 永久」，并把要记住的规则写在卡片上")
    void permissionWithSuggestionOffersRememberOptions() {
        String html = ModalCard.permission(7L, permission(
                new PermissionRule("Bash", "npm install:*", PermissionBehavior.ALLOW, RuleScope.SESSION)));

        assertTrue(html.contains("data-action=\"allow_session\""), "应能记住本会话：" + html);
        assertTrue(html.contains("data-action=\"allow_always\""), "应能永久记住：" + html);
        assertTrue(html.contains("Bash(npm install:*)"), "必须写清将记住什么，否则用户无法预期范围：" + html);
        assertFalse(html.contains("记不住规则"), "有建议规则时不该出现「记不住」提示");
    }

    @Test
    @DisplayName("没有建议规则（内置危险检查 / 命令不可解析）：仍可「本会话不再问（仅此目标）」，但不给永久")
    void permissionWithoutSuggestionOffersSessionOnly() {
        String html = ModalCard.permission(8L, permission(null));

        assertTrue(html.contains("data-action=\"allow_session\""),
                "同一目标反复点「允许一次」才是真的烦，会话内记住它不越过 deny/危险检查：" + html);
        assertTrue(html.contains("本会话不再问（仅此目标）"), "必须说清作用域只到这条目标：" + html);
        assertFalse(html.contains("data-action=\"allow_always\""), "永久规则写不下去，不能给：" + html);
        assertTrue(html.contains("data-action=\"allow_once\""), "允许一次始终可用：" + html);
        assertTrue(html.contains("无法写入永久规则"), "要解释为什么没有「永久允许」：" + html);
    }

    @Test
    @DisplayName("审批卡片不含原始入参：JSON 花括号与键名对人没有意义")
    void rawInputIsNotRendered() {
        String html = ModalCard.permission(10L, permission(null));

        assertFalse(html.contains("modal-raw"), "原始入参整块移除，折叠区也不要：" + html);
        assertFalse(html.contains("查看原始入参"), html);
        assertFalse(html.contains("{\"command\""), "JSON 串不该出现在卡片里：" + html);
        // 目标（命令正文）仍是唯一可见的「要执行什么」
        assertTrue(html.contains("<pre class=\"modal-body\">npm install</pre>"), "目标正文照旧：" + html);
    }

    @Test
    @DisplayName("卡片正文一律转义——模型给的命令 / 原因不可信")
    void permissionEscapesModelSuppliedText() {
        PermissionRequest request = new PermissionRequest(1L, null, "Bash",
                "echo <script>alert(1)</script>", null, "原因 <b>粗体</b>", null, outcome -> { });

        String html = ModalCard.permission(9L, request);

        assertFalse(html.contains("<script>"), "命令必须转义：" + html);
        assertFalse(html.contains("<b>粗体</b>"), "原因必须转义：" + html);
        assertTrue(html.contains("&lt;script&gt;"));
    }

    @Test
    @DisplayName("提问卡片：单选预选第一项，多选不预选；选项文字带说明且被转义")
    void askCardRendersOptions() {
        AskRequest request = new AskRequest(1L, List.of(
                new QuestionSpec("选哪个 <方案>？", "方式",
                        List.of(new OptionSpec("A", "快"), new OptionSpec("B", "稳")), false),
                new QuestionSpec("还要哪些？", "附加",
                        List.of(new OptionSpec("X", ""), new OptionSpec("Y", "")), true)),
                new io.github.javaside.springai.codetui.agent.seam.AskResponder() {
                    @Override public void answer(java.util.Map<String, String> answers) { }
                    @Override public void cancel() { }
                });

        String html = ModalCard.ask(11L, request);

        assertTrue(html.contains("选哪个 &lt;方案&gt;？"), "题面要转义：" + html);
        assertTrue(html.contains("A — 快"), "选项要带说明：" + html);
        assertTrue(html.contains("data-multi=\"false\""), "单选组：" + html);
        assertTrue(html.contains("data-multi=\"true\""), "多选组：" + html);
        assertEquals(1, countOf(html, "opt sel"), "只有单选组的第一项预选：" + html);
        assertTrue(html.contains("data-action=\"submit\""), "要有提交：" + html);
    }

    @Test
    @DisplayName("计划卡片：四个出口齐全，计划正文转义")
    void planCardRendersAllOutcomes() {
        String html = ModalCard.plan(12L, new PlanRequest(1L, "# 计划 <b>粗</b>", (outcome, text) -> { }));

        assertTrue(html.contains("data-action=\"approve_accept\""));
        assertTrue(html.contains("data-action=\"approve_default\""));
        assertTrue(html.contains("data-action=\"keep_planning\""));
        assertTrue(html.contains("data-action=\"cancel\""));
        assertTrue(html.contains("&lt;b&gt;粗"), "计划正文要转义：" + html);
        assertTrue(html.contains("modal-feedback"), "「继续完善」需要反馈框：" + html);
    }

    @Test
    @DisplayName("动作串解码：中文 / 竖线 / 换行都能原样回来，坏行不影响其它动作")
    void decodesActions() {
        String raw = "3|submit|0%3DA%7CB%0A%E4%B8%AD%E6%96%87\n"
                + "坏行\n"
                + "4|cancel|";

        List<ModalActionCodec.Action> actions = ModalActionCodec.decode(raw);

        assertEquals(2, actions.size(), "坏行应被跳过：" + actions);
        assertEquals(3L, actions.get(0).id());
        assertEquals("submit", actions.get(0).action());
        assertEquals("0=A|B\n中文", actions.get(0).payload(), "载荷必须原样还原");
        assertEquals("", actions.get(1).payload(), "无载荷给空串，不给 null");
    }

    @Test
    @DisplayName("提问答案按题号解析，答案里有 & / = 也不影响")
    void parsesAnswersByIndex() {
        // 值由 JS 单独 encodeURIComponent：中文、空格、& 都变成 %xx，结构分隔符只剩 & 与 =
        Map<Integer, String> answers = ModalActionCodec.answers(
                "0=A%2CB&2=%E4%B8%AD%E6%96%87%20%26%20%E7%AC%A6%E5%8F%B7");

        assertEquals("A,B", answers.get(0));
        assertEquals("中文 & 符号", answers.get(2), "只按第一个 = 切分");
        assertFalse(answers.containsKey(1), "没答的题不出现在表里");
    }

    private static int countOf(String text, String needle) {
        int count = 0;
        int from = 0;
        while ((from = text.indexOf(needle, from)) >= 0) {
            count++;
            from += needle.length();
        }
        return count;
    }
}
