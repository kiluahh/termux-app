package com.termux.app;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.termux.R;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 转录列表。行型与 DSH 的聊天区一一对应，数值取自 DSH 的 CSS：
 *
 * <ul>
 *   <li>用户气泡：radius-xl(20dp)、10×16 内边距、14sp/22dp、specific-bubble 蓝</li>
 *   <li>助手正文：14sp/24dp、label-primary；正文流式增长，只有一轮里最后一段带
 *       时间 + 复制 + 分支（复制的是整轮拼接正文）</li>
 *   <li>文件改动卡：16dp 圆角 + 60dp 表头 + 文件行，超过 4 个文件折成 4 行</li>
 *   <li>工具行：13sp 等宽、label-tertiary；一轮收起来时跟着隐藏</li>
 *   <li>轮次头：13sp tertiary，点一下收起/展开这一轮的工具行</li>
 * </ul>
 */
final class KiluxChatAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    interface Listener {
        void onOpenCompaction(ChatItem item);

        /** 顶部「加载更早」行被点按。 */
        void onLoadEarlier();
    }

    /** 助手气泡上的「分支」：从这条消息切一个新会话。 */
    interface BranchHandler {
        void onBranch(ChatItem item);
    }

    private final Context context;
    private final LayoutInflater inflater;
    private final List<ChatItem> items = new ArrayList<>();
    private final List<ChatItem> visible = new ArrayList<>();
    private final Listener listener;
    /** 初次回放期间只往 items 追加，不逐条通知 RecyclerView。 */
    private boolean batching;
    private List<ChatItem> batchBefore;
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm", Locale.getDefault());
    /** 会话内容字号（px），来自设置页的「字号大小」；DSH 默认 14。 */
    private int fontSize = 14;
    /** 工作步骤展示：compact 隐藏工具行，standard/detailed/verbose 保留。 */
    private String transcriptMode = "detailed";
    /** 顶部「加载更早」行：只作为列表的第一项存在，滚离顶部就看不见。 */
    private final ChatItem historyRow = ChatItem.loadMore();
    private boolean historyHasMore;
    private boolean historyLoading;
    private boolean historyError;

    KiluxChatAdapter(Context context, Listener listener) {
        this.context = context;
        this.inflater = LayoutInflater.from(context);
        this.listener = listener;
        this.fontSize = KiluxPrefs.fontSize(context);
        this.transcriptMode = KiluxPrefs.get(context, KiluxPrefs.TRANSCRIPT, "detailed");
    }

    /** 重新读设置页的字号与展示模式；返回是否有变化。 */
    boolean reloadPreferences() {
        int size = KiluxPrefs.fontSize(context);
        String mode = KiluxPrefs.get(context, KiluxPrefs.TRANSCRIPT, "detailed");
        boolean changed = size != fontSize || !mode.equals(transcriptMode);
        fontSize = size;
        transcriptMode = mode;
        return changed;
    }

    /** 换字号；返回是否真的变了。 */
    boolean setFontSize(int size) {
        if (size == fontSize) return false;
        fontSize = size;
        return true;
    }

    /** 服务端已不在跑却仍显示「运行中…」的工具行，补一条中断说明。 */
    void failRunningTools() {
        boolean changed = false;
        for (ChatItem item : items) {
            if (item.kind != ChatItem.TOOL || !item.toolRunning) continue;
            item.toolRunning = false;
            if (item.toolOutput == null || item.toolOutput.trim().isEmpty()) {
                item.toolOutput = "ERROR: 工具调用未返回结果（轮次已中断）。";
            }
            changed = true;
        }
        if (changed) applyVisible(this::rebuildVisible);
    }

    /** 「下次有新消息时」收起：把已经结束的轮次过程头全部折起来。 */
    /** 程序化收起/展开轮次时同步重建可见列表，否则工具行仍留在 RecyclerView 里。 */
    void setTurnExpanded(ChatItem turn, boolean expanded) {
        if (turn == null || turn.expanded == expanded) return;
        turn.expanded = expanded;
        if (batching) return;
        applyVisible(this::rebuildVisible);
    }

    void collapseTurns() {
        boolean changed = false;
        for (ChatItem item : items) {
            if (item.kind == ChatItem.TURN && item.endedAt > 0 && item.expanded) {
                item.expanded = false;
                changed = true;
            }
        }
        if (changed) applyVisible(this::rebuildVisible);
    }

    void replace(List<ChatItem> next) {
        int old = visible.size();
        items.clear();
        items.addAll(next);
        batching = false;
        rebuildVisible();
        if (old > 0) notifyItemRangeRemoved(0, old);
        if (!visible.isEmpty()) notifyItemRangeInserted(0, visible.size());
    }

    /** 更新顶部历史入口；它属于列表内容，所以会跟着聊天区一起滚走。 */
    void setHistoryState(boolean hasMore, boolean loading, boolean error) {
        boolean was = showHistoryRow();
        historyHasMore = hasMore;
        historyLoading = loading;
        historyError = error;
        boolean now = showHistoryRow();
        if (batching) return;
        rebuildVisible();
        if (now == was) {
            if (now) notifyItemChanged(0);
            return;
        }
        if (now) notifyItemInserted(0);
        else notifyItemRemoved(0);
    }

    private boolean showHistoryRow() {
        return historyHasMore || historyLoading || historyError;
    }

    private String historyLabel() {
        if (historyError) return "加载失败，点按重试";
        if (historyLoading) return "正在加载…";
        return "加载更早";
    }

    /** 打开会话的整段回放先攒起来，最后只做一次 layout。 */
    void beginBatch() {
        batching = true;
        batchBefore = new ArrayList<>(visible);
    }

    void endBatch() {
        if (!batching) return;
        batching = false;
        List<ChatItem> before = batchBefore == null
            ? java.util.Collections.<ChatItem>emptyList() : batchBefore;
        batchBefore = null;
        rebuildVisible();
        DiffUtil.calculateDiff(new KiluxVisibleDiff(before, visible), true)
            .dispatchUpdatesTo(this);
    }

    void add(ChatItem item) {
        items.add(item);
        if (batching) return;
        rebuildVisible();
        int index = visible.indexOf(item);
        if (index >= 0) notifyItemInserted(index);
    }

    /** 把一页更早的完整 turn 插到列表头部；调用方负责保持滚动锚点。 */
    void prependAll(List<ChatItem> older) {
        if (older == null || older.isEmpty()) return;
        int before = visible.size();
        items.addAll(0, older);
        if (batching) return;
        rebuildVisible();
        int added = visible.size() - before;
        // 顶部有「加载更早」行时，历史页插在它后面，入口仍留在列表最前。
        int start = showHistoryRow() ? 1 : 0;
        // Range insert lets LinearLayoutManager keep the existing first visible row
        // anchored; notifyDataSetChanged would jump the reader back to the new head.
        if (added > 0) notifyItemRangeInserted(start, added);
    }

    /** 把新行插到运行指示行之前，让它始终贴着当前轮的最新内容（不做位移，避免闪烁）。 */
    void addBeforeTail(ChatItem item, ChatItem tail) {
        if (item == null) return;
        if (tail == null) {
            add(item);
            return;
        }
        int index = items.indexOf(tail);
        if (index < 0) {
            add(item);
            return;
        }
        items.add(index, item);
        if (batching) return;
        rebuildVisible();
        int position = visibleIndexOf(item);
        if (position >= 0) notifyItemInserted(position);
    }

    /** 把运行指示行挪到列表最后：DSH 的 RunningStatus 永远贴着当前轮的最新内容。 */
    void moveToEnd(ChatItem item) {
        if (item == null) return;
        int index = items.indexOf(item);
        if (index < 0) return;
        int last = items.size() - 1;
        if (index == last) return;
        int from = visibleIndexOf(item);
        items.remove(index);
        items.add(item);
        if (batching) return;
        rebuildVisible();
        int to = visibleIndexOf(item);
        if (from >= 0 && to >= 0) notifyItemMoved(from, to);
    }

    void remove(ChatItem item) {
        int index = items.indexOf(item);
        if (index < 0) return;
        int visibleIndex = visibleIndexOf(item);
        items.remove(index);
        rebuildVisible();
        if (visibleIndex >= 0) notifyItemRemoved(visibleIndex);
    }

    /** 结构变更统一入口：先快照可见行，变更后按 DiffUtil 只通知真正变化的部分。 */
    private void applyVisible(Runnable mutation) {
        List<ChatItem> before = new ArrayList<>(visible);
        mutation.run();
        DiffUtil.calculateDiff(new KiluxVisibleDiff(before, visible), true)
            .dispatchUpdatesTo(this);
    }

    void notifyItemChanged(ChatItem item) {
        if (batching) return;
        rebuildVisible();
        int index = visible.indexOf(item);
        if (index >= 0) notifyItemChanged(index);
    }

    int size() {
        return visible.size();
    }

    ChatItem itemAt(int position) {
        return position >= 0 && position < visible.size() ? visible.get(position) : null;
    }

    int visibleIndexOf(ChatItem item) {
        return item == null ? -1 : visible.indexOf(item);
    }

    /** 同一轮的工具行是否跟着过程头收起。 */
    private void rebuildVisible() {
        visible.clear();
        // 顶部入口是列表的第一行，跟消息一起滚动；没有更早历史时整行消失。
        if (showHistoryRow()) {
            historyRow.text = historyLabel();
            visible.add(historyRow);
        }
        // 先建 turnKey → 过程头映射；否则每个 item 都扫一遍 items 会退化成 O(n²)。
        Map<Integer, ChatItem> headers = new HashMap<>();
        int lastAssistant = -1;
        for (int index = 0; index < items.size(); index += 1) {
            ChatItem item = items.get(index);
            if (item.kind == ChatItem.TURN) headers.put(item.turnKey, item);
            if (item.kind == ChatItem.ASSISTANT) lastAssistant = index;
        }
        // 每轮正文按 TURN 头分组：只有最后一段挂时间/复制/分支，复制内容是整轮拼接。
        List<ChatItem> group = new ArrayList<>();
        for (int index = 0; index <= items.size(); index += 1) {
            ChatItem item = index < items.size() ? items.get(index) : null;
            if (item == null || item.kind == ChatItem.TURN) {
                markAssistantActions(group);
                group.clear();
            }
            if (item != null && item.kind == ChatItem.ASSISTANT) group.add(item);
        }
        // 「收起后显示的回复」：final 时折叠的轮次只保留最后一条助手回复。
        boolean finalOnly = "final".equals(
            KiluxPrefs.get(context, KiluxPrefs.FOLDED, "all"));
        boolean compact = "compact".equals(transcriptMode);
        for (int index = 0; index < items.size(); index += 1) {
            ChatItem item = items.get(index);
            ChatItem header = headers.get(item.turnKey);
            boolean folded = header != null && !header.expanded;
            // 思考与工具调用都属于这一轮的过程：过程头收起时一起折叠，
            // compact 模式只留过程头（DSH 的 turn process）。
            if ((item.kind == ChatItem.TOOL || item.kind == ChatItem.REASONING)
                && (folded || compact)) continue;
            // 只有最后一条助手回复在折叠时仍然可见；中间的过程回复收进过程里。
            if (finalOnly && item.kind == ChatItem.ASSISTANT && folded
                && index != lastAssistant) {
                continue;
            }
            visible.add(item);
        }
    }

    /** 同一轮的正文：先清掉动作行，只给最后一段挂上整轮拼接后的复制正文。 */
    private static void markAssistantActions(List<ChatItem> group) {
        for (ChatItem item : group) {
            item.showActions = false;
            item.copyText = "";
        }
        if (group.isEmpty()) return;
        StringBuilder joined = new StringBuilder();
        for (ChatItem item : group) {
            if (joined.length() > 0) joined.append("\n\n");
            joined.append(item.text);
        }
        ChatItem last = group.get(group.size() - 1);
        // 流式中的最后一段先不挂动作行：复制/分支等这一条落定再出现。
        last.showActions = !last.streaming;
        last.copyText = joined.toString();
    }

    /** 工具行的动作名，照 DSH 的 `tool.title.*`。 */
    private static String toolAction(String name) {
        switch (name) {
            case "bash": return "运行命令";
            case "read": return "读取文件";
            case "write": return "写入文件";
            case "edit": return "编辑文件";
            case "glob":
            case "grep": return "搜索文件";
            case "web_fetch": return "获取网页";
            case "web_search": return "网络搜索";
            case "skill": return "技能";
            case "subagent": return "子智能体";
            case "termux_api": return "设备 API";
            case "schedule_create":
            case "schedule_list":
            case "schedule_delete": return "自动化任务";
            default: return name;
        }
    }

    /** 工具行的前导图标，按 DSH 的工具变体选（bash/read/write/search/web/其它）。 */
    private static int toolIcon(String name) {
        switch (name) {
            case "read":
            case "web_fetch":
                return R.drawable.ic_dsh_browse_outline;
            case "write":
            case "edit":
                return R.drawable.ic_dsh_edit;
            case "glob":
            case "grep":
            case "web_search":
                return R.drawable.ic_dsh_search_outline;
            case "skill":
                return R.drawable.ic_dsh_plugin_pinwheel_outline;
            case "bash":
            case "termux_api":
                return R.drawable.ic_dsh_api_outline;
            case "subagent":
                return R.drawable.ic_dsh_users_outline;
            case "schedule_create":
            case "schedule_list":
            case "schedule_delete":
                return R.drawable.ic_dsh_clock_outline;
            default:
                return R.drawable.ic_dsh_sparkle;
        }
    }

    private static String toolInputLabel(String name) {
        switch (name) {
            case "bash":
                return "命令";
            case "web_fetch":
                return "地址";
            case "web_search":
                return "查询";
            case "read":
                return "路径";
            case "write":
            case "edit":
                return "参数";
            case "glob":
            case "grep":
                return "模式";
            default:
                return "输入";
        }
    }

    /** 读取结果按行编号，接近 DSH 的 ReadBlock。 */
    private static String numbered(String text) {
        // 内核的 read 结果已经带 `1| ` 行号；不要重复编号。
        if (text.matches("(?s)^\\s*\\d+\\|.*")) return text;
        String[] lines = text.split("\n", -1);
        int width = String.valueOf(lines.length).length();
        StringBuilder out = new StringBuilder();
        for (int index = 0; index < lines.length; index += 1) {
            out.append(String.format(java.util.Locale.ROOT, "%" + width + "d  %s",
                index + 1, lines[index]));
            if (index + 1 < lines.length) out.append('\n');
        }
        return out.toString();
    }

    /** `+N -M`，加绿减红。 */
    private CharSequence diffStat(int added, int removed) {
        android.text.SpannableStringBuilder text = new android.text.SpannableStringBuilder();
        int start = text.length();
        text.append("+" + added);
        text.setSpan(new android.text.style.ForegroundColorSpan(
            context.getColor(R.color.kilux_state_green)), start, text.length(),
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (removed > 0) {
            text.append(" ");
            start = text.length();
            text.append("-" + removed);
            text.setSpan(new android.text.style.ForegroundColorSpan(
                context.getColor(R.color.kilux_state_red)), start, text.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return text;
    }

    /** 差异正文：+ 行绿、- 行红、上下文用 secondary。 */
    private CharSequence diffText(java.util.List<String[]> lines) {
        android.text.SpannableStringBuilder text = new android.text.SpannableStringBuilder();
        for (int index = 0; index < lines.size(); index += 1) {
            String[] line = lines.get(index);
            int start = text.length();
            String prefix = "1".equals(line[0]) ? "+ " : "-1".equals(line[0]) ? "- " : "  ";
            text.append(prefix).append(line[1]);
            int color = "1".equals(line[0]) ? R.color.kilux_state_green
                : "-1".equals(line[0]) ? R.color.kilux_state_red : R.color.kilux_secondary;
            text.setSpan(new android.text.style.ForegroundColorSpan(context.getColor(color)),
                start, text.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (index + 1 < lines.size()) text.append('\n');
        }
        return text;
    }

    /** glob/grep/web_fetch 的富卡片：摘要 + 结果正文（grep 按文件分组）。 */
    private void bindRichCard(View root, ChatItem item, String toolName) {
        TextView summary = root.findViewById(R.id.kilux_rich_summary);
        TextView body = root.findViewById(R.id.kilux_rich_body);
        String output = item.toolOutput == null ? "" : item.toolOutput.trim();
        if ("web_search".equals(toolName)) {
            summary.setText("搜索结果");
            body.setText(output);
            body.setTextColor(context.getColor(item.toolError ? R.color.kilux_error : R.color.kilux_secondary));
            return;
        }
        if ("web_fetch".equals(toolName)) {
            summary.setText(item.toolPath().isEmpty() ? "网页内容" : item.toolPath());
            body.setText(output);
            body.setTextColor(context.getColor(item.toolError ? R.color.kilux_error : R.color.kilux_secondary));
            return;
        }
        if ("glob".equals(toolName)) {
            int count = output.isEmpty() ? 0 : output.split("\n", -1).length;
            summary.setText(count + " 个路径");
            body.setText(output);
            body.setTextColor(context.getColor(R.color.kilux_secondary));
            return;
        }
        // grep: path:line: text
        java.util.regex.Pattern pattern = java.util.regex.Pattern.compile("^(.*?):(\\d+): (.*)$");
        java.util.LinkedHashMap<String, java.util.List<String[]>> groups = new java.util.LinkedHashMap<>();
        for (String line : output.split("\n", -1)) {
            java.util.regex.Matcher matcher = pattern.matcher(line);
            if (!matcher.matches()) continue;
            groups.computeIfAbsent(matcher.group(1), ignored -> new java.util.ArrayList<>())
                .add(new String[]{matcher.group(2), matcher.group(3)});
        }
        int matches = 0;
        for (java.util.List<String[]> group : groups.values()) matches += group.size();
        summary.setText(matches + " 处匹配 · " + groups.size() + " 个文件");
        android.text.SpannableStringBuilder text = new android.text.SpannableStringBuilder();
        boolean first = true;
        for (java.util.Map.Entry<String, java.util.List<String[]>> entry : groups.entrySet()) {
            if (!first) text.append("\n");
            first = false;
            int start = text.length();
            text.append(entry.getKey());
            text.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                start, text.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            for (String[] match : entry.getValue()) {
                text.append("\n  ").append(match[0]).append(": ").append(match[1]);
            }
        }
        body.setText(text.length() == 0 ? output : text);
        body.setTextColor(context.getColor(R.color.kilux_secondary));
    }

    @Override
    public int getItemViewType(int position) {
        return visible.get(position).kind;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        switch (viewType) {
            case ChatItem.USER:
                return new Row(inflater.inflate(R.layout.item_chat_user, parent, false));
            case ChatItem.ASSISTANT:
                return new Row(inflater.inflate(R.layout.item_chat_assistant, parent, false));
            case ChatItem.TOOL:
                return new Row(inflater.inflate(R.layout.item_chat_tool, parent, false));
            case ChatItem.REASONING:
                return new Row(inflater.inflate(R.layout.item_chat_reasoning, parent, false));
            case ChatItem.ERROR:
                return new Row(inflater.inflate(R.layout.item_chat_error, parent, false));
            case ChatItem.TURN:
                return new Row(inflater.inflate(R.layout.item_chat_turn, parent, false));
            case ChatItem.CHANGES:
                return new Row(inflater.inflate(R.layout.item_chat_changes, parent, false));
            case ChatItem.RUNNING:
                return new Row(inflater.inflate(R.layout.item_chat_running, parent, false));
            case ChatItem.LOAD_MORE:
                return new Row(inflater.inflate(R.layout.item_chat_history, parent, false));
            case ChatItem.NOTE:
            default:
                return new Row(inflater.inflate(R.layout.item_chat_note, parent, false));
        }
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        ChatItem item = visible.get(position);
        View root = holder.itemView;
        switch (item.kind) {
            case ChatItem.USER: {
                TextView text = root.findViewById(R.id.kilux_text);
                text.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, fontSize);
                KiluxLineSpacing.apply(text);
                text.setText(item.text);
                TextViews.bindTime(root.findViewById(R.id.kilux_time), clock, item.time);
                bindCopy(root.findViewById(R.id.kilux_copy), item.text);
                break;
            }
            case ChatItem.ASSISTANT: {
                LinearLayout blocks = root.findViewById(R.id.kilux_blocks);
                // 流式期间只重画最后一块（新的增量只影响尾部），已完成的段落保持原 View；
                // 否则每个 tick 解析并重建整条消息的 markdown，长回答会明显卡顿。
                bindAssistantBlocks(blocks, item);
                bindSources(root, item);
                // 时间/复制/分支只挂在每轮最后一段正文上；复制的是整轮拼接后的正文。
                View actions = root.findViewById(R.id.kilux_actions);
                actions.setVisibility(item.showActions ? View.VISIBLE : View.GONE);
                if (!item.showActions) break;
                TextViews.bindTime(root.findViewById(R.id.kilux_time), clock, item.time);
                bindCopy(root.findViewById(R.id.kilux_copy), item.copyText);
                View branch = root.findViewById(R.id.kilux_branch);
                branch.setOnClickListener(view -> {
                    if (listener instanceof BranchHandler) {
                        ((BranchHandler) listener).onBranch(item);
                    }
                });
                break;
            }
            case ChatItem.TOOL: {
                TextView name = root.findViewById(R.id.kilux_tool_name);
                TextView title = root.findViewById(R.id.kilux_tool_title);
                View details = root.findViewById(R.id.kilux_tool_details);
                View chevron = root.findViewById(R.id.kilux_tool_chevron);
                TextView input = root.findViewById(R.id.kilux_tool_input);
                TextView output = root.findViewById(R.id.kilux_tool_output);
                String toolName = item.toolName;
                String summary = item.toolSummary();
                // DSH 的工具行标题是动作名，摘要才是命令/路径。
                name.setText(toolAction(toolName));
                title.setText(summary);
                TextView state = root.findViewById(R.id.kilux_tool_state);
                state.setVisibility(item.toolRunning ? View.VISIBLE : View.GONE);
                TextView exit = root.findViewById(R.id.kilux_tool_exit);
                boolean failedExit = "bash".equals(toolName) && !item.toolRunning
                    && item.toolExit != Integer.MIN_VALUE && item.toolExit != 0;
                exit.setVisibility(failedExit ? View.VISIBLE : View.GONE);
                if (failedExit) exit.setText("exit " + item.toolExit);
                TextView diffStat = root.findViewById(R.id.kilux_tool_diffstat);
                boolean diffTool = "write".equals(toolName) || "edit".equals(toolName);
                java.util.List<String[]> diffLines = diffTool ? item.toolDiffLines() : java.util.Collections.emptyList();
                diffStat.setVisibility(diffTool && !diffLines.isEmpty() ? View.VISIBLE : View.GONE);
                if (diffTool && !diffLines.isEmpty()) {
                    int[] stat = item.toolDiffStat();
                    diffStat.setText(diffStat(stat[0], stat[1]));
                }
                ((android.widget.ImageView) root.findViewById(R.id.kilux_tool_icon))
                    .setImageResource(toolIcon(toolName));
                ((TextView) root.findViewById(R.id.kilux_tool_input_label))
                    .setText(toolInputLabel(toolName));
                chevron.setRotation(item.toolExpanded ? 180f : 0f);
                View terminal = root.findViewById(R.id.kilux_tool_terminal);
                View diffCard = root.findViewById(R.id.kilux_tool_diff);
                boolean bash = "bash".equals(toolName);
                boolean searchTool = "glob".equals(toolName) || "grep".equals(toolName);
                boolean webTool = "web_fetch".equals(toolName) || "web_search".equals(toolName);
                boolean rich = searchTool || webTool;
                boolean diffExpanded = item.toolExpanded && diffTool && !diffLines.isEmpty();
                View richCard = root.findViewById(R.id.kilux_tool_rich);
                terminal.setVisibility(item.toolExpanded && bash ? View.VISIBLE : View.GONE);
                diffCard.setVisibility(diffExpanded ? View.VISIBLE : View.GONE);
                richCard.setVisibility(item.toolExpanded && rich && !item.toolRunning ? View.VISIBLE : View.GONE);
                details.setVisibility(item.toolExpanded && !bash && !diffExpanded && !rich
                    ? View.VISIBLE : View.GONE);
                if (item.toolExpanded && rich && !item.toolRunning) {
                    bindRichCard(root, item, toolName);
                }
                if (diffExpanded) {
                    ((TextView) root.findViewById(R.id.kilux_diff_path)).setText(item.toolPath());
                    ((TextView) root.findViewById(R.id.kilux_diff_body)).setText(diffText(diffLines));
                }
                if (item.toolExpanded) {
                    String text = item.toolRunning ? "运行中…"
                        : (item.toolOutput == null || item.toolOutput.trim().isEmpty()
                            ? "ERROR: 工具调用未返回结果（轮次已中断）。" : item.toolDisplayOutput());
                    if (!item.toolRunning && "read".equals(toolName) && !text.startsWith("ERROR:")) {
                        text = numbered(text);
                    }
                    int bodyColor = context.getColor(item.toolError || text.startsWith("ERROR:")
                        ? R.color.kilux_error : R.color.kilux_secondary);
                    if (bash) {
                        ((TextView) root.findViewById(R.id.kilux_terminal_command))
                            .setText(item.toolDisplayInput());
                        TextView terminalOutput = root.findViewById(R.id.kilux_terminal_output);
                        terminalOutput.setText(text);
                        terminalOutput.setTextColor(bodyColor);
                    } else {
                        input.setText(item.toolDisplayInput());
                        output.setText(text);
                        output.setTextColor(bodyColor);
                    }
                }
                root.setOnClickListener(view -> {
                    item.toolExpanded = !item.toolExpanded;
                    notifyItemChanged(item);
                });
                break;
            }
            case ChatItem.CHANGES:
                bindChanges(root, item);
                break;
            case ChatItem.RUNNING: {
                ((TextView) root.findViewById(R.id.kilux_running_text)).setText(item.text);
                break;
            }
            case ChatItem.TURN: {
                // 运行中不显示过程头：DSH 用底部的 RunningStatus 表示「深度求索中」，
                // 过程头「已完成，用时 N 秒」只在轮次结束后出现。
                root.setVisibility(item.endedAt > 0 ? View.VISIBLE : View.GONE);
                if (item.endedAt == 0) break;
                TextView text = root.findViewById(R.id.kilux_turn_text);
                View chevron = root.findViewById(R.id.kilux_turn_chevron);
                chevron.setRotation(item.expanded ? 180f : 0f);
                if (item.cancelled) {
                    text.setText("已停止");
                } else if (item.endedAt > 0) {
                    long seconds = Math.max(1, (item.endedAt - item.startedAt) / 1000);
                    // 时长数字用等宽字体（DSH 的 durationNumber 是 tabular-nums + 等宽）。
                    String prefix = "已完成，用时 ";
                    String number = seconds + "秒";
                    android.text.SpannableString span = new android.text.SpannableString(prefix + number);
                    span.setSpan(new android.text.style.TypefaceSpan("monospace"), prefix.length(),
                        span.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    text.setText(span);
                } else {
                    text.setText("深度求索中…");
                }
                root.setOnClickListener(view -> setTurnExpanded(item, !item.expanded));
                break;
            }
            case ChatItem.REASONING: {
                TextView preview = root.findViewById(R.id.kilux_reasoning_preview);
                TextView body = root.findViewById(R.id.kilux_reasoning_body);
                View chevron = root.findViewById(R.id.kilux_reasoning_chevron);
                preview.setText(item.text.replace('\n', ' ').trim());
                KiluxLineSpacing.apply(body);
                body.setText(item.text);
                // 「完全展开」（verbose）下思考行默认摊开正文；其余模式沿用逐行折叠。
                boolean verbose = "verbose".equals(transcriptMode);
                boolean expanded = verbose || item.expanded;
                body.setVisibility(expanded ? View.VISIBLE : View.GONE);
                chevron.setVisibility(verbose ? View.GONE : View.VISIBLE);
                chevron.setRotation(expanded ? 180f : 0f);
                root.setOnClickListener(verbose ? null : view -> {
                    item.expanded = !item.expanded;
                    notifyItemChanged(item);
                });
                break;
            }
            case ChatItem.ERROR: {
                TextView text = root.findViewById(R.id.kilux_text);
                text.setText(item.text);
                break;
            }
            case ChatItem.LOAD_MORE: {
                ((TextView) root).setText(item.text);
                root.setEnabled(!historyLoading);
                root.setAlpha(historyLoading ? 0.5f : 1f);
                root.setOnClickListener(view -> {
                    if (!historyLoading && listener != null) listener.onLoadEarlier();
                });
                break;
            }
            case ChatItem.NOTE:
            default: {
                TextView title = root.findViewById(R.id.kilux_note_title);
                TextView summary = root.findViewById(R.id.kilux_note_summary);
                View dot = root.findViewById(R.id.kilux_note_dot);
                android.widget.ImageView icon = root.findViewById(R.id.kilux_note_icon);
                String text = item.compactionSeq >= 0
                    ? "上下文已压缩 · 已压缩 " + item.shadowedItems
                        + " 条历史记录（约 " + item.shadowedTokens + " tokens）"
                    : item.text;
                int dotIndex = text.indexOf('·');
                if (dotIndex > 0) {
                    title.setText(text.substring(0, dotIndex).trim());
                    summary.setText(text.substring(dotIndex + 1).trim());
                    dot.setVisibility(View.VISIBLE);
                } else {
                    title.setText(text);
                    summary.setText("");
                    dot.setVisibility(View.GONE);
                }
                // 压缩事件用上下文图标，其余命令用盾牌/齿轮图标。
                icon.setImageResource(item.compactionSeq >= 0
                    ? R.drawable.ic_dsh_circle_outline
                    : R.drawable.ic_perm_workspace_write);
                if (item.compactionSeq >= 0) {
                    root.setOnClickListener(view -> listener.onOpenCompaction(item));
                } else {
                    root.setOnClickListener(null);
                }
                break;
            }
        }
    }

    @Override
    public int getItemCount() {
        return visible.size();
    }

    /**
     * 流式正文的增量渲染：只有最后一块会随 token 变化，前面的块签名不变就复用原 View。
     * 非流式（落定后）仍然整条重排一次，保证 markdown 结构正确。
     */
    private void bindAssistantBlocks(LinearLayout blocks, ChatItem item) {
        // 流式期间尾部可能停在 **bold / `code / [label 中间；先补齐闭合符再排版，
        // 避免原始标记闪一下又变成样式。落定后必须用原文，保证最终渲染一致。
        String source = item.streaming ? KiluxMarkdownTail.repair(item.text) : item.text;
        java.util.List<KiluxMarkdown.Block> list = KiluxMarkdown.blocks(source);
        if (!item.streaming) {
            blocks.removeAllViews();
            blocks.setTag(null);
            for (int index = 0; index < list.size(); index += 1) {
                blocks.addView(blockView(list.get(index), index == 0, index == list.size() - 1));
            }
            return;
        }
        Object[] state = blocks.getTag() instanceof Object[] ? (Object[]) blocks.getTag() : null;
        java.util.List<String> previous = null;
        if (state != null && state.length == 2 && state[0] == item
            && state[1] instanceof java.util.List) {
            //noinspection unchecked
            previous = (java.util.List<String>) state[1];
        }
        java.util.List<String> signatures = new ArrayList<>(list.size());
        for (int index = 0; index < list.size(); index += 1) {
            signatures.add(blockSignature(list.get(index)));
        }
        for (int index = 0; index < list.size(); index += 1) {
            boolean unchanged = previous != null
                && index != list.size() - 1
                && index < previous.size()
                && index < blocks.getChildCount()
                && signatures.get(index).equals(previous.get(index));
            if (unchanged) continue;
            View view = blockView(list.get(index), index == 0, index == list.size() - 1);
            if (index < blocks.getChildCount()) {
                blocks.removeViewAt(index);
                blocks.addView(view, index);
            } else {
                blocks.addView(view);
            }
        }
        while (blocks.getChildCount() > list.size()) {
            blocks.removeViewAt(blocks.getChildCount() - 1);
        }
        blocks.setTag(new Object[]{item, signatures});
    }

    /** 块的渲染签名：内容或排版信息变了就重画这一块。 */
    private static String blockSignature(KiluxMarkdown.Block block) {
        return block.kind + "|" + block.level + "|" + block.ordered + "|" + block.index
            + "|" + block.depth + "|" + block.task + "|" + block.checked
            + "|" + block.quoteDepth + "|" + block.language + "|" + block.open
            + "|" + block.text
            + "|" + (block.rows == null ? "" : block.rows.toString())
            + "|" + java.util.Arrays.toString(block.align);
    }

    /**
     * 文件改动卡：表头是标题 + 整轮 +/- 总数，多文件时列出每个文件的路径与 +/-；
     * 超过 4 个文件默认折成 4 行，并给一行「全部 N 个文件」。
     */
    private void bindChanges(View root, ChatItem item) {
        List<ChatItem.FileChange> files = item.changes == null
            ? java.util.Collections.emptyList() : item.changes;
        boolean single = files.size() == 1;
        int added = 0;
        int deleted = 0;
        for (ChatItem.FileChange file : files) {
            added += file.added;
            deleted += file.deleted;
        }
        TextView title = root.findViewById(R.id.kilux_changes_title);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setText(single
            ? "已编辑 " + KiluxFileChanges.basename(files.get(0).path)
            : "已编辑 " + files.size() + " 个文件");
        TextView addedView = root.findViewById(R.id.kilux_changes_added);
        addedView.setTypeface(Typeface.MONOSPACE);
        addedView.setText("+" + added);
        TextView deletedView = root.findViewById(R.id.kilux_changes_deleted);
        deletedView.setTypeface(Typeface.MONOSPACE);
        deletedView.setText("-" + deleted);

        View divider = root.findViewById(R.id.kilux_changes_divider);
        LinearLayout rows = root.findViewById(R.id.kilux_changes_rows);
        View toggle = root.findViewById(R.id.kilux_changes_toggle);
        rows.removeAllViews();
        if (single) {
            divider.setVisibility(View.GONE);
            rows.setVisibility(View.GONE);
            toggle.setVisibility(View.GONE);
            return;
        }
        // DSH 的 COLLAPSED_ROWS = 4：只有文件数超过它才折叠。
        boolean foldable = files.size() > 4;
        int shown = foldable && !item.expanded ? 4 : files.size();
        for (int index = 0; index < shown; index += 1) {
            rows.addView(changeRow(files.get(index)));
        }
        divider.setVisibility(View.VISIBLE);
        rows.setVisibility(View.VISIBLE);
        toggle.setVisibility(foldable ? View.VISIBLE : View.GONE);
        if (foldable) {
            ((TextView) root.findViewById(R.id.kilux_changes_toggle_text))
                .setText(item.expanded ? "收起" : "全部 " + files.size() + " 个文件");
            ((android.widget.ImageView) root.findViewById(R.id.kilux_changes_toggle_chevron))
                .setRotation(item.expanded ? 180f : 0f);
            toggle.setOnClickListener(view -> {
                item.expanded = !item.expanded;
                notifyItemChanged(item);
            });
        } else {
            toggle.setOnClickListener(null);
        }
    }

    /** 改动卡的一行：路径在左（省略号截断），+A -D 在右，等宽小字。 */
    private View changeRow(ChatItem.FileChange file) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(24));
        row.setPadding(dp(14), dp(7), dp(18), dp(7));
        TextView path = new TextView(context);
        path.setText(file.path);
        path.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12);
        path.setTextColor(context.getColor(R.color.kilux_tertiary));
        path.setMaxLines(1);
        path.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(path, new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(changeCount("+" + file.added, R.color.kilux_state_green));
        LinearLayout.LayoutParams deletedParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        deletedParams.leftMargin = dp(6);
        row.addView(changeCount("-" + file.deleted, R.color.kilux_error), deletedParams);
        return row;
    }

    private TextView changeCount(String text, int color) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11);
        view.setTextColor(context.getColor(color));
        view.setTypeface(Typeface.MONOSPACE);
        return view;
    }

    /**
     * 渲染一个 Markdown 块，间距取自 DSH 的 MarkdownText.module.css：
     * 段落上下 16、标题 32/16（h4 16/16）、列表项间 6、引用左框 2 + 左内边距 14、
     * 分割线上下 32、代码块与表格上下 16。
     */
    private View blockView(KiluxMarkdown.Block block, boolean first, boolean last) {
        switch (block.kind) {
            case HEADING: {
                TextView text = textView(block.text);
                float scale = fontSize / 14f;
                float size = (block.level == 1 ? 21 : block.level == 2 ? 19 : block.level == 3 ? 18 : 14) * scale;
                text.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, size);
                text.setTypeface(text.getTypeface(),
                    block.level >= 4 ? Typeface.BOLD : Typeface.BOLD);
                float lineHeight = size + (block.level >= 4 ? 10 : 9);
                text.setLineSpacing(0, lineHeight / size);
                margin(text, block.level >= 4 ? 16 : 32, 16, first, last);
                return text;
            }
            case LIST: {
                LinearLayout row = new LinearLayout(context);
                row.setOrientation(LinearLayout.HORIZONTAL);
                TextView marker = new TextView(context);
                if (block.task) {
                    marker.setText(block.checked ? "☑" : "☐");
                } else if (block.ordered) {
                    marker.setText(block.index + ".");
                } else {
                    marker.setText(block.depth == 0 ? "•" : block.depth == 1 ? "◦" : "▪");
                }
                marker.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, fontSize);
                marker.setTextColor(context.getColor(R.color.kilux_secondary));
                KiluxLineSpacing.apply(marker);
                LinearLayout.LayoutParams markerParams = new LinearLayout.LayoutParams(dp(18), ViewGroup.LayoutParams.WRAP_CONTENT);
                row.addView(marker, markerParams);
                TextView text = textView(block.text);
                row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                params.leftMargin = dp(18 + 16 * block.depth);
                params.topMargin = dp(first ? 16 : 6);
                row.setLayoutParams(params);
                return row;
            }
            case QUOTE: {
                LinearLayout row = new LinearLayout(context);
                row.setOrientation(LinearLayout.HORIZONTAL);
                // 每层引用一根 2dp 竖条 + 14dp 内边距（DSH 的 blockquote 嵌套）。
                for (int depth = 0; depth < Math.max(1, block.quoteDepth); depth += 1) {
                    View bar = new View(context);
                    bar.setBackgroundColor(context.getColor(R.color.kilux_tertiary));
                    LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(
                        Math.max(1, dp(2)), ViewGroup.LayoutParams.MATCH_PARENT);
                    if (depth > 0) barParams.leftMargin = dp(14);
                    row.addView(bar, barParams);
                }
                TextView text = textView(block.text);
                text.setTextColor(context.getColor(R.color.kilux_secondary));
                LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                textParams.leftMargin = dp(14);
                row.addView(text, textParams);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                // 连续引用行之间贴紧（DSH 的引用内部不额外留白）。
                params.topMargin = dp(first ? 0 : 4);
                row.setLayoutParams(params);
                return row;
            }
            case RULE: {
                View line = new View(context);
                line.setBackgroundColor(context.getColor(R.color.kilux_border));
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
                params.topMargin = dp(first ? 0 : 32);
                params.bottomMargin = dp(last ? 0 : 32);
                line.setLayoutParams(params);
                return line;
            }
            case CODE: {
                View card = codeBlock(block.text, block.language, block.open);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                params.topMargin = dp(first ? 0 : 16);
                params.bottomMargin = dp(last ? 0 : 16);
                card.setLayoutParams(params);
                return card;
            }
            case TABLE: {
                View table = tableView(block.rows, block.align);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                params.topMargin = dp(first ? 0 : 16);
                params.bottomMargin = dp(last ? 0 : 16);
                table.setLayoutParams(params);
                return table;
            }
            default: {
                TextView text = textView(block.text);
                margin(text, first ? 0 : 16, last ? 0 : 16, first, last);
                return text;
            }
        }
    }

    /**
     * 正文引用的网址汇总。卡片只挂在每轮最后一段正文上（和复制按钮同一段），
     * 统计的是整轮正文，所以中间被工具调用切开的段落里的网址也一并算上。
     */
    private void bindSources(View root, ChatItem item) {
        View chip = root.findViewById(R.id.kilux_sources);
        if (chip == null) return;
        java.util.List<String> links = item.showActions
            ? KiluxMarkdown.links(item.copyText)
            : java.util.Collections.emptyList();
        chip.setVisibility(links.isEmpty() ? View.GONE : View.VISIBLE);
        if (links.isEmpty()) return;
        TextView label = root.findViewById(R.id.kilux_sources_label);
        label.setText(KiluxSources.label(links.size()));
        chip.setOnClickListener(view -> KiluxSources.show(view.getContext(), links));
    }

    private TextView textView(String text) {
        TextView view = new TextView(context);
        view.setText(KiluxMarkdown.render(text));
        view.setTextColor(context.getColor(R.color.kilux_text));
        view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, fontSize);
        KiluxLineSpacing.apply(view);
        view.setTextIsSelectable(true);
        return view;
    }

    private void margin(View view, int top, int bottom, boolean first, boolean last) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(first ? 0 : top);
        params.bottomMargin = dp(last ? 0 : bottom);
        view.setLayoutParams(params);
    }

    /**
     * 表格：无底色（DSH 的表格只有单元格下边线），表头 13sp/500，正文 13sp/400，
     * 单元格 10dp 上下、16dp 左右，首列不留左内边距、末列不留右内边距。
     */
    private View tableView(java.util.List<String[]> rows, int[] align) {
        LinearLayout table = new LinearLayout(context);
        table.setOrientation(LinearLayout.VERTICAL);
        for (int index = 0; index < rows.size(); index += 1) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            String[] cells = rows.get(index);
            boolean header = index == 0;
            for (int column = 0; column < cells.length; column += 1) {
                TextView cell = new TextView(context);
                cell.setText(KiluxMarkdown.render(cells[column]));
                cell.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, fontSize * 13f / 14f);
                cell.setTextColor(context.getColor(R.color.kilux_text));
                cell.setLineSpacing(0, 1.69f);
                if (header) {
                    cell.setTypeface(cell.getTypeface(), Typeface.BOLD);
                }
                if (align != null && column < align.length) {
                    cell.setGravity(align[column] == 0
                        ? android.view.Gravity.CENTER
                        : align[column] == 1 ? android.view.Gravity.END : android.view.Gravity.START);
                }
                int start = column == 0 ? 0 : dp(16);
                int end = column == cells.length - 1 ? 0 : dp(16);
                cell.setPadding(start, dp(10), end, dp(10));
                row.addView(cell, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }
            table.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            if (index < rows.size() - 1) {
                View line = new View(context);
                line.setBackgroundColor(context.getColor(R.color.kilux_border));
                table.addView(line, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
            }
        }
        return table;
    }

    /** 代码块：语言标签 + 复制 + 等宽正文，版式取自 DSH 的代码卡片。 */
    private View codeBlock(String text, String language, boolean open) {
        LinearLayout card = (LinearLayout) inflater.inflate(R.layout.view_code_block, null, false);
        TextView label = card.findViewById(R.id.kilux_code_lang);
        TextView body = card.findViewById(R.id.kilux_code_text);
        ImageButton copy = card.findViewById(R.id.kilux_code_copy);
        label.setText(language == null || language.isEmpty() ? "code" : language);
        copy.setVisibility(open ? View.GONE : View.VISIBLE);
        if (!open) bindCopy(copy, text);
        if ("diff".equals(language)) {
            // diff：按行上色（DSH 的 code-diff-added / deleted 12% 底色）。
            LinearLayout lines = new LinearLayout(context);
            lines.setOrientation(LinearLayout.VERTICAL);
            for (String line : text.split("\n", -1)) {
                TextView row = new TextView(context);
                row.setText(line);
                row.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12);
                row.setTypeface(android.graphics.Typeface.MONOSPACE);
                row.setTextColor(context.getColor(R.color.kilux_text));
                row.setPadding(dp(12), dp(1), dp(12), dp(1));
                if (line.startsWith("+")) {
                    row.setBackgroundColor(android.graphics.Color.parseColor("#1F22C55E"));
                } else if (line.startsWith("-")) {
                    row.setBackgroundColor(android.graphics.Color.parseColor("#1FF25A5A"));
                }
                lines.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            body.setVisibility(View.GONE);
            card.addView(lines, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return card;
        }
        body.setText(text);
        return card;
    }

    private void bindCopy(ImageButton button, String text) {
        button.setOnClickListener(view -> {
            ClipboardManager clipboard =
                (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("Kilux", text));
                toast("已复制");
            }
        });
    }

    private void toast(String message) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show();
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    /** 时间格式化集中在这里，列表和别处共用一个格式。 */
    static final class TextViews {
        static void bindTime(TextView view, SimpleDateFormat clock, long millis) {
            if (view == null) return;
            view.setText(clock.format(new Date(millis)));
        }
    }

    static final class Row extends RecyclerView.ViewHolder {
        Row(View itemView) {
            super(itemView);
        }
    }
}
