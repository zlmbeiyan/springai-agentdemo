package io.github.javaside.springai.codetui.desktop.view;

import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.function.Consumer;

/**
 * 能力面板：输入框下方的浮层，支持搜索、上下选中、Enter 执行、Esc 关闭。
 *
 * <p>过滤/选中/禁用判定全部委托给 {@link CommandPaletteModel}，这里只做 JavaFX 渲染与事件转发，
 * 因此核心行为由无 toolkit 的单测覆盖；本类只承担「把回调接到控件上」的薄职责。
 */
public final class CommandPalette extends VBox {

    private final CommandCatalog catalog;
    private final CommandPaletteModel model;
    private final TextField search = new TextField();
    private final ListView<CommandCatalog.Spec> list = new ListView<>();
    private final ObservableList<CommandCatalog.Spec> items = FXCollections.observableArrayList();
    private final Label empty = new Label("没有匹配的能力");

    private Consumer<CommandCatalog.Spec> onExecute;
    private Runnable onClose;

    public CommandPalette(CommandCatalog catalog) {
        this.catalog = catalog;
        this.model = new CommandPaletteModel(catalog);

        getStyleClass().add("command-palette");
        setSpacing(6);
        setMaxWidth(Double.MAX_VALUE);
        setManaged(false);
        setVisible(false);

        search.setPromptText("搜索能力…（↑↓ 选择，Enter 执行，Esc 关闭）");
        search.getStyleClass().add("command-palette-search");
        search.textProperty().addListener((obs, old, value) -> {
            model.setQuery(value);
            search.setPromptText("搜索能力…（↑↓ 选择，Enter 执行，Esc 关闭）");
            refresh();
        });
        search.addEventFilter(KeyEvent.KEY_PRESSED, this::handleKey);

        list.setItems(items);
        list.setFocusTraversable(false);
        list.setPlaceholder(empty);
        list.getStyleClass().add("command-palette-list");
        list.setCellFactory(view -> new ListCell<>() {
            @Override
            protected void updateItem(CommandCatalog.Spec spec, boolean isEmpty) {
                super.updateItem(spec, isEmpty);
                if (isEmpty || spec == null) {
                    setText(null);
                    setOpacity(1.0);
                    return;
                }
                setText(spec.title() + "  —  " + spec.description());
                setOpacity(catalog.enabled(spec, model.isBusy(), model.isAssembled()) ? 1.0 : 0.45);
            }
        });
        list.setOnMouseClicked(event -> {
            int index = list.getSelectionModel().getSelectedIndex();
            if (index < 0 || index >= model.results().size()) {
                return;
            }
            // 鼠标选中不改搜索框查询：直接把模型选中项对齐到点击行。
            alignModelTo(index);
            executeSelected();
        });

        Region spacer = new Region();
        spacer.setPrefHeight(1);
        spacer.setMaxHeight(1);
        getChildren().addAll(search, list, spacer);
        setAlignment(Pos.TOP_LEFT);
    }

    public void setOnExecute(Consumer<CommandCatalog.Spec> onExecute) {
        this.onExecute = onExecute;
    }

    public void setOnClose(Runnable onClose) {
        this.onClose = onClose;
    }

    /** 打开面板；调用方负责布局定位与把焦点交给 {@link #focusSearch()}。 */
    public void open() {
        model.setQuery("");
        search.setText("");
        search.setPromptText("搜索能力…（↑↓ 选择，Enter 执行，Esc 关闭）");
        refresh();
        setManaged(true);
        setVisible(true);
    }

    public void close() {
        setManaged(false);
        setVisible(false);
        if (onClose != null) {
            onClose.run();
        }
    }

    public boolean isOpen() {
        return isVisible();
    }

    public void focusSearch() {
        search.requestFocus();
    }

    public void setBusy(boolean busy) {
        model.setBusy(busy);
        refresh();
    }

    public void setAssembled(boolean assembled) {
        model.setAssembled(assembled);
        refresh();
    }

    private void handleKey(KeyEvent event) {
        switch (event.getCode()) {
            case DOWN -> {
                event.consume();
                model.moveDown();
                syncSelection();
            }
            case UP -> {
                event.consume();
                model.moveUp();
                syncSelection();
            }
            case ENTER -> {
                event.consume();
                executeSelected();
            }
            case ESCAPE -> {
                event.consume();
                close();
            }
            default -> {
            }
        }
    }

    private void refresh() {
        items.setAll(model.results());
        syncSelection();
        // 列表内容变了，已缓存的 cell 不会自动重算 opacity：强制重绘可见行。
        list.refresh();
    }

    private void syncSelection() {
        int index = model.selectedIndex();
        if (index < 0) {
            list.getSelectionModel().clearSelection();
        } else {
            list.getSelectionModel().select(index);
            list.scrollTo(index);
        }
    }

    /** 鼠标点击时把模型选中项对齐到点击行：查询不变，仅移动选择游标。 */
    private void alignModelTo(int index) {
        model.select(index);
        syncSelection();
    }

    private void executeSelected() {
        if (!model.canExecuteSelected()) {
            // 半透明命令点不动时给个明确说法，别让用户在静默里猜。选中/查询变了再清掉提示。
            String reason = model.disabledReason();
            if (reason != null) {
                search.setPromptText("当前不可执行：" + reason + "（Esc 关闭）");
            }
            return;
        }
        search.setPromptText("搜索能力…（↑↓ 选择，Enter 执行，Esc 关闭）");
        CommandCatalog.Spec spec = model.selected();
        close();
        if (onExecute != null && spec != null) {
            onExecute.accept(spec);
        }
    }
}
