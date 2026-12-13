package io.github.javaside.springai.codetui.desktop;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 思考增量基线的判定（{@code DesktopController.ReasoningBaseline}）。
 *
 * <p>抽成纯状态机是因为 {@code DesktopController} 要整套装配才能跑，而这里最容易出错的一条
 * 恰恰是「回合结束后基线的去处」：核心的 {@code reasoning} 累积串要等下一回合才开始才清零，
 * 基线若在回合结束时清空，下一帧就会把上一轮整段思考当成新思考重放——对话底部多出一个
 * 永远「思考中…」的块（用户实测截图）。
 */
class DesktopControllerReasoningTest {

    @Test
    @DisplayName("首段思考：基线为空时整段都是增量")
    void firstChunkIsWholeText() {
        DesktopController.ReasoningBaseline baseline = new DesktopController.ReasoningBaseline();

        assertEquals("先看看构建", baseline.next("先看看构建"));
    }

    @Test
    @DisplayName("同一段内续写：只追加新来的部分")
    void sameSegmentAppendsDelta() {
        DesktopController.ReasoningBaseline baseline = new DesktopController.ReasoningBaseline();
        baseline.next("先看看");

        assertEquals("构建", baseline.next("先看看构建"));
    }

    @Test
    @DisplayName("回合结束后同一段思考不得重放（旧的「清空基线」正是在这里出错）")
    void noReplayAfterTurnEnds() {
        DesktopController.ReasoningBaseline baseline = new DesktopController.ReasoningBaseline();
        baseline.next("先看看构建");

        // 回合已结束、核心还没清 reasoning：这一帧不该再插一块
        assertEquals("", baseline.next("先看看构建"), "同一段思考重复上屏 = 对话底部多一个「思考中…」");
    }

    @Test
    @DisplayName("新回合：基线对齐到核心的实际值，随后新思考整段是新块")
    void newTurnStartsFreshBlock() {
        DesktopController.ReasoningBaseline baseline = new DesktopController.ReasoningBaseline();
        baseline.next("上一轮的思考");
        baseline.resetTo("");            // 核心 onTurnStarted 已清空

        assertEquals("这一轮的思考", baseline.next("这一轮的思考"));
    }

    @Test
    @DisplayName("新回合首帧仍读到旧累积串时：对齐基线后不重放，也不丢新内容")
    void resetToStaleTextDoesNotReplay() {
        DesktopController.ReasoningBaseline baseline = new DesktopController.ReasoningBaseline();
        baseline.next("上一轮的思考");
        baseline.resetTo("上一轮的思考");   // 读到的是旧串（核心尚未清空）

        assertEquals("", baseline.next("上一轮的思考"), "旧串不能当新思考重放");
        assertEquals("新的一段", baseline.next("新的一段"), "换成新内容后要整段显示");
    }
}
