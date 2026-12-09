package io.github.javaside.springai.codetui.desktop.view;

import io.github.javaside.springai.codetui.desktop.render.JsonStrings;
import io.github.javaside.springai.codetui.desktop.render.MarkdownHtmlRenderer;
import io.github.javaside.springai.codetui.ui.ConversationState.OutputLine;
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
 * <p><b>加载窗口</b>：{@code engine.load} 是异步的，页面就绪前到达的行先压进
 * {@code pending}，{@code SUCCEEDED} 时统一补投；否则启动瞬间的头几条消息会静默丢失。
 */
public final class ConversationView {

    private static final Logger log = LoggerFactory.getLogger(ConversationView.class);
    private static final String PAGE = "/desktop/conversation.html";

    private final WebView webView = new WebView();
    private final WebEngine engine = webView.getEngine();
    private final List<String> pending = new ArrayList<>();
    private boolean pageLoaded;

    public ConversationView() {
        engine.setJavaScriptEnabled(true);
        URL url = ConversationView.class.getResource(PAGE);
        if (url == null) {
            log.error("对话区资源缺失：{}（打包时 resources 未带上？）", PAGE);
            engine.loadContent("<html><body style='background:#1e1e1e;color:#f48771;font-family:sans-serif'>"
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
        String html = MarkdownHtmlRenderer.toHtml(line);
        if (html.isEmpty()) {
            return;
        }
        if (!pageLoaded) {
            pending.add(html);
            return;
        }
        execute("appendEvent(" + JsonStrings.quote(html) + ")");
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
        if (!pageLoaded) {
            return;
        }
        execute("finishStreaming()");
    }

    /** 换会话/清屏。 */
    public void clear() {
        pending.clear();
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

    private void flushPending() {
        for (String html : pending) {
            execute("appendEvent(" + JsonStrings.quote(html) + ")");
        }
        pending.clear();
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
