package io.github.javaside.springai.codetui.desktop.view;

import io.github.javaside.springai.codetui.agent.storage.CodeTuiHome;

import io.github.javaside.springai.codetui.agent.session.SessionCatalog;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 左侧栏：品牌、新建会话、会话列表、底部用户区。
 *
 * <p>会话数据直接复用 TUI 的 {@link SessionCatalog}：{@code scan} 瞬时返回（按 mtime 倒序），
 * 首条用户消息摘要（digest）在后台线程逐条补——上百个会话文件的流式解析不能放在 FX 线程。
 *
 * <p>摘要补填采用「原位替换 + 重建按钮」而不是逐条 append：append 会让列表在
 * 「N 行 → 1 行」之间先缩后长，选中项跟着跳。
 */
public final class SessionSidebar extends VBox {

    private static final Logger log = LoggerFactory.getLogger(SessionSidebar.class);
    private static final int TITLE_LIMIT = 20;

    private final VBox sessionList = new VBox(1);
    private final List<SessionCatalog.SessionSummary> sessions = new ArrayList<>();

    private Consumer<String> onSelect = id -> { };
    private Runnable onNewSession = () -> { };
    private Runnable onSettings = () -> { };
    private String selectedId;
    /** 刷新代际：换工作区/连续刷新时，旧线程的迟到回写必须丢弃。 */
    private int epoch;

    public SessionSidebar() {
        getStyleClass().add("sidebar");
        setSpacing(2);

        Label brand = new Label("Spring AI");
        brand.getStyleClass().add("brand");
        Label badge = new Label("CODE TUI");
        badge.getStyleClass().add("brand-badge");
        HBox brandRow = new HBox(6, brand, badge);
        brandRow.setAlignment(Pos.CENTER_LEFT);
        brandRow.setPadding(new Insets(0, 0, 10, 8));

        Button newSession = new Button("＋  新会话");
        newSession.getStyleClass().add("new-session");
        newSession.setMaxWidth(Double.MAX_VALUE);
        newSession.setOnAction(event -> onNewSession.run());

        Label section = new Label("最近");
        section.getStyleClass().add("section-title");

        ScrollPane scroll = new ScrollPane(sessionList);
        scroll.getStyleClass().add("session-scroll");
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        VBox.setVgrow(scroll, Priority.ALWAYS);

        // 底部用户区与设置入口同一行：左侧身份占满剩余宽度，设置按钮贴右。
        // 侧栏 232px（见 app.css .sidebar），实测放得下「⚙ 设置」文字——留文字标签比纯齿轮
        // 可发现性高得多：新用户未必认得齿轮=设置，tooltip 要悬停才出，不能当唯一线索。
        Label avatar = new Label("我");
        avatar.getStyleClass().add("avatar");
        Label user = new Label("本地工作区");
        user.getStyleClass().add("user-chip");
        HBox identity = new HBox(8, avatar, user);
        identity.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(identity, Priority.ALWAYS);

        Button settings = new Button("⚙  设置");
        settings.getStyleClass().add("settings-entry");
        settings.setTooltip(new Tooltip("设置 · 模型与偏好"));
        settings.setOnAction(event -> onSettings.run());

        HBox footer = new HBox(8, identity, settings);
        footer.getStyleClass().add("sidebar-footer");
        footer.setAlignment(Pos.CENTER_LEFT);

        getChildren().addAll(brandRow, newSession, section, scroll, footer);
    }

    public void setOnSettings(Runnable onSettings) {
        this.onSettings = onSettings == null ? () -> { } : onSettings;
    }

    public void setOnSelect(Consumer<String> onSelect) {
        this.onSelect = onSelect;
    }

    public void setOnNewSession(Runnable onNewSession) {
        this.onNewSession = onNewSession;
    }

    /**
     * 后台扫描会话目录并填充列表。
     *
     * @param root      工作区根目录（只用于算项目分区键，会话本体在用户目录下）
     * @param currentId 当前会话 id（用于高亮）
     */
    public void refresh(Path root, String currentId) {
        this.selectedId = currentId;
        int myEpoch = ++epoch;
        Thread worker = new Thread(() -> {
            // 会话落在 ~/.codetui/sessions/<项目键>/，与 AgentTools 用同一个解析口径
            Path dir = CodeTuiHome.sessions(root);
            List<SessionCatalog.SessionSummary> scanned = SessionCatalog.scan(dir);
            Platform.runLater(() -> {
                if (myEpoch == epoch) {
                    sessions.clear();
                    sessions.addAll(scanned);
                    rebuild();
                }
            });
            for (int i = 0; i < scanned.size(); i++) {
                if (myEpoch != epoch) {
                    return;                       // 已换代，迟到的摘要不再回写
                }
                SessionCatalog.SessionSummary summary = scanned.get(i);
                String digest = SessionCatalog.firstUserDigest(dir.resolve(summary.id() + ".json"));
                if (digest == null || digest.isBlank()) {
                    continue;
                }
                SessionCatalog.SessionSummary filled = new SessionCatalog.SessionSummary(
                        summary.id(), summary.mtimeMillis(), summary.sizeBytes(), digest);
                int index = i;
                Platform.runLater(() -> {
                    if (myEpoch == epoch && index < sessions.size()) {
                        sessions.set(index, filled);
                        rebuild();
                    }
                });
            }
            log.debug("会话列表扫描完成：{} 条", scanned.size());
        }, "desktop-session-digest");
        worker.setDaemon(true);
        worker.start();
    }

    /** 本地新增会话后立刻插到最前，不必等下一轮扫描。 */
    public void prepend(String sessionId, String title) {
        sessions.add(0, new SessionCatalog.SessionSummary(
                sessionId, System.currentTimeMillis(), 0L, title));
        selectedId = sessionId;
        rebuild();
    }

    /** 高亮当前会话。 */
    public void select(String sessionId) {
        this.selectedId = sessionId;
        rebuild();
    }

    /** 会话标题：优先首条用户消息摘要，没有则退回 id；列表里找不到视为新会话。 */
    public String titleOf(String sessionId) {
        if (sessionId == null) {
            return "新会话";
        }
        for (SessionCatalog.SessionSummary summary : sessions) {
            if (summary.id().equals(sessionId)) {
                return summary.digest() == null || summary.digest().isBlank()
                        ? summary.id()
                        : summary.digest();
            }
        }
        return "新会话";
    }

    /**
     * 会话时间的相对表述（列表右侧那列）。
     *
     * <p>超过 30 天退回「M月d日」：几十天前的会话，用户对「37天前」没有体感，反而想不起是哪一次。
     * {@code nowMillis} 显式传入而不是内部取 {@code System.currentTimeMillis()}，是为了能单测。
     */
    static String relativeTime(long nowMillis, long thenMillis) {
        long minutes = Math.max(0L, nowMillis - thenMillis) / 60_000L;
        if (minutes < 1) {
            return "刚刚";
        }
        if (minutes < 60) {
            return minutes + "分钟前";
        }
        long hours = minutes / 60L;
        if (hours < 24) {
            return hours + "小时前";
        }
        long days = hours / 24L;
        if (days == 1) {
            return "昨天";
        }
        if (days < 30) {
            return days + "天前";
        }
        LocalDate date = Instant.ofEpochMilli(thenMillis).atZone(ZoneId.systemDefault()).toLocalDate();
        return date.getMonthValue() + "月" + date.getDayOfMonth() + "日";
    }

    /**
     * 重建列表。
     *
     * <p>行是 {@link HBox}（标题 + 右侧时间）而不是 {@link Button}：Button 装不进
     * 「左边标题自适应、右边时间贴边」这种布局，文字一长按钮宽度就跟着变，右侧时间会左右跳。
     */
    private void rebuild() {
        sessionList.getChildren().clear();
        if (sessions.isEmpty()) {
            Label empty = new Label("还没有会话，发一条消息即创建");
            empty.getStyleClass().add("hint-label");
            empty.setWrapText(true);
            empty.setPadding(new Insets(2, 8, 0, 8));
            sessionList.getChildren().add(empty);
            return;
        }
        long now = System.currentTimeMillis();
        for (SessionCatalog.SessionSummary summary : sessions) {
            String raw = summary.digest() == null || summary.digest().isBlank()
                    ? summary.id()
                    : summary.digest();

            Label title = new Label(truncate(raw));
            title.getStyleClass().add("session-title");
            title.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(title, Priority.ALWAYS);

            Label time = new Label(relativeTime(now, summary.mtimeMillis()));
            time.getStyleClass().add("session-time");

            HBox row = new HBox(8, title, time);
            row.getStyleClass().add("session-item");
            row.setAlignment(Pos.CENTER_LEFT);
            row.setMaxWidth(Double.MAX_VALUE);
            if (summary.id().equals(selectedId)) {
                row.getStyleClass().add("selected");
            }
            Tooltip.install(row, new Tooltip(summary.id() + "\n" + raw));
            row.setOnMouseClicked(event -> {
                selectedId = summary.id();
                rebuild();
                onSelect.accept(summary.id());
            });
            sessionList.getChildren().add(row);
        }
    }

    private static String truncate(String text) {
        String single = text.replace('\n', ' ').strip();
        return single.length() <= TITLE_LIMIT ? single : single.substring(0, TITLE_LIMIT) + "…";
    }
}
