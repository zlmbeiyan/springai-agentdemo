package io.github.javaside.springai.codetui.desktop.render;

/**
 * 生成 JS 字符串字面量。
 *
 * <p>为什么不用 Jackson：这里只需要「一个字符串 → 一个 JS 字面量」这一种转换，
 * 而且必须保证 {@code \} 先于 {@code "} 转义（顺序反了会把 {@code \\"} 变成转义引号，
 * 整条脚本语法错误）。十几行手写比引一层序列化器更容易验证边界。
 */
public final class JsonStrings {

    private JsonStrings() {
    }

    public static String quote(String value) {
        if (value == null) {
            return "\"\"";
        }
        StringBuilder sb = new StringBuilder(value.length() + 16).append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);          // 中文/emoji 原样保留，JS 源文件是 UTF-8
                    }
                }
            }
        }
        return sb.append('"').toString();
    }
}
