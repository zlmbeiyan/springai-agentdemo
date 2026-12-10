package io.github.javaside.springai.codetui.agent.state;

/**
 * 摘要行的显示宽度口径——<b>近似的</b> East Asian Width，不是 UAX #11 全表。
 *
 * <p><b>为什么不用 TamboUI 的 {@code TerminalWidth}</b>：那是终端排版库的实现，agent 域为了
 * 「把一行摘要压到 N 列」去依赖终端 UI 库并不合算——2026-12-11 之前 {@code ui} 包迟迟无法内化，
 * 一部分原因就是这类横向依赖。代价是口径只能近似：CJK/全角/emoji 记 2，组合标记记 0，其余记 1。
 *
 * <p><b>已知偏差</b>：ZWJ 序列（如 👨‍👩‍👧）按各部件累加会算成 6，真实终端只占 2。摘要是提示文本，
 * 少几个字符无伤大雅；真要按显示宽度精确折行，那是 UI 的活（它才知道字体与容器宽度），
 * 不该由状态层猜。
 */
final class TextWidth {

    private TextWidth() {}

    /** 显示宽度：null 与空串都是 0（调用方不必先判空）。 */
    static int of(CharSequence s) {
        if (s == null) return 0;
        int width = 0;
        for (int i = 0; i < s.length(); ) {
            int cp = Character.codePointAt(s, i);
            width += widthOf(cp);
            i += Character.charCount(cp);
        }
        return width;
    }

    /**
     * 按显示宽度截断：装不下第 N 个字符就停在它前面。<b>按 code point 推进</b>，
     * 不会切出孤立的高位代理（那会渲染成乱码）；预算小于首字符宽度时返回空串。
     */
    static String substringByWidth(CharSequence s, int maxWidth) {
        if (s == null || maxWidth <= 0) return "";
        int width = 0;
        int i = 0;
        while (i < s.length()) {
            int cp = Character.codePointAt(s, i);
            int cpWidth = widthOf(cp);
            if (width + cpWidth > maxWidth) break;
            width += cpWidth;
            i += Character.charCount(cp);
        }
        return s.subSequence(0, i).toString();
    }

    private static int widthOf(int cp) {
        // 零宽：ZWJ、变体选择符（VS15/VS16）、keycap 组合符——它们与前一个字符合成一个字形
        if (cp == 0x200D || cp == 0xFE0E || cp == 0xFE0F || cp == 0x20E3) return 0;
        int type = Character.getType(cp);
        if (type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK) return 0;
        return isWide(cp) ? 2 : 1;
    }

    private static boolean isWide(int cp) {
        return (cp >= 0x1100 && cp <= 0x115F)      // Hangul Jamo 初声
                || (cp >= 0x2E80 && cp <= 0xA4CF)  // CJK 部首 → 彝文（含 U+3000 全角空格）
                || (cp >= 0xAC00 && cp <= 0xD7A3)  // Hangul 音节
                || (cp >= 0xF900 && cp <= 0xFAFF)  // CJK 兼容表意
                || (cp >= 0xFE30 && cp <= 0xFE6F)  // CJK 兼容形式与竖排标点
                || (cp >= 0xFF00 && cp <= 0xFF60)  // 全角 ASCII
                || (cp >= 0xFFE0 && cp <= 0xFFE6)  // 全角符号
                || (cp >= 0x1F300 && cp <= 0x1F64F) // emoji 主区
                || (cp >= 0x1F900 && cp <= 0x1F9FF) // emoji 补充区
                || (cp >= 0x20000 && cp <= 0x3FFFD); // CJK 扩展 B 及以后
    }
}
