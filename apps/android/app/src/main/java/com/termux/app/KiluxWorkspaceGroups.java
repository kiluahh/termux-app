package com.termux.app;

import com.termux.shared.termux.TermuxConstants;

import java.util.List;

/**
 * 侧栏工作区分组用的纯函数：路径到分组键 / 标题的换算，以及「还没有会话的新工作区
 * 要不要单独占一行标题」。
 *
 * <p>内核会隐藏没有任何内容的会话（DSH 的 blank），所以「添加工作区」刚选完时服务端
 * 列表里什么都没有；没有这一行标题，侧栏看起来就像什么都没发生。
 */
final class KiluxWorkspaceGroups {

    private KiluxWorkspaceGroups() {
    }

    /** 路径最后一段，DSH「按工作区」的标题。 */
    static String lastSegment(String path) {
        if (path == null || path.isEmpty()) return "workspace";
        int slash = path.lastIndexOf('/');
        String name = slash >= 0 ? path.substring(slash + 1) : path;
        return name.isEmpty() ? "workspace" : name;
    }

    /** 相对 home 的路径（`~` / `~/kilux-workspace`），DSH「按工作区树」的标题。 */
    static String relativePath(String path) {
        if (path == null || path.isEmpty()) return "workspace";
        String home = TermuxConstants.TERMUX_HOME_DIR_PATH;
        if (path.equals(home)) return "~";
        if (path.startsWith(home + "/")) return "~/" + path.substring(home.length() + 1);
        return path;
    }

    /** 当前视图选项下，这个工作区落在哪个分组键上。 */
    static String groupKey(String workspace, int groupBy) {
        if (groupBy == KiluxViewOptionsMenu.GROUP_TREE) return relativePath(workspace);
        if (groupBy == KiluxViewOptionsMenu.GROUP_FLAT) return "";
        return lastSegment(workspace);
    }

    /** 侧栏还没有任何会话落在 {@code pendingWorkspace} 里时，要补一行分组标题。 */
    static boolean needsHeader(List<String> sessionWorkspaces, String pendingWorkspace) {
        if (pendingWorkspace == null || pendingWorkspace.isEmpty()) return false;
        for (String workspace : sessionWorkspaces) {
            if (pendingWorkspace.equals(workspace)) return false;
        }
        return true;
    }
}
