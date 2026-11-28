package com.termux.app;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 一轮里的文件改动累加器：把 write/edit 工具调用的 `+/-` 行数按文件汇总，
 * 轮次结束时交给 {@link ChatItem#changes(List)} 渲染成 DSH 的 ChangedFiles 卡片。
 *
 * <p>路径统一成工作区相对路径（DSH 卡片里显示的就是相对路径）：内核传来的 path
 * 可能是绝对路径，也可能本来就是相对的。同一文件被写多次时行数累加——内核不提供
 * 整轮基线 diff，拿不到真正的净改动，这里只做近似。
 */
final class KiluxFileChanges {

    private final Map<String, ChatItem.FileChange> files = new LinkedHashMap<>();

    /**
     * 记一次成功落盘的 write/edit。
     *
     * @param rawPath 工具参数里的路径（绝对或相对）
     * @param added   新增行数
     * @param deleted 删除行数
     * @param workspace 当前工作区根目录；为空时原样显示
     */
    void record(String rawPath, int added, int deleted, String workspace) {
        String path = displayPath(rawPath, workspace);
        if (path.isEmpty()) return;
        ChatItem.FileChange file = files.get(path);
        if (file == null) {
            files.put(path, new ChatItem.FileChange(path, added, deleted));
        } else {
            file.added += added;
            file.deleted += deleted;
        }
    }

    boolean isEmpty() {
        return files.isEmpty();
    }

    void clear() {
        files.clear();
    }

    /** 汇总成改动卡；没有记录时返回 null。 */
    ChatItem toItem() {
        if (files.isEmpty()) return null;
        ChatItem item = ChatItem.changes(new ArrayList<>(files.values()));
        files.clear();
        return item;
    }

    /** 绝对路径换成工作区相对路径；工作区外的路径原样保留。 */
    static String displayPath(String rawPath, String workspace) {
        String path = rawPath == null ? "" : rawPath.trim();
        if (path.isEmpty()) return "";
        String root = workspace == null ? "" : workspace.trim();
        while (root.endsWith("/")) root = root.substring(0, root.length() - 1);
        if (root.isEmpty()) return path;
        if (path.equals(root)) return "";
        if (path.startsWith(root + "/")) return path.substring(root.length() + 1);
        return path;
    }

    /** 卡片标题用：路径最后一段。 */
    static String basename(String path) {
        if (path == null) return "";
        int slash = path.lastIndexOf('/');
        return slash >= 0 && slash + 1 < path.length() ? path.substring(slash + 1) : path;
    }
}
