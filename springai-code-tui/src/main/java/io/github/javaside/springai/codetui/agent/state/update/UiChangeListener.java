package io.github.javaside.springai.codetui.agent.state.update;

@FunctionalInterface
public interface UiChangeListener {
    void onUiChanged(int dirtyBits);

    static UiChangeListener noop() {
        return dirtyBits -> { };
    }
}
