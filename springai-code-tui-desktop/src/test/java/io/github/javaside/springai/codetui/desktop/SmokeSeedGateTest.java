package io.github.javaside.springai.codetui.desktop;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 冒烟种子灌入时机（{@link SmokeSeedGate}）。
 *
 * <p>回归背景：种子原先在 {@code assembleAsync} 之后立刻灌，装配是异步的，落定时
 * {@code attach → resetViewForSession → conversation.clear()} 会把种子整体清掉，
 * 新会话又没有历史可回放，结果 smoke 里「渲染块数=1」（只剩「已连接模型」那一条）。
 * 闸门保证种子只在「已请求 且 装配已落定」后才灌，且只灌一次。
 */
class SmokeSeedGateTest {

    @Test
    @DisplayName("只请求、装配未落定：不灌——灌了就会被随后到来的清屏冲掉")
    void requestBeforeSettleDoesNotSeed() {
        List<String> events = new ArrayList<>();
        SmokeSeedGate gate = new SmokeSeedGate(() -> events.add("seed"));

        gate.request();

        assertEquals(List.of(), events,
                "这是回归点：当前实现请求即灌，装配落定时被 clear 冲掉，冒烟只剩 1 块");
        assertFalse(gate.seeded());
    }

    @Test
    @DisplayName("先落定、后请求：请求当刻立刻灌（无 key/装配失败的路径）")
    void requestAfterSettleSeedsImmediately() {
        List<String> events = new ArrayList<>();
        SmokeSeedGate gate = new SmokeSeedGate(() -> events.add("seed"));

        gate.settle();
        gate.request();

        assertEquals(List.of("seed"), events);
        assertTrue(gate.seeded());
    }

    @Test
    @DisplayName("先请求、后落定：落定那一刻才灌（有 key 的正常启动路径）")
    void requestThenSettleSeedsAtSettle() {
        List<String> events = new ArrayList<>();
        SmokeSeedGate gate = new SmokeSeedGate(() -> events.add("seed"));

        gate.request();
        events.add("attach-cleared");           // 模拟 attach 里的清屏先发生
        gate.settle();

        assertEquals(List.of("attach-cleared", "seed"), events,
                "种子必须排在清屏之后，否则玩家看到的还是空对话区");
    }

    @Test
    @DisplayName("重复落定/请求都只灌一次，不重复造种子数据")
    void seedsExactlyOnce() {
        List<String> events = new ArrayList<>();
        SmokeSeedGate gate = new SmokeSeedGate(() -> events.add("seed"));

        gate.request();
        gate.settle();
        gate.settle();
        gate.request();

        assertEquals(List.of("seed"), events);
    }

    @Test
    @DisplayName("只有落定、从未请求：不灌——正常启动没有种子")
    void settleWithoutRequestDoesNotSeed() {
        List<String> events = new ArrayList<>();
        SmokeSeedGate gate = new SmokeSeedGate(() -> events.add("seed"));

        gate.settle();

        assertEquals(List.of(), events);
        assertFalse(gate.seeded(), "普通用户启动绝不能冒出冒烟假数据");
    }

    @Test
    @DisplayName("切会话：reset 后可再灌一次，且新种子排在第二次清屏之后")
    void resetAllowsReseedAfterSessionSwitch() {
        List<String> events = new ArrayList<>();
        SmokeSeedGate gate = new SmokeSeedGate(() -> events.add("seed"));

        gate.request();
        gate.settle();                          // 第一次装配：灌种子
        events.add("switch-cleared");           // 切会话：第二次清屏
        gate.reset();                           // 清掉「已灌」标记，允许重灌
        gate.request();
        gate.settle();                          // 第二次装配落定

        assertEquals(List.of("seed", "switch-cleared", "seed"), events,
                "切会话后必须重灌，否则 --smoke-switch 的场景断言会退化成空对话区");
    }
}
