/*
 * Copyright TamboUI Contributors
 * SPDX-License-Identifier: MIT
 */
/*
 * ═══════════════════════════════════════════════════════════════════════════
 * 测试工具：终端显示宽度测量。
 *
 * 来源：tamboui-core 0.4.0 的 dev.tamboui.text.CharWidth 整类复制，加上
 * 2026-10-11 DSR 实测得出的 Cf 格式字符宽度修正。原先靠
 * springai-tamboui-inline-patch 以 shadow 类形式在运行期覆盖上游实现；
 * 该模块随 TUI 移除而删除后，只剩「断言某行显示宽度不超过 N 列」这类
 * 测试还在用，故收进测试作用域（不参与打包，也不影响运行期布局）。
 *
 * 相对上游原版的差异（保留原测量口径，勿按「更正确」改回去）：
 * 1. 零宽表收缩：U+200B-200F（ZWSP/ZWNJ/ZWJ/LRM/RLM）、U+2060-2064（不可见
 *    算符）、U+FEFF、U+00AD 从零宽改为 1 列——Terminal.app TTBuffer 对这些
 *    字符逐码点记 1 列（2026-10-11 DSR 探针实测：raw 模式 CSI 6n 读光标列，
 *    Grass profile；ZWNJ 单独 1 列、`》`+ZWNJ=3、软连字符 1 列）。上游判 0 列
 *    会导致终端比预期多画 → 差分游标错位 → 输入框乱 + 行尾重复
 *    （2026-10-11 抖音 ZWNJ 粘贴事故）。组合附标（Mn）与 VS16 实测仍 0 列。
 * 2. of(String) 不含 ZWJ 跳宽分支：Terminal.app 不做 ZWJ 字形合并记账
 *    （`👨ZWJ👩` 实测 5 列 = 2+1+2）。旗帜对（RI）2 列口径维持。
 * 3. U+2028-202F、U+2066-206F（定向格式/隔离）未实测，维持上游零宽
 *    （遗留核对项）。
 *
 * 只保留测试用得到的 of(...)；上游的 substringByWidth / truncateWithEllipsis
 * 等渲染侧 API 未搬迁——真需要时从上游拷，别在这里重建。
 * 证据链见 docs/superpowers/specs/2026-10-11-zwnj-format-width-design.md。
 * ═══════════════════════════════════════════════════════════════════════════
 */
package io.github.javaside.springai.codetui.testutil;

import java.util.Arrays;

/**
 * 终端显示宽度测量（测试作用域）。
 * <p>
 * 终端按不同宽度渲染字符：
 * <ul>
 *   <li><b>2 列</b>：CJK 汉字、谚文音节、全角形式、多数 emoji</li>
 *   <li><b>0 列</b>：组合附标、变体选择符</li>
 *   <li><b>1 列</b>：拉丁、西里尔、阿拉伯及多数其他字符</li>
 * </ul>
 * 只看宽度断言用，不做字符级截断。
 */
public final class CharWidth {

    private CharWidth() {
    }

    // BMP（0x0000-0xFFFF）宽度查找表，每项存 0/1/2。
    private static final byte[] BMP_WIDTHS = new byte[0x10000];

    // 补充平面「宽」区间的有序起点
    private static final int[] SUPPLEMENTARY_WIDE_STARTS = {
            0x1F000, // Mahjong Tiles, Domino Tiles
            0x1F0A0, // Playing Cards
            0x1F100, // Enclosed Alphanumeric Supplement
            0x1F1E0, // Regional Indicator Symbols (Flags)
            0x1F200, // Enclosed Ideographic Supplement
            0x1F300, // Miscellaneous Symbols and Pictographs
            0x1F600, // Emoticons
            0x1F680, // Transport and Map Symbols
            0x1F900, // Supplemental Symbols and Pictographs
            0x1FA00, // Chess Symbols
            0x1FA70, // Symbols and Pictographs Extended-A
            0x20000, // CJK Unified Ideographs Extension B-F, CJK Compat Supplement
    };
    private static final int[] SUPPLEMENTARY_WIDE_ENDS = {
            0x1F02F, 0x1F0FF, 0x1F1DF, 0x1F1FF, 0x1F2FF,
            0x1F5FF, 0x1F64F, 0x1F6FF, 0x1F9FF, 0x1FA6F,
            0x1FAFF, 0x2FA1F,
    };

    // 补充平面「零宽」区间的有序起点
    private static final int[] SUPPLEMENTARY_ZERO_STARTS = {
            0x1F3FB, // Emoji Modifier Fitzpatrick Type-1-2 through Type-6 (skin tones)
            0xE0001, // Tags
            0xE0100, // Variation Selectors Supplement (VS17-VS256)
    };
    private static final int[] SUPPLEMENTARY_ZERO_ENDS = {
            0x1F3FF, 0xE007F, 0xE01EF,
    };

    static {
        // 先全部按 1 列
        Arrays.fill(BMP_WIDTHS, (byte) 1);

        // 零宽 BMP 区间。
        // 上游另有 {00AD}、{200B,200F}、{2060,2064}、{FEFF} 四段零宽，
        // 2026-10-11 DSR 实测终端对这些字符逐码点记 1 列，已移出
        // （见文件头差异清单第 1 条）。组合附标与 VS16 实测仍 0 列，保留。
        int[][] zeroWidthRanges = {
                {0x0300, 0x036F},   // Combining Diacritical Marks
                {0x0483, 0x0489},   // Cyrillic combining marks
                {0x0591, 0x05BD},   // Hebrew combining marks
                {0x05BF, 0x05BF},
                {0x05C1, 0x05C2},
                {0x05C4, 0x05C5},
                {0x05C7, 0x05C7},
                {0x0610, 0x061A},   // Arabic combining marks
                {0x064B, 0x065F},
                {0x0670, 0x0670},
                {0x06D6, 0x06DC},
                {0x06DF, 0x06E4},
                {0x06E7, 0x06E8},
                {0x06EA, 0x06ED},
                {0x0711, 0x0711},   // Syriac
                {0x0730, 0x074A},
                {0x0900, 0x0902},   // Devanagari combining marks
                {0x093A, 0x093A},
                {0x093C, 0x093C},
                {0x0941, 0x0948},
                {0x094D, 0x094D},
                {0x0951, 0x0957},
                {0x0962, 0x0963},
                {0x0981, 0x0981},   // Bengali combining marks
                {0x09BC, 0x09BC},
                {0x09C1, 0x09C4},
                {0x09CD, 0x09CD},
                {0x09E2, 0x09E3},
                {0x0A01, 0x0A02},   // Gurmukhi combining marks
                {0x0A3C, 0x0A3C},
                {0x0A41, 0x0A42},
                {0x0A47, 0x0A48},
                {0x0A4B, 0x0A4D},
                {0x0A51, 0x0A51},
                {0x0A70, 0x0A71},
                {0x0A75, 0x0A75},
                {0x0E31, 0x0E31},   // Thai combining marks
                {0x0E34, 0x0E3A},
                {0x0E47, 0x0E4E},
                {0x1AB0, 0x1AFF},   // Combining Diacritical Marks Extended
                {0x1DC0, 0x1DFF},   // Combining Diacritical Marks Supplement
                // {0x200B,0x200F} 已移出零宽表（DSR 实测 1 列，含 ZWJ）
                {0x2028, 0x202F},   // Line/paragraph separators, directional formatting
                // {0x2060,0x2064} 已移出零宽表（DSR 实测 1 列）
                {0x2066, 0x206F},   // Directional isolates and formatting
                {0x20D0, 0x20FF},   // Combining Diacritical Marks for Symbols
                {0xFE00, 0xFE0F},   // Variation Selectors (VS1-VS16)
                {0xFE20, 0xFE2F},   // Combining Half Marks
                // {0xFEFF} 已移出零宽表（DSR 实测 1 列）
        };
        for (int[] range : zeroWidthRanges) {
            for (int cp = range[0]; cp <= range[1]; cp++) {
                BMP_WIDTHS[cp] = 0;
            }
        }

        // 宽（2 列）BMP 区间。
        // U+2000-U+2BFF 只收 East_Asian_Width=W 或 Emoji_Presentation 的码点
        // （终端按 2 列渲染的那些）。
        int[][] wideRanges = {
                {0x231A, 0x231B},   // Watch, Hourglass
                {0x23E9, 0x23EC},   // Fast-forward, Rewind, Fast-up, Fast-down
                {0x23F0, 0x23F0},   // Alarm Clock
                {0x23F3, 0x23F3},   // Hourglass Not Done
                {0x25FD, 0x25FE},   // Medium Small Squares
                {0x2614, 0x2615},   // Umbrella with Rain, Hot Beverage
                {0x2630, 0x2637},   // Trigrams (EAW=W)
                {0x2648, 0x2653},   // Zodiac Signs
                {0x267F, 0x267F},   // Wheelchair Symbol
                {0x268A, 0x268F},   // I Ching Monograms/Digrams (EAW=W)
                {0x2693, 0x2693},   // Anchor
                {0x26A1, 0x26A1},   // High Voltage
                {0x26AA, 0x26AB},   // Medium White/Black Circle
                {0x26BD, 0x26BE},   // Soccer Ball, Baseball
                {0x26C4, 0x26C5},   // Snowman, Sun Behind Cloud
                {0x26CE, 0x26CE},   // Ophiuchus
                {0x26D4, 0x26D4},   // No Entry
                {0x26EA, 0x26EA},   // Church
                {0x26F2, 0x26F3},   // Fountain, Flag in Hole
                {0x26F5, 0x26F5},   // Sailboat
                {0x26FA, 0x26FA},   // Tent
                {0x26FD, 0x26FD},   // Fuel Pump
                {0x2705, 0x2705},   // White Heavy Check Mark
                {0x270A, 0x270B},   // Raised Fist, Raised Hand
                {0x2728, 0x2728},   // Sparkles
                {0x274C, 0x274C},   // Cross Mark
                {0x274E, 0x274E},   // Cross Mark Button
                {0x2753, 0x2755},   // Question/Exclamation Ornaments
                {0x2757, 0x2757},   // Heavy Exclamation Mark
                {0x2795, 0x2797},   // Heavy Plus, Minus, Division
                {0x27B0, 0x27B0},   // Curly Loop
                {0x27BF, 0x27BF},   // Double Curly Loop
                {0x2B05, 0x2B07},   // Arrows with emoji presentation
                {0x2B1B, 0x2B1C},   // Large Black/White Square
                {0x2B50, 0x2B50},   // Star
                {0x2B55, 0x2B55},   // Heavy Large Circle
                {0x2E80, 0x2FDF},   // CJK Radicals Supplement, Kangxi Radicals
                {0x2FF0, 0x303E},   // CJK Symbols and Punctuation
                {0x3041, 0x33FF},   // Hiragana, Katakana, Bopomofo, CJK Compatibility
                {0x3400, 0x4DBF},   // CJK Unified Ideographs Extension A
                {0x4E00, 0x9FFF},   // CJK Unified Ideographs
                {0xA000, 0xA4CF},   // Yi Syllables and Radicals
                {0xAC00, 0xD7AF},   // Hangul Syllables
                {0xF900, 0xFAFF},   // CJK Compatibility Ideographs
                {0xFF01, 0xFF60},   // Fullwidth Forms
                {0xFFE0, 0xFFE6},   // Fullwidth Signs
        };
        for (int[] range : wideRanges) {
            for (int cp = range[0]; cp <= range[1]; cp++) {
                BMP_WIDTHS[cp] = 2;
            }
        }
    }

    /**
     * 返回单个码点的显示宽度（0、1 或 2 列）。
     *
     * @param codePoint Unicode 码点
     * @return 零宽字符返回 0，宽字符返回 2，其余返回 1
     */
    public static int of(int codePoint) {
        if (codePoint < 0x10000) {
            return BMP_WIDTHS[codePoint];
        }

        // 补充平面：先查零宽（肤色修饰符与 emoji 区间重叠）
        if (inRanges(codePoint, SUPPLEMENTARY_ZERO_STARTS, SUPPLEMENTARY_ZERO_ENDS)) {
            return 0;
        }

        if (inRanges(codePoint, SUPPLEMENTARY_WIDE_STARTS, SUPPLEMENTARY_WIDE_ENDS)) {
            return 2;
        }

        return 1;
    }

    /**
     * 返回字符串的显示总宽度。
     * <p>
     * 口径（见文件头差异清单）：ZWJ 序列按码点逐个计宽（2+1+2），不做字形合并；
     * 旗帜对（Regional Indicator 成对）记 2 列；肤色修饰符零宽。
     *
     * @param s 待测字符串
     * @return 终端列数
     */
    public static int of(String s) {
        if (s == null || s.isEmpty()) {
            return 0;
        }
        int width = 0;
        int i = 0;
        while (i < s.length()) {
            int codePoint = s.codePointAt(i);
            int charCount = Character.charCount(codePoint);
            int cpWidth = of(codePoint);

            // Regional Indicator 成对构成旗帜，共 2 列
            if (isRegionalIndicator(codePoint)) {
                int nextIdx = i + charCount;
                if (nextIdx < s.length()) {
                    int next = s.codePointAt(nextIdx);
                    if (isRegionalIndicator(next)) {
                        width += 2;
                        i = nextIdx + Character.charCount(next);
                        continue;
                    }
                }
            }

            width += cpWidth;
            i += charCount;
        }
        return width;
    }

    /**
     * 是否为 Regional Indicator 符号（U+1F1E6-U+1F1FF）；成对出现构成旗帜 emoji。
     */
    private static boolean isRegionalIndicator(int codePoint) {
        return codePoint >= 0x1F1E6 && codePoint <= 0x1F1FF;
    }

    private static boolean inRanges(int codePoint, int[] starts, int[] ends) {
        int idx = Arrays.binarySearch(starts, codePoint);
        if (idx >= 0) {
            // 命中某个区间的起点，必然在区间内
            return true;
        }
        // 插入点 = 第一个大于 codePoint 的元素下标
        int insertionPoint = -(idx + 1);
        // 落在前一个区间内即为命中
        return insertionPoint > 0 && codePoint <= ends[insertionPoint - 1];
    }
}
