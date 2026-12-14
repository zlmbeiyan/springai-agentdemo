package io.github.javaside.springai.codetui.desktop.trace;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TraceIdsTest {

    @Test
    void idsAreStrictlyIncreasing() {
        long a = TraceIds.next();
        long b = TraceIds.next();
        long c = TraceIds.next();
        assertTrue(b > a && c > b, "同进程内连续取号必须严格递增");
    }

    @Test
    void sameMillisecondDoesNotCollide() {
        long base = 1_700_000_000_000L;
        long a = TraceIds.next(base);
        long b = TraceIds.next(base);
        assertNotEquals(a, b, "同一毫秒内的两个回合也不能撞号（否则追踪存档互相覆盖）");
    }

    @Test
    void idAfterRestartIsGreaterThanBefore() {
        // 重启后进程内序号归零，但时间戳基数更大 → 新号必须大于重启前的号。
        long before = TraceIds.next(1_700_000_000_000L);
        long after = TraceIds.next(1_700_000_100_000L);
        assertTrue(after > before, "重启后 traceId 必须大于旧号，否则新回合会覆盖旧存档");
    }

    @Test
    void legacyTurnCounterIdsAreNotTraceIds() {
        assertTrue(TraceIds.isTraceId(TraceIds.next()), "自己生成的号必须被认出来");
        assertFalse(TraceIds.isTraceId(1L), "早期版本按进程内 turnId 命名，1.jsonl 这种号要能认出来");
        assertFalse(TraceIds.isTraceId(9_999_999L), "进程内回合数再大也到不了时间戳量级");
    }
}
