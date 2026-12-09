package io.github.javaside.springai.codetui.desktop.view;

import io.github.javaside.springai.codetui.agent.llm.ModelPreference;
import io.github.javaside.springai.codetui.agent.llm.ProviderModel;
import io.github.javaside.springai.codetui.agent.llm.ProviderRegistry;
import javafx.scene.control.ComboBox;
import javafx.util.StringConverter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

/**
 * 模型下拉：数据来自 {@link ProviderRegistry#allModels()}（已过滤不可用 provider）。
 *
 * <p>切换时做两件事：{@code registry.select(providerId, modelId)} 精确切换（避免同名模型串号），
 * 再 {@link ModelPreference#write} 落盘，重启后由 {@code restoreLastModel} 恢复。
 *
 * <p>写盘失败只记日志：选模型不该因为磁盘问题被回滚，本次会话仍然按用户选择走。
 */
public final class ModelPicker extends ComboBox<ProviderModel> {

    private static final Logger log = LoggerFactory.getLogger(ModelPicker.class);

    public ModelPicker(ProviderRegistry registry, Path root) {
        getStyleClass().add("model-picker");
        setPrefWidth(190);

        getItems().addAll(registry.allModels());
        setConverter(new StringConverter<>() {
            @Override
            public String toString(ProviderModel model) {
                return model == null ? "" : model.label();
            }

            @Override
            public ProviderModel fromString(String text) {
                return null;                       // 只读下拉，不需要反向转换
            }
        });

        String activeProvider = registry.active().id();
        String activeModel = registry.activeModelId();
        getItems().stream()
                .filter(model -> model.providerId().equals(activeProvider)
                        && model.modelId().equals(activeModel))
                .findFirst()
                .ifPresent(this::setValue);

        valueProperty().addListener((observable, oldValue, selected) -> {
            if (selected == null || selected == oldValue) {
                return;
            }
            registry.select(selected.providerId(), selected.modelId());
            if (!ModelPreference.write(root, selected.providerId(), selected.modelId())) {
                log.warn("模型偏好写盘失败：{}/{}", selected.providerId(), selected.modelId());
            }
        });
    }
}
