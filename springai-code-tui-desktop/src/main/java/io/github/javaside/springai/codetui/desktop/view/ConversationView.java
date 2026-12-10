package io.github.javaside.springai.codetui.desktop.view;

import io.github.javaside.springai.codetui.desktop.render.JsonStrings;
import io.github.javaside.springai.codetui.desktop.render.MarkdownHtmlRenderer;
import io.github.javaside.springai.codetui.agent.state.ConversationState.OutputLine;
import javafx.concurrent.Worker;
import javafx.scene.Node;
import javafx.scene.web.WebEngine;
import javafx.scene.web.WebView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * 对话区：一个 {@link WebView}，事件以 HTML 片段增量追加。
 *
 * <p><b>线程契约</b>：所有方法必须在 JavaFX Application Thread 调用（由控制器的
 * {@code AnimationTimer} 帧驱动）。Agent 事件先经 {@code DesktopUiListener} 累积脏位，
 * 不直接进这里——WebView 的 DOM 操作代价高，逐 token 调用会卡死界面。
 *
 * <p><b>连续的助手文本要合成一段再渲染</b>：{@code ConversationState} 按物理行发
 * {@code ASSISTANT}（TUI 的 scrollback 需要它），而表格与围栏代码块跨行。逐行渲染的实测结果
 * 是表格退化成带竖线的段落、围栏行变成空代码块。拼接语义见 {@link AssistantBlocks}。
 *
 * <p><b>加载窗口</b>：{@code engine.load} 是异步的，页面就绪前到达的行先压进
 * {@code pending}，{@code SUCCEEDED} 时统一补投；否则启动瞬间的头几条消息会静默丢失。
 */
public final class ConversationView {

    private static final Logger log = LoggerFactory.getLogger(ConversationView.class);
    private static final String PAGE = "/desktop/conversation.html";

    private final WebView webView = new WebView();
    private final WebEngine engine = webView.getEngine();
    /** 页面就绪前暂存的 JS 调用（不是 HTML）：助手块会被重画，存脚本才保得住「最后一份」。 */
    private final List<String> pending = new ArrayList<>();
    /** pending 里最后一条是否为可替换的助手块脚本（见 {@link #emit}）。 */
    private boolean pendingReplaceable;
    private final AssistantBlocks assistant = new AssistantBlocks();
    private boolean pageLoaded;

    public ConversationView() {
        engine.setJavaScriptEnabled(true);
        URL url = ConversationView.class.getResource(PAGE);
        if (url == null) {
            log.error("对话区资源缺失：{}（打包时 resources 未带上？）", PAGE);
            // 兜底页也走浅色：与 app.css / conversation.html 的配色保持一致，
            // 否则恰好在「资源丢了」这种最需要看清文字的时候反而是一块深底。
            engine.loadContent("<html><body style='background:#ffffff;color:#cf222e;font-family:sans-serif'>"
                    + "对话区资源缺失：" + PAGE + "</body></html>");
        } else {
            engine.load(url.toExternalForm());
        }
        engine.getLoadWorker().stateProperty().addListener((obs, oldState, state) -> {
            if (state == Worker.State.SUCCEEDED) {
                pageLoaded = true;
                flushPending();
            }
        });
    }

    /** 供容器布局使用。 */
    public Node node() {
        return webView;
    }

    /** 追加一条已完成的输出行。 */
    public void append(OutputLine line) {
        if (line == null) {
            return;
        }
        if (line.kind() == OutputLine.Kind.ASSISTANT) {
            appendAssistant(line.text() == null ? "" : line.text());
            return;
        }
        assistant.close();
        String html = MarkdownHtmlRenderer.toHtml(line);
        if (html.isEmpty()) {
            return;
        }
        emit("appendEvent(" + JsonStrings.quote(html) + ")", false);
    }

    /**
     * 追加一帧取出的全部输出行。
     *
     * <p>连续助手行在一批里只重渲染一次：整段回复通常是同一次 drain 到齐的，
     * 逐行重画会让 WebView 白做 k 次整段解析与 DOM 重建。
     */
    public void appendAll(List<OutputLine> lines) {
        if (lines == null || lines.isEmpty()) {
            return;
        }
        List<String> run = new ArrayList<>();
        for (OutputLine line : lines) {
            if (line != null && line.kind() == OutputLine.Kind.ASSISTANT) {
                run.add(line.text() == null ? "" : line.text());
                continue;
            }
            flushAssistantRun(run);
            append(line);
        }
        flushAssistantRun(run);
    }

    /** 更新「生成中」区域（每帧覆盖，不是追加）。 */
    public void updateStreaming(String text) {
        if (!pageLoaded) {
            return;
        }
        execute("updateStreaming(" + JsonStrings.quote(text) + ")");
    }

    /** 回合结束：清空生成中区域（最终内容已由 ASSISTANT 行追加）。 */
    public void finishStreaming() {
        // 回合已结束：下一回合的第一段助手文本必须另起一块，不能替换上一回合的 DOM
        assistant.close();
        if (!pageLoaded) {
            return;
        }
        execute("finishStreaming()");
    }

    /**
     * 更新「思考过程」块（传累计全文，每帧覆盖，不是追加）。
     *
     * <p>传全文而不是增量：WebView 侧只做一次 DOM 赋值，省掉增量拼接的状态；思考文本量级远小于
     * 正文，覆盖写的代价可以接受。
     */
    public void updateReasoning(String text) {
        if (!pageLoaded) {
            return;
        }
        execute("updateReasoning(" + JsonStrings.quote(text) + ")");
    }

    /** 回合结束：思考块标题从「思考中」改为「已思考」，内容保留供回看。 */
    public void finishReasoning() {
        if (!pageLoaded) {
            return;
        }
        execute("finishReasoning()");
    }

    /** 换会话/清屏。 */
    public void clear() {
        pending.clear();
        pendingReplaceable = false;
        assistant.close();
        if (!pageLoaded) {
            return;
        }
        execute("clearAll()");
    }

    /**
     * 已渲染的顶层块数量（冒烟用）。
     *
     * <p>返回 -1 表示页面尚未就绪；否则是 {@code #log} 的直接子元素数。
     * 只用于验证「HTML 真的进了 DOM」，正常交互不读它。
     */
    public int renderedBlocks() {
        if (!pageLoaded) {
            return -1;
        }
        Object count = engine.executeScript("document.getElementById('log').children.length");
        return count instanceof Number number ? number.intValue() : -1;
    }

    /**
     * 代码块复制按钮的数量（冒烟用）。
     *
     * <p>返回 -1 表示页面尚未就绪。JS 里选择器写错不会抛异常、只会「按钮不出现」，
     * 光断言「页面能开、块数对」是发现不了的。
     */
    public int actionButtons() {
        if (!pageLoaded) {
            return -1;
        }
        Object count = engine.executeScript("document.querySelectorAll('.code-copy').length");
        return count instanceof Number number ? number.intValue() : -1;
    }

    /**
     * 表格数量（冒烟用）。
     *
     * <p>钉住「连续助手行合成一段再解析」：事件流按物理行发，逐行解析时表格会退化成
     * 一行行带竖线的段落，这里就会是 0。
     */
    public int renderedTables() {
        if (!pageLoaded) {
            return -1;
        }
        Object count = engine.executeScript("document.querySelectorAll('#log table').length");
        return count instanceof Number number ? number.intValue() : -1;
    }

    /** 有内容的代码块数量（冒烟用）：围栏行被单独解析时留下的是空的 {@code <pre>}。 */
    public int filledCodeBlocks() {
        if (!pageLoaded) {
            return -1;
        }
        Object count = engine.executeScript(
                "Array.prototype.filter.call(document.querySelectorAll('#log pre.code code'),"
                        + " function (c) { return c.textContent.trim().length > 0; }).length");
        return count instanceof Number number ? number.intValue() : -1;
    }

    /** 工具卡片数量（冒烟用）：一次调用应只有一张卡（结束事件并入，不新开）。 */
    public int toolCards() {
        if (!pageLoaded) {
            return -1;
        }
        Object count = engine.executeScript("document.querySelectorAll('#log .tool').length");
        return count instanceof Number number ? number.intValue() : -1;
    }

    /** 未被并入卡片的结果标记数量（冒烟用）：正常路径应恒为 0。 */
    public int orphanToolResults() {
        if (!pageLoaded) {
            return -1;
        }
        Object count = engine.executeScript("document.querySelectorAll('#log .tool-result').length");
        return count instanceof Number number ? number.intValue() : -1;
    }

    /** 收一行助手文本：拼进当前段落并按整段重渲染。 */
    private void appendAssistant(String text) {
        boolean extend = assistant.accept(text);
        String html = MarkdownHtmlRenderer.toHtml(assistant.text(), OutputLine.Kind.ASSISTANT);
        emit("appendAssistant(" + JsonStrings.quote(html) + ", " + extend + ")", true);
    }

    private void flushAssistantRun(List<String> run) {
        if (run.isEmpty()) {
            return;
        }
        boolean extend = false;
        for (String text : run) {
            extend = assistant.accept(text);
        }
        String html = MarkdownHtmlRenderer.toHtml(assistant.text(), OutputLine.Kind.ASSISTANT);
        emit("appendAssistant(" + JsonStrings.quote(html) + ", " + extend + ")", true);
        run.clear();
    }

    /**
     * 投递一条 JS 调用；页面未就绪时排队。
     *
     * <p>{@code replaceable} 标记「这条会整体重画上一块助手文本」：排队时直接替换上一条同类,
     * 否则一段长回复会在 pending 里留下 N 份越来越长的 HTML（只在启动瞬间走这条路，但代价是平方级）。
     */
    private void emit(String script, boolean replaceable) {
        if (!pageLoaded) {
            if (replaceable && pendingReplaceable) {
                pending.set(pending.size() - 1, script);
                return;
            }
            pending.add(script);
            pendingReplaceable = replaceable;
            return;
        }
        execute(script);
    }

    private void flushPending() {
        for (String script : pending) {
            execute(script);
        }
        pending.clear();
        pendingReplaceable = false;
    }

    /**
     * JS 执行失败只记日志：渲染异常绝不能把 {@code AnimationTimer} 帧打断，
     * 否则一次 DOM 错误会让整个界面停止刷新。
     */
    private void execute(String script) {
        try {
            engine.executeScript(script);
        } catch (RuntimeException e) {
            log.warn("对话区脚本执行失败（{}）", e.toString());
        }
    }
}
