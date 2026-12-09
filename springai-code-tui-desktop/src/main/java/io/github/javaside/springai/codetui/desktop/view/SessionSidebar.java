package io.github.javaside.springai.codetui.desktop.view;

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
    private static final int TITLE_LIMIT = 24;

    private final VBox sessionList = new VBox(2);
    private final List<SessionCatalog.SessionSummary> sessions = new ArrayList<>();

    private Consumer<String> onSelect = id -> { };
    private Runnable onNewSession = () -> { };
    private String selectedId;
    /** 刷新代际：换工作区/连续刷新时，旧线程的迟到回写必须丢弃。 */
    private int epoch;

    public SessionSidebar() {
        getStyleClass().add("sidebar");
        setSpacing(6);

        Label brand = new Label("springai");
        brand.getStyleClass().add("brand");
        Label badge = new Label("CODE TUI");
        badge.getStyleClass().add("brand-badge");
        HBox brandRow = new HBox(6, brand, badge);
        brandRow.setAlignment(Pos.CENTER_LEFT);

        Button newSession = new Button("＋  新会话");
        newSession.getStyleClass().add("new-session");
        newSession.setMaxWidth(Double.MAX_VALUE);
        newSession.setOnAction(event -> onNewSession.run());

        Label section = new Label("工作区");
        section.getStyleClass().add("section-title");

        ScrollPane scroll = new ScrollPane(sessionList);
        scroll.getStyleClass().add("session-scroll");
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        VBox.setVgrow(scroll, Priority.ALWAYS);

        Label avatar = new Label("我");
        avatar.getStyleClass().add("avatar");
        Label user = new Label("本地工作区");
        user.getStyleClass().add("user-chip");
        HBox userRow = new HBox(8, avatar, user);
        userRow.setAlignment(Pos.CENTER_LEFT);
        userRow.setPadding(new Insets(8, 0, 0, 2));

        getChildren().addAll(brandRow, newSession, section, scroll, userRow);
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
     * @param root      工作区根目录（{@code .codetui/sessions} 的父级）
     * @param currentId 当前会话 id（用于高亮）
     */
    public void refresh(Path root, String currentId) {
        this.selectedId = currentId;
        int myEpoch = ++epoch;
        Thread worker = new Thread(() -> {
            Path dir = root.resolve(".codetui").resolve("sessions");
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

    private void rebuild() {
        sessionList.getChildren().clear();
        if (sessions.isEmpty()) {
            Label empty = new Label("还没有会话，发一条消息即创建");
            empty.getStyleClass().add("hint-label");
            empty.setWrapText(true);
            sessionList.getChildren().add(empty);
            return;
        }
        for (SessionCatalog.SessionSummary summary : sessions) {
            String raw = summary.digest() == null || summary.digest().isBlank()
                    ? summary.id()
                    : summary.digest();
            Button item = new Button(truncate(raw));
            item.getStyleClass().add("session-item");
            if (summary.id().equals(selectedId)) {
                item.getStyleClass().add("selected");
            }
            item.setMaxWidth(Double.MAX_VALUE);
            item.setTooltip(new Tooltip(summary.id() + "\n" + raw));
            item.setOnAction(event -> {
                selectedId = summary.id();
                rebuild();
                onSelect.accept(summary.id());
            });
            sessionList.getChildren().add(item);
        }
    }

    private static String truncate(String text) {
        String single = text.replace('\n', ' ').strip();
        return single.length() <= TITLE_LIMIT ? single : single.substring(0, TITLE_LIMIT) + "…";
    }
}
