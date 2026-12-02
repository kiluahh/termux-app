package com.termux.app;

import com.termux.shared.termux.TermuxConstants;

import java.util.ArrayList;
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

    /**
     * 按当前的排序方式给工作区排序：最近更新看会话的最新时间，创建时间看加入时间，
     * 按名称按显示段名比。置顶另外处理，不参与这里的排序。
     */
    static List<String> order(List<String> workspaces, int orderBy,
                              java.util.Map<String, Long> activity,
                              java.util.Map<String, Long> created) {
        List<String> out = new ArrayList<>(workspaces);
        if (orderBy == KiluxViewOptionsMenu.ORDER_ALPHA) {
            out.sort((left, right) -> lastSegment(left).compareToIgnoreCase(lastSegment(right)));
            return out;
        }
        // 创建时间按先后排（早的在前），最近更新按新旧排（新的在前）。
        if (orderBy == KiluxViewOptionsMenu.ORDER_CREATED) {
            out.sort((left, right) -> Long.compare(
                created.getOrDefault(left, 0L), created.getOrDefault(right, 0L)));
            return out;
        }
        out.sort((left, right) -> Long.compare(
            activity.getOrDefault(right, 0L), activity.getOrDefault(left, 0L)));
        return out;
    }

    /** 置顶的工作区排在最前，其余保持原来的顺序。 */
    static List<String> pinnedFirst(List<String> workspaces, List<String> pinned) {
        List<String> out = new ArrayList<>();
        for (String workspace : pinned) {
            if (workspaces.contains(workspace) && !out.contains(workspace)) out.add(workspace);
        }
        for (String workspace : workspaces) {
            if (workspace != null && !out.contains(workspace)) out.add(workspace);
        }
        return out;
    }

    /** 侧栏里没有任何会话的工作区：它们各自要补一行分组标题，否则永远看不见。 */
    static List<String> withoutSessions(List<String> workspaces, List<String> sessionWorkspaces) {
        List<String> out = new ArrayList<>();
        for (String workspace : workspaces) {
            if (workspace == null || workspace.isEmpty()) continue;
            if (sessionWorkspaces.contains(workspace)) continue;
            if (out.contains(workspace)) continue;
            out.add(workspace);
        }
        return out;
    }
}
