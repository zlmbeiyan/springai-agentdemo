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

    /**
     * 更新「生成中」区域（每帧覆盖，不是追加）。
     *
     * <p><b>边流边渲染 Markdown</b>：早先直接把累积原文塞进 {@code textContent}，
     * 整段回复期间满屏都是源码（{@code ## 标题}、{@code **粗体**}），收尾定稿那一瞬才“变好看”。
     * 现在每帧渲染一次 HTML——与定稿走同一个 {@link MarkdownHtmlRenderer}，
     * 因此流式阶段的排版与最终排版完全一致。
     */
    public void updateStreaming(String text) {
        if (!pageLoaded) {
            return;
        }
        String html = MarkdownHtmlRenderer.toHtml(text == null ? "" : text, OutputLine.Kind.ASSISTANT);
        execute("updateStreamingHtml(" + JsonStrings.quote(html) + ")");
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
     * 追加一段思考文本（增量）。
     *
     * <p><b>为什么是增量</b>：{@code ConversationState.reasoning} 是回合级单个串，
     * 模型在两次工具调用之间继续思考时它只往后长；而 UI 上应该<b>另起一块</b>
     * （上一块已经随工具调用折叠了）。由调用方算增量、这里只追加，两个职责就分开了。
     *
     * <p>思考块插在 {@code #log} 末尾——此刻本回合还没有正文块，位置天然是「本轮最开始」。
     */
    public void appendReasoning(String delta) {
        if (!pageLoaded || delta == null || delta.isEmpty()) {
            return;
        }
        execute("appendReasoning(" + JsonStrings.quote(delta) + ")");
    }

    /** 回合结束 / 正文或工具开始：思考块标题改「已思考」并自动折叠，内容保留供回看。 */
    public void finishReasoning() {
        if (!pageLoaded) {
            return;
        }
        execute("finishReasoning()");
    }

    /** 追加一张内联卡片（审批 / 提问 / 计划）——HTML 由 {@code ModalCard} 生成。 */
    public void appendModal(String html) {
        if (!pageLoaded || html == null || html.isEmpty()) {
            return;
        }
        emit("appendModal(" + JsonStrings.quote(html) + ")", false);
    }

    /** 把卡片收成结论：按钮区换成一行文案，卡片本身留在历史里。 */
    public void resolveModal(long id, String summary) {
        if (!pageLoaded) {
            return;
        }
        execute("resolveModal(" + id + ", " + JsonStrings.quote(summary == null ? "" : summary) + ")");
    }

    /**
     * 取走卡片上积压的点击动作。
     *
     * <p>返回串的格式见 {@code ModalActionCodec}（一行一个动作）。页面未就绪时返回空串——
     * 那时不可能有点击。
     */
    public String takeModalActions() {
        if (!pageLoaded) {
            return "";
        }
        try {
            Object raw = engine.executeScript(
                    "window.__modalActions.splice(0, window.__modalActions.length).join('\\n')");
            return raw instanceof String text ? text : "";
        } catch (RuntimeException e) {
            // 页面还没跑到脚本末尾（或资源是旧版本）时取不到队列：这一帧没有动作可处理，
            // 绝不能让它把 AnimationTimer 的帧打断——那会让整个界面停止刷新。
            log.warn("读取卡片动作失败（{}）", e.toString());
            return "";
        }
    }

    /**
     * 取走用户气泡追踪按钮的点击（一行一个 turnId，页面未就绪返回空串）。
     *
     * <p>与 {@link #takeModalActions()} 同一纪律：JS 只压队列，Java 每帧拉取；
     * 取数失败只 WARN，绝不打断 AnimationTimer。
     */
    public String takeTraceActions() {
        if (!pageLoaded) {
            return "";
        }
        try {
            Object raw = engine.executeScript(
                    "window.__traceActions.splice(0, window.__traceActions.length).join('\\n')");
            return raw instanceof String text ? text : "";
        } catch (RuntimeException e) {
            log.warn("读取追踪按钮动作失败（{}）", e.toString());
            return "";
        }
    }

    /** 高亮当前正在显示追踪的用户气泡；turnId < 0 表示取消高亮（面板关闭）。 */
    public void setActiveTrace(long turnId) {
        if (!pageLoaded) {
            return;
        }
        try {
            engine.executeScript("window.__setActiveTrace(" + (turnId < 0 ? "null" : turnId) + ")");
        } catch (RuntimeException e) {
            log.warn("同步追踪按钮高亮失败（{}）", e.toString());
        }
    }

    /** 用户气泡追踪按钮的数量（冒烟用，-1 表示页面未就绪）。 */
    public int traceButtons() {
        if (!pageLoaded) {
            return -1;
        }
        Object count = engine.executeScript("document.querySelectorAll('.trace-open').length");
        return count instanceof Number number ? number.intValue() : -1;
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

    /**
     * 工具调用行数（冒烟用）：一次调用只占一行（结束事件并入该行，不新开）。
     *
     * <p>连续调用被折进同一个 {@code .tool-group}，所以数的是行（{@code .tool-line}）而不是卡片。
     * 结果标记没并进去时这里会多出一行「运行中」的行、同时 {@link #orphanToolResults()} 多一条，
     * 两个数一起看才判得出「并入」这条链路是否真的走通。
     */
    public int toolCards() {
        if (!pageLoaded) {
            return -1;
        }
        Object count = engine.executeScript("document.querySelectorAll('#log .tool-line').length");
        return count instanceof Number number ? number.intValue() : -1;
    }

    /**
     * 工具行的可见文案（冒烟用）：一行一次调用，形如
     * {@code 读取 a.java 文件 [完成] {完整路径}}，用 {@code / } 连接。
     *
     * <p>只数数量发现不了「文案取空了」：入参字段名猜错时行还在、只是空白，
     * 所以冒烟要连文案一起打出来——「JSON 入参 → 一行人话」这条链路没有别的验证手段。
     * 花括号里是折叠进 {@code title} 的详细信息（完整路径 / 完整命令），
     * 一并打出来才能证明「行内只给文件名、详细路径确实还在」。
     */
    public String toolLineTexts() {
        if (!pageLoaded) {
            return "";
        }
        Object raw = engine.executeScript(
                "Array.prototype.map.call(document.querySelectorAll('#log .tool-line'), function (l) {"
                        + " var n = l.querySelector('.tool-line-name');"
                        + " var t = l.querySelector('.tool-line-text');"
                        + " var s = l.querySelector('.tool-line-status');"
                        + " return (n ? n.textContent : '') + ' ' + (t ? t.textContent : '')"
                        + " + ' [' + (s ? s.textContent : '') + ']'"
                        + " + (t && t.title ? ' {' + t.title + '}' : ''); }).join(' / ')");
        return raw instanceof String text ? text : "";
    }

    /**
     * 点开第一行工具调用的详情再收起（冒烟用）：返回详情文本，点不开或收不回则返回空串。
     *
     * <p>点击展开是纯 JS 行为，没有 UI 测试框架可依赖：这里真的派发一次 {@code click}、
     * 读回详情、再点回去，冒烟才能证明「点得开、内容有、收得回」。
     */
    public String toolDetailProbe() {
        if (!pageLoaded) {
            return "";
        }
        Object raw = engine.executeScript(
                "(function () {"
                        + " var line = document.querySelector('#log .tool-line');"
                        + " if (!line) { return ''; }"
                        + " line.click();"
                        + " var open = line.nextElementSibling;"
                        + " var text = open && open.classList.contains('tool-detail')"
                        + "     ? open.textContent.replace(/\\s+/g, ' ').trim() : '';"
                        + " line.click();"
                        + " var next = line.nextElementSibling;"
                        + " var closed = !(next && next.classList.contains('tool-detail'));"
                        + " return text && closed ? text : '';"
                        + "})()");
        return raw instanceof String text ? text : "";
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
