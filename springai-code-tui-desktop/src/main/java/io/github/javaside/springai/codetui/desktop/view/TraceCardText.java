package io.github.javaside.springai.codetui.desktop.view;

/**
 * 追踪卡片的折叠预览：长内容默认收起，点击卡片再展开全文。
 *
 * <p>追踪现在会记模型请求/回复/工具内容（原文上限 32K），全量铺在时间线上会把面板撑到没法翻。
 * 所以卡片先只显示前 {@value #PREVIEW_LINES} 行、前 {@value #PREVIEW_CHARS} 字，超出就补
 * {@code …} 并提示可点击；是否「被裁过」由 {@link Preview#clipped()} 告诉面板——只有被裁过的
 * 卡片才需要「点击展开」。
 *
 * <p>纯字符串逻辑，刻意不碰 JavaFX：面板只负责把结果塞进 Label 与切换状态。
 */
public final class TraceCardText {

    /** 折叠时最多显示的行数。 */
    public static final int PREVIEW_LINES = 4;

    /** 折叠时最多显示的字数（单行超长时兜底）。 */
    public static final int PREVIEW_CHARS = 200;

    /**
     * @param text    折叠后要显示的文字（已补 {@code …}）
     * @param clipped 原文是否被裁剪（true 表示卡片需要「点击展开详情」）
     */
    public record Preview(String text, boolean clipped) {
    }

    public static Preview preview(String raw) {
        return preview(raw, PREVIEW_CHARS, PREVIEW_LINES);
    }

    static Preview preview(String raw, int maxChars, int maxLines) {
        if (raw == null) {
            return new Preview("", false);
        }
        String text = raw.strip();
        if (text.isEmpty()) {
            return new Preview("", false);
        }
        boolean clipped = false;
        if (maxLines > 0) {
            int newlines = 0;
            for (int i = 0; i < text.length(); i++) {
                if (text.charAt(i) == '\n' && ++newlines == maxLines) {
                    text = text.substring(0, i);
                    clipped = true;
                    break;
                }
            }
        }
        if (maxChars > 0 && text.length() > maxChars) {
            int cut = maxChars;
            if (Character.isHighSurrogate(text.charAt(cut - 1))) {
                cut--;          // 不让 emoji 被劈成半个代理
            }
            text = text.substring(0, cut);
            clipped = true;
        }
        if (clipped) {
            text = text.stripTrailing() + "…";
        }
        return new Preview(text, clipped);
    }

    private TraceCardText() {
    }
}
