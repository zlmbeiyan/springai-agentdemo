package io.github.javaside.springai.codetui.desktop.view;

/**
 * 技能重载与后台任务终止的前置判定/提示文案：从 Controller 抽出做纯函数单测。
 */
public final class BackgroundActions {

    private BackgroundActions() {
    }

    public static String killBlocker(boolean assembled, String taskId) {
        if (!assembled) {
            return "模型尚未装配完成，暂时无法终止后台任务。";
        }
        if (taskId == null || taskId.isBlank()) {
            return "请先输入要终止的任务 id。";
        }
        return null;
    }

    public static String killAccepted(String taskId) {
        return "后台任务 " + taskId + " 已终止。";
    }

    public static String killRejected(String taskId) {
        return "任务 " + taskId + " 不存在或已经结束。";
    }

    public static String skillsReloaded(int count) {
        return "技能目录已重新扫描，共 " + count + " 项。";
    }
}
