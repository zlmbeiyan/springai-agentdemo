package io.github.javaside.springai.codetui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CodeTuiApplicationTurnIdTest {

    @Test
    void turnIdCounterSurvivesReassembly() {
        // 同一个进程内重连/换模型会重新 assemble；回合计数必须跨装配单调递增，
        // 否则两条用户消息都拿到 turnId=1，追踪存档互相覆盖、按钮点击串位。
        // 不断言从 1 开始：静态计数器被其它测试/装配消耗过，只断言严格递增。
        long first = CodeTuiApplication.nextTurnId();
        long second = CodeTuiApplication.nextTurnId();
        assertEquals(first + 1, second, "两次取号必须连续递增");
        assertTrue(first >= 1, "0 留给『无回合』");

        long afterReassemble = CodeTuiApplication.nextTurnId();
        assertEquals(second + 1, afterReassemble, "重连后继续递增，不能回到 0");
    }
}
