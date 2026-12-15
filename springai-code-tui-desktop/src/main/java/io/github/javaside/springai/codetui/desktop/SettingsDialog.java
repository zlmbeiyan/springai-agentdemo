package io.github.javaside.springai.codetui.desktop;

import io.github.javaside.springai.codetui.agent.permission.PermissionMode;
import io.github.javaside.springai.codetui.desktop.view.SettingsCatalog;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Control;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import javafx.util.StringConverter;

import java.net.URL;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 设置页：复刻 WorkBuddy 的「左导航 + 右卡片」布局。
 *
 * <p>左侧是搜索框 + 分组导航（设置 / 功能），右侧是当前分类的分组卡片；每行左侧标题与说明、
 * 右侧控件。模型配置从原六个页签迁入纵向卡片，读写语义不变；「通用」里收拢回车发送与权限模式。
 *
 * <p><b>为什么返回整个 {@code Map<String,String>}</b>：设置文件 {@code desktop-settings.env}
 * 同时存 provider 配置与桌面偏好（{@code DESKTOP_*}），一次保存统一落盘。
 *
 * <p><b>为什么 key 仍直接显示明文</b>：这是本机 {@code ~/.codetui/desktop-settings.env}
 * 里的内容，用户自己能 cat 出来；掩码显示反而让「我到底配没配」无从判断。
 *
 * <p><b>清空 provider 项 = 删除该行</b>：保存时只写非空 provider 项，于是该项回落到环境变量。
 * 这与「把变量抹成空串」不同——后者会让 provider 带着空 key 起一个必然 401 的客户端。
 */
public final class SettingsDialog extends Dialog<Map<String, String>> {

    /** provider 变量名 → 输入控件；保存时统一取值。 */
    private final Map<String, Control> fields = new LinkedHashMap<>();
    private final SettingsCatalog catalog = SettingsCatalog.defaults();
    private final Map<String, VBox> pages = new LinkedHashMap<>();

    private final TextField search = new TextField();
    private final VBox navList = new VBox(2);
    private final ScrollPane rightScroll = new ScrollPane();
    private final ToggleButton enterToSend = new ToggleButton();
    private final ComboBox<PermissionMode> permissionMode = new ComboBox<>();

    private String selectedCategoryId = "general";

    public SettingsDialog(Window owner, Map<String, String> current) {
        initOwner(owner);
        setTitle("设置");
        setResizable(true);

        DialogPane pane = getDialogPane();
        URL stylesheet = SettingsDialog.class.getResource("/desktop/app.css");
        if (stylesheet != null) {
            pane.getStylesheets().add(stylesheet.toExternalForm());
        }
        pane.getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        if (pane.lookupButton(ButtonType.OK) instanceof Button ok) {
            ok.setText("保存");
        }
        if (pane.lookupButton(ButtonType.CANCEL) instanceof Button cancel) {
            cancel.setText("取消");
        }

        search.setPromptText("搜索设置项");
        search.getStyleClass().add("settings-search");
        search.textProperty().addListener((obs, oldValue, value) -> refreshNav(value));

        VBox left = new VBox(10, search, navList);
        left.getStyleClass().add("settings-nav");
        left.setPrefWidth(200);
        left.setMinWidth(180);

        pages.put("general", buildGeneralPage(current));
        pages.put("model", buildModelPage(current));

        rightScroll.setFitToWidth(true);
        rightScroll.getStyleClass().add("settings-scroll");
        rightScroll.setContent(pages.get(selectedCategoryId));

        Label pageTitle = new Label("设置");
        pageTitle.getStyleClass().add("settings-page-title");
        Region headerSpacer = new Region();
        HBox.setHgrow(headerSpacer, Priority.ALWAYS);
        Button close = new Button("✕");
        close.getStyleClass().add("settings-close");
        close.setOnAction(event -> close());
        HBox header = new HBox(10, pageTitle, headerSpacer, close);
        header.setAlignment(Pos.CENTER_LEFT);

        BorderPane layout = new BorderPane();
        layout.getStyleClass().add("settings-layout");
        layout.setLeft(left);
        layout.setCenter(rightScroll);
        layout.setTop(header);

        Label hint = new Label("保存后立即生效；provider 配置变化会按新设置重新连接模型，不用重启程序。\n"
                + "Base URL 与模型清单留空则使用内置默认值；清空 provider 项会回落到环境变量。");
        hint.getStyleClass().add("settings-hint");
        hint.setWrapText(true);

        VBox content = new VBox(10, layout, hint);
        content.setPrefWidth(900);
        content.setPrefHeight(620);
        VBox.setVgrow(layout, Priority.ALWAYS);
        pane.setContent(content);

        refreshNav("");
        setResultConverter(button -> button == ButtonType.OK ? collect() : null);
    }

    /** 左侧导航渲染：按查询过滤可见分类；无匹配时右侧给出空态。 */
    private void refreshNav(String query) {
        navList.getChildren().clear();
        List<SettingsCatalog.Category> visible = catalog.matchingCategories(query);
        if (visible.isEmpty()) {
            navList.getChildren().add(hintLabel("无匹配设置"));
            rightScroll.setContent(emptyState(query));
            return;
        }
        if (visible.stream().noneMatch(category -> category.id().equals(selectedCategoryId))) {
            selectedCategoryId = visible.get(0).id();
        }
        String lastGroup = null;
        for (SettingsCatalog.Category category : visible) {
            if (!Objects.equals(lastGroup, category.group())) {
                Label group = new Label(category.group());
                group.getStyleClass().add("settings-group-title");
                navList.getChildren().add(group);
                lastGroup = category.group();
            }
            Button item = new Button(category.title());
            item.getStyleClass().add("settings-nav-item");
            item.setMaxWidth(Double.MAX_VALUE);
            item.setAlignment(Pos.CENTER_LEFT);
            if (category.id().equals(selectedCategoryId)) {
                item.getStyleClass().add("selected");
            }
            item.setOnAction(event -> {
                selectedCategoryId = category.id();
                refreshNav(search.getText());
            });
            navList.getChildren().add(item);
        }
        rightScroll.setContent(pages.get(selectedCategoryId));
    }

    private VBox emptyState(String query) {
        String text = query == null || query.isBlank() ? "没有可显示的设置项" : "未找到与「" + query.strip() + "」相关的设置项";
        Label label = new Label(text);
        label.getStyleClass().add("settings-empty");
        VBox box = new VBox(label);
        box.setAlignment(Pos.CENTER);
        box.setPadding(new Insets(60, 16, 60, 16));
        return box;
    }

    private VBox buildGeneralPage(Map<String, String> current) {
        enterToSend.setSelected(DesktopSettings.enterToSend(current));
        enterToSend.setText(enterToSend.isSelected() ? "开" : "关");
        enterToSend.getStyleClass().add("toggle-switch");
        enterToSend.selectedProperty().addListener((obs, oldValue, value) ->
                enterToSend.setText(Boolean.TRUE.equals(value) ? "开" : "关"));

        permissionMode.getItems().setAll(PermissionMode.DEFAULT, PermissionMode.ACCEPT_EDITS, PermissionMode.PLAN);
        permissionMode.setConverter(new StringConverter<>() {
            @Override
            public String toString(PermissionMode mode) {
                return mode == null ? "" : mode.label();
            }

            @Override
            public PermissionMode fromString(String text) {
                return null;                           // 只读下拉，不需要反向转换
            }
        });
        permissionMode.setValue(DesktopSettings.permissionMode(current));
        permissionMode.getStyleClass().add("settings-combo");

        VBox content = new VBox(12);
        content.getStyleClass().add("settings-page");
        content.getChildren().addAll(
                sectionTitle("常规"),
                card(settingRow("回车发送",
                        "Enter 发送、Shift+Enter 换行；关闭后 Enter 换行、Ctrl+Enter 发送",
                        enterToSend)),
                sectionTitle("权限"),
                card(settingRow("权限模式",
                        "工具调用的默认审批档位（BYPASS 需在对话中运行期显式切换）",
                        permissionMode)));
        return content;
    }

    private VBox buildModelPage(Map<String, String> current) {
        VBox content = new VBox(12);
        content.getStyleClass().add("settings-page");
        content.getChildren().add(sectionTitle("模型"));
        for (DesktopSettings.Provider provider : DesktopSettings.PROVIDERS) {
            PasswordField key = new PasswordField();
            key.setText(current.getOrDefault(provider.keyVar(), ""));
            key.setPromptText("未配置");
            fields.put(provider.keyVar(), key);

            TextField baseUrl = new TextField(current.getOrDefault(provider.baseUrlVar(), ""));
            baseUrl.setPromptText("留空使用官方默认端点");
            fields.put(provider.baseUrlVar(), baseUrl);

            TextField models = new TextField(current.getOrDefault(provider.modelsVar(), ""));
            models.setPromptText("留空即用内置：" + provider.modelsHint());
            fields.put(provider.modelsVar(), models);

            // 每张卡写清「这一页对应哪一家、变量名叫什么」：key 填错页签不会在保存时报错，
            // 只会在第一次对话时被对方端点 401 拒掉（实测把 DeepSeek key 填进通义千问页签即如此）。
            Label note = new Label("这一页只填 " + provider.label() + " 的 key（变量 " + provider.keyVar()
                    + "）。模型清单留空即用该家内置模型，别填别家的模型名——key 与模型名对不上会直接 401。");
            note.setWrapText(true);
            note.getStyleClass().add("settings-hint");

            Label cardTitle = new Label(provider.label());
            cardTitle.getStyleClass().add("settings-card-title");

            VBox card = new VBox(8, cardTitle, note,
                    settingRow("API Key", null, key),
                    settingRow("Base URL", "留空使用官方默认端点", baseUrl),
                    settingRow("模型清单", "留空即用内置：" + provider.modelsHint(), models));
            card.getStyleClass().add("settings-card");
            content.getChildren().add(card);
        }
        return content;
    }

    private static Label sectionTitle(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("settings-section-title");
        return label;
    }

    private static VBox card(Node... children) {
        VBox card = new VBox(children);
        card.getStyleClass().add("settings-card");
        return card;
    }

    private static Label hintLabel(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("settings-hint");
        return label;
    }

    /** 一行设置：左标题+说明，右控件。 */
    private static HBox settingRow(String title, String description, Node control) {
        Label titleLabel = new Label(title);
        titleLabel.getStyleClass().add("settings-row-title");
        VBox text = new VBox(2, titleLabel);
        if (description != null && !description.isBlank()) {
            Label descLabel = new Label(description);
            descLabel.getStyleClass().add("settings-row-desc");
            descLabel.setWrapText(true);
            text.getChildren().add(descLabel);
        }
        text.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(text, Priority.ALWAYS);

        if (control instanceof Region region) {
            if (control instanceof javafx.scene.control.TextInputControl) {
                control.getStyleClass().add("settings-input");
            }
            if (control instanceof javafx.scene.control.TextInputControl || control instanceof ComboBox) {
                region.setPrefWidth(280);
            }
        }

        HBox row = new HBox(12, text, control);
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().add("settings-row");
        return row;
    }

    /** 收集保存值：provider 只写非空项，桌面偏好始终写入。 */
    private Map<String, String> collect() {
        Map<String, String> values = new LinkedHashMap<>();
        fields.forEach((var, control) -> {
            String text = control instanceof PasswordField pf ? pf.getText()
                    : control instanceof TextField tf ? tf.getText()
                    : null;
            if (text != null && !text.isBlank()) {
                values.put(var, text.trim());
            }
        });
        values.put(DesktopSettings.PREF_ENTER_TO_SEND, Boolean.toString(enterToSend.isSelected()));
        PermissionMode mode = permissionMode.getValue() == null
                ? PermissionMode.DEFAULT : permissionMode.getValue();
        values.put(DesktopSettings.PREF_PERMISSION_MODE, mode.name());
        return values;
    }
}
