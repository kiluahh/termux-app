package com.termux.app;

import java.util.ArrayList;
import java.util.List;

/**
 * 对话里的一种行。一个列表承载全部类型，RecyclerView 按 kind 选布局。
 *
 * <p>和 DSH 的转录节点对应：用户气泡、助手正文、工具行、压缩标记、命令结算、错误。
 */
final class ChatItem {

    static final int USER = 0;
    static final int ASSISTANT = 1;
    static final int TOOL = 2;
    static final int NOTE = 3;
    static final int ERROR = 4;
    static final int RUNNING = 5;
    static final int TURN = 6;
    static final int REASONING = 7;
    /** 转录列表顶部的「加载更早」行；它随列表滚动，不悬浮。 */
    static final int LOAD_MORE = 8;
    /** 一轮结束后的「已编辑 N 个文件」卡（DSH 的 ChangedFiles 卡片）。 */
    static final int CHANGES = 9;

    final int kind;
    long time = System.currentTimeMillis();
    String text = "";
    /**
     * 一轮里只有最后一段正文带时间/复制/分支：中间被思考或工具切开的段落不再各带一份按钮。
     * 最后由 {@code rebuildVisible} 按轮分组标出来。
     */
    boolean showActions;
    /** 复制按钮用的整轮正文：这一轮所有正文段按顺序拼接。 */
    String copyText = "";
    /** 这条正文还在流式追加；流式期间不做 markdown 全量重排，也不显示动作行。 */
    boolean streaming;
    /** 文件改动卡的行；其它行型为空。 */
    java.util.List<FileChange> changes;

    // 工具行
    String toolName = "";
    String toolArgs = "";
    /** 工具调用 id：并行调用时用它把结果配回正确的行。 */
    String toolCallId = "";
    String toolOutput = "";
    boolean toolRunning;
    boolean toolExpanded;
    boolean toolError;
    /** bash 的退出码；MiniValue 表示还没拿到结果。 */
    int toolExit = Integer.MIN_VALUE;

    // 压缩标记
    // 轮次头
    int turn;
    /** 会话日志里的行下标；分支（fork）就切在这里。 */
    int node = -1;
    /** 同一轮的工具行共享这个 key，用来跟着过程头一起收起。 */
    int turnKey;
    boolean expanded = true;
    /** 这一轮是被用户停止的（过程头显示「已停止」）。 */
    boolean cancelled;
    long startedAt;
    long endedAt;

    int compactionSeq = -1;
    int shadowedItems;
    int shadowedTokens;

    private ChatItem(int kind) {
        this.kind = kind;
    }

    static ChatItem user(String text) {
        ChatItem item = new ChatItem(USER);
        item.text = text;
        return item;
    }

    static ChatItem assistant(String text) {
        ChatItem item = new ChatItem(ASSISTANT);
        item.text = text;
        return item;
    }

    /** 一段思维链（DSH 的 reasoning 行），默认收成一行「思考」。 */
    static ChatItem reasoning(String text) {
        ChatItem item = new ChatItem(REASONING);
        item.text = text;
        item.expanded = false;
        return item;
    }

    static ChatItem running() {
        return new ChatItem(RUNNING);
    }

    static ChatItem loadMore() {
        return new ChatItem(LOAD_MORE);
    }

    /** 一轮的文件改动卡；默认收起成前 4 行，展开由 {@code expanded} 控制。 */
    static ChatItem changes(java.util.List<FileChange> files) {
        ChatItem item = new ChatItem(CHANGES);
        item.changes = files;
        item.expanded = false;
        return item;
    }

    /** 改动卡里的一行：工作区相对路径 + 新增/删除行数。 */
    static final class FileChange {
        final String path;
        int added;
        int deleted;

        FileChange(String path, int added, int deleted) {
            this.path = path;
            this.added = added;
            this.deleted = deleted;
        }
    }

    /** 一轮的过程头：运行中显示「深度求索中…」，结束显示「已完成 · 用时 N 秒」。 */
    private static int nextTurnKey = 1;

    static ChatItem turnHeader(int turn) {
        ChatItem item = new ChatItem(TURN);
        item.turn = turn;
        item.turnKey = nextTurnKey++;
        item.startedAt = System.currentTimeMillis();
        return item;
    }

    static ChatItem note(String text) {
        ChatItem item = new ChatItem(NOTE);
        item.text = text;
        return item;
    }

    static ChatItem error(String text) {
        ChatItem item = new ChatItem(ERROR);
        item.text = text;
        return item;
    }

    static ChatItem tool(String name, String args) {
        return tool(name, args, "");
    }

    static ChatItem tool(String name, String args, String id) {
        ChatItem item = new ChatItem(TOOL);
        item.toolName = name;
        item.toolArgs = args;
        item.toolCallId = id == null ? "" : id;
        item.toolRunning = true;
        return item;
    }

    static ChatItem compaction(int seq, int items, int tokens) {
        ChatItem item = new ChatItem(NOTE);
        item.compactionSeq = seq;
        item.shadowedItems = items;
        item.shadowedTokens = tokens;        return item;
    }

    /** 工具行的一行标题：`bash · pwd && ls`。 */
    /**
     * 工具行展开后的正文。`skill` 工具的结果是 DSH 的 `<skill_content>` 包装，
     * 对用户没意义：只留技能正文，并在标题行给出资源目录。
     */
    String toolDisplayOutput() {
        String text = toolOutput.trim();
        if (!"skill".equals(toolName)) {
            return text;
        }
        int open = text.indexOf("<skill_instructions>");
        int close = text.lastIndexOf("</skill_instructions>");
        if (open < 0 || close <= open) {
            return text;
        }
        String body = text.substring(open + "<skill_instructions>".length(), close).trim();
        String head = "技能已加载";
        String marker = "Base directory for this skill: ";
        int base = text.indexOf(marker);
        if (base >= 0) {
            int lineEnd = text.indexOf('\n', base);
            String dir = text.substring(base + marker.length(), lineEnd > 0 ? lineEnd : text.length()).trim();
            head = "技能已加载 · 资源目录 " + dir;
        }
        return head + "\n\n" + body;
    }

    /** 工具行的参数摘要（不含工具名）。 */
    String toolSummary() {
        String primary = "";
        try {
            org.json.JSONObject object = new org.json.JSONObject(toolArgs);
            switch (toolName) {
                case "bash":
                    primary = object.optString("command");
                    break;
                case "read":
                case "write":
                case "edit":
                    primary = object.optString("path");
                    break;
                case "web_fetch":
                    primary = object.optString("url");
                    break;
                case "web_search":
                    primary = object.optString("query");
                    break;
                case "glob":
                case "grep":
                    primary = object.optString("pattern");
                    break;
                default:
                    java.util.Iterator<String> keys = object.keys();
                    while (keys.hasNext()) {
                        Object value = object.get(keys.next());
                        if (value instanceof String) {
                            primary = (String) value;
                            break;
                        }
                    }
                    break;
            }
        } catch (Exception ignored) {
            primary = toolArgs;
        }
        primary = primary.replace('\n', ' ').trim();
        if (primary.length() > 80) primary = primary.substring(0, 80) + "…";
        return primary;
    }

    String toolTitle() {
        String primary = toolSummary();
        return primary.isEmpty() ? toolName : toolName + " · " + primary;
    }

    /** write/edit 的路径；其它工具为空。 */
    String toolPath() {
        try {
            return new org.json.JSONObject(toolArgs).optString("path");
        } catch (Exception ignored) {
            return "";
        }
    }

    /** write/edit 的差异行：+1 新增、-1 删除、0 上下文。 */
    java.util.List<String[]> toolDiffLines() {
        java.util.List<String[]> lines = new ArrayList<>();
        try {
            org.json.JSONObject object = new org.json.JSONObject(toolArgs);
            if ("write".equals(toolName)) {
                String content = object.optString("content");
                for (String line : content.split("\n", -1)) {
                    lines.add(new String[]{"1", line});
                }
            } else if ("edit".equals(toolName)) {
                for (String line : object.optString("old_string").split("\n", -1)) {
                    lines.add(new String[]{"-1", line});
                }
                for (String line : object.optString("new_string").split("\n", -1)) {
                    lines.add(new String[]{"1", line});
                }
            }
        } catch (Exception ignored) {
            return lines;
        }
        return lines;
    }

    /** 新增/删除行数；[added, removed]。 */
    int[] toolDiffStat() {
        int added = 0;
        int removed = 0;
        for (String[] line : toolDiffLines()) {
            if ("1".equals(line[0])) added += 1;
            else if ("-1".equals(line[0])) removed += 1;
        }
        return new int[]{added, removed};
    }

    /** 展开后的输入：bash 显示命令本身，文件工具显示路径，其它显示参数 JSON。 */
    String toolDisplayInput() {
        try {
            org.json.JSONObject object = new org.json.JSONObject(toolArgs);
            if ("bash".equals(toolName) && object.has("command")) {
                return object.optString("command");
            }
            if ("read".equals(toolName) && object.has("path")) {
                return object.optString("path");
            }
            if ("web_fetch".equals(toolName) && object.has("url")) {
                return object.optString("url");
            }
            return object.toString(2);
        } catch (Exception ignored) {
            return toolArgs;
        }
    }

    /** 一次会话的完整转录（用于切换会话时重建）。 */
    static final class Transcript {
        final List<ChatItem> items = new ArrayList<>();

        void clear() {
            items.clear();
        }
    }
}
