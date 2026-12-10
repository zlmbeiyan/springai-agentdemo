package io.github.javaside.springai.codetui.desktop;

import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Control;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 「设置 · 模型」对话框：每家 provider 一个页签，填 API Key / Base URL / 模型清单。
 *
 * <p><b>为什么直接显示已有的 key 明文</b>：这是本机 {@code ~/.codetui/desktop-settings.env}
 * 里的内容，用户自己能 cat 出来；掩码显示反而让「我到底配没配」无从判断。
 *
 * <p><b>清空某项 = 删除该行</b>：保存时只写非空项，于是该项回落到环境变量。
 * 这与「把变量抹成空串」不同——后者会让 provider 带着空 key 起一个必然 401 的客户端。
 */
public final class SettingsDialog extends Dialog<Map<String, String>> {

    /** 变量名 → 输入控件；保存时统一取值。 */
    private final Map<String, Control> fields = new LinkedHashMap<>();

    public SettingsDialog(Window owner, Map<String, String> current) {
        initOwner(owner);
        setTitle("设置 · 模型");
        setResizable(true);

        DialogPane pane = getDialogPane();
        pane.getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        if (pane.lookupButton(ButtonType.OK) instanceof Button ok) {
            ok.setText("保存");
        }
        if (pane.lookupButton(ButtonType.CANCEL) instanceof Button cancel) {
            cancel.setText("取消");
        }

        TabPane tabs = new TabPane();
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        for (DesktopSettings.Provider provider : DesktopSettings.PROVIDERS) {
            tabs.getTabs().add(providerTab(provider, current));
        }

        Label hint = new Label("至少配一家即可。保存后立即重新连接，不用重启程序。\n"
                + "Base URL 与模型清单留空则使用内置默认值。");
        hint.getStyleClass().add("settings-hint");
        hint.setWrapText(true);

        VBox content = new VBox(10, tabs, hint);
        content.setPrefWidth(560);
        VBox.setVgrow(tabs, Priority.ALWAYS);
        pane.setContent(content);

        setResultConverter(button -> button == ButtonType.OK ? collect() : null);
    }

    private Tab providerTab(DesktopSettings.Provider provider, Map<String, String> current) {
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

        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(10);
        grid.setPadding(new Insets(14));
        ColumnConstraints labelCol = new ColumnConstraints();
        labelCol.setMinWidth(96);
        ColumnConstraints fieldCol = new ColumnConstraints();
        fieldCol.setHgrow(Priority.ALWAYS);
        fieldCol.setFillWidth(true);
        grid.getColumnConstraints().addAll(labelCol, fieldCol);
        grid.addRow(0, new Label("API Key"), key);
        grid.addRow(1, new Label("Base URL"), baseUrl);
        grid.addRow(2, new Label("模型清单"), models);
        GridPane.setHgrow(key, Priority.ALWAYS);
        GridPane.setHgrow(baseUrl, Priority.ALWAYS);
        GridPane.setHgrow(models, Priority.ALWAYS);

        // 页签顶部写清「这一页对应哪一家、变量名叫什么」：key 填错页签不会在保存时报错，
        // 只会在第一次对话时被对方端点 401 拒掉（实测把 DeepSeek key 填进通义千问页签即如此）。
        Label note = new Label("这一页只填 " + provider.label() + " 的 key（变量 " + provider.keyVar() + "）。\n"
                + "模型清单留空即用该家内置模型，别填别家的模型名——key 与模型名对不上会直接 401。");
        note.setWrapText(true);
        note.getStyleClass().add("settings-hint");

        VBox box = new VBox(8, note, grid);
        Tab tab = new Tab(provider.label(), box);
        tab.setClosable(false);
        return tab;
    }

    /** 只收集非空值：清空一项 = 不写这一行 = 回落到环境变量。 */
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
        return values;
    }
}
