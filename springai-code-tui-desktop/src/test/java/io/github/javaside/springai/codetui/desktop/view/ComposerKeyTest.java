package io.github.javaside.springai.codetui.desktop.view;

import javafx.scene.input.KeyCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 输入区的「哪个按键等于发送」判定。
 *
 * <p>抽成纯函数是因为 {@code ComposerPane} 本身要 JavaFX 工具包才能实例化，而这条判定
 * 恰恰是最容易改错的地方（开了「回车发送」还能不能换行、关掉之后 Ctrl+Enter 还灵不灵）。
 */
class ComposerKeyTest {

    @Test
    @DisplayName("默认（回车发送开）：Enter 发送")
    void enterSendsWhenOptionOn() {
        assertTrue(ComposerPane.isSendKey(KeyCode.ENTER, false, false, true));
    }

    @Test
    @DisplayName("回车发送开：Shift+Enter 仍是换行")
    void shiftEnterStillInsertsNewline() {
        assertFalse(ComposerPane.isSendKey(KeyCode.ENTER, false, true, true),
                "写多段提示词时 Shift+Enter 必须能换行，否则这个开关等于把换行封死");
    }

    @Test
    @DisplayName("回车发送关：Enter 是换行")
    void enterIsNewlineWhenOptionOff() {
        assertFalse(ComposerPane.isSendKey(KeyCode.ENTER, false, false, false));
    }

    @Test
    @DisplayName("Ctrl+Enter 在两种模式下都发送")
    void ctrlEnterAlwaysSends() {
        assertTrue(ComposerPane.isSendKey(KeyCode.ENTER, true, false, false));
        assertTrue(ComposerPane.isSendKey(KeyCode.ENTER, true, false, true));
    }

    @Test
    @DisplayName("别的键永不发送")
    void otherKeysNeverSend() {
        assertFalse(ComposerPane.isSendKey(KeyCode.A, true, false, true));
        assertFalse(ComposerPane.isSendKey(KeyCode.TAB, false, false, true));
    }

    @Test
    @DisplayName("中文组词中 Enter 用于选字，绝不发送")
    void composingEnterNeverSends() {
        assertFalse(ComposerPane.isSendKey(KeyCode.ENTER, false, false, true, true),
                "拼音组词途中按 Enter 是在候选栏选字，不能把半句话发出去");
        assertFalse(ComposerPane.isSendKey(KeyCode.ENTER, false, false, false, true),
                "即便关掉回车发送，组词中的 Enter 也不该触发任何发送判定");
    }

    @Test
    @DisplayName("组词中 Ctrl+Enter 仍强制发送（明确的用户意图不被吞掉）")
    void composingCtrlEnterStillSends() {
        assertTrue(ComposerPane.isSendKey(KeyCode.ENTER, true, false, true, true));
        assertTrue(ComposerPane.isSendKey(KeyCode.ENTER, true, false, false, true));
    }
}
