package io.github.javaside.springai.codetui.agent.state.update;

public interface UiChangeSource {
    void setUiChangeListener(UiChangeListener listener);
    long uiVersion();
}
