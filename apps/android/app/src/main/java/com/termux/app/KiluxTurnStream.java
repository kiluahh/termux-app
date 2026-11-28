package com.termux.app;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 一轮会话的流式状态机，对应 DSH 的 {@code event-projection} + {@code partial assistant} +
 * {@code running tool call}：
 *
 * <ul>
 *   <li>正文（partial assistant）与思考（partial reasoning）各只有一条“流式中”的行，
 *       增量直接追加到同一条 {@link ChatItem}，不再攒到 step 边界；</li>
 *   <li>工具调用开始时落一条运行中的行，结果按调用 id 回填；</li>
 *   <li>step 边界（node_mark/tool）把流式行落定：{@link ChatItem#streaming} 置 false，
 *       渲染端整条重排一次 markdown；</li>
 *   <li>轮次结束落定所有行，并把这一轮 write/edit 的改动汇总成「已编辑 N 个文件」卡；</li>
 *   <li>所有重绘都经过节流（{@link #PUBLISH_MS}），对应 DSH 的 batch publication：
 *       数据先改，UI 每帧最多收一次通知。</li>
 * </ul>
 *
 * <p>{@link Poster} 把 Android 的 Handler 抽象出来，单测里可以用手动时钟驱动。
 */
final class KiluxTurnStream {

    /** 渲染端回调：新行、内容变化、跟随尾部。 */
    interface Sink {
        void addRow(ChatItem item);

        void updateRow(ChatItem item);

        void scrollToTail();
    }

    /** 节流重绘用的调度器；生产环境是主线程 Handler，单测里可以手动触发。 */
    interface Poster {
        void postDelayed(Runnable runnable, long delayMs);

        void cancel(Runnable runnable);
    }

    static final long PUBLISH_MS = 60;

    private static final Pattern EXIT = Pattern.compile("\\[exit (-?\\d+)\\]");

    private final Sink sink;
    private final Poster poster;
    private final KiluxFileChanges changes = new KiluxFileChanges();
    private final Map<String, ChatItem> runningTools = new LinkedHashMap<>();
    private final Runnable publishTask = this::publishNow;

    private boolean publishScheduled;
    private ChatItem turn;
    private ChatItem partialAssistant;
    private ChatItem partialReasoning;
    private ChatItem lastTool;
    /** 当前 step 的日志行号（node_mark 给出）；第一条增量落行时取用。 */
    private int pendingNode = -1;

    KiluxTurnStream(Sink sink, Poster poster) {
        this.sink = sink;
        this.poster = poster;
    }

    void startTurn(ChatItem header) {
        reset();
        turn = header;
    }

    ChatItem turn() {
        return turn;
    }

    /** node_mark：上一步结束，下一步的正文取这里给的行号。 */
    void markNode(int node) {
        closeStep();
        pendingNode = node;
    }

    /** 正文增量：同一条 partial assistant 行内追加。 */
    void chunk(String text, long time) {
        if (text.isEmpty()) return;
        if (partialAssistant == null) {
            partialAssistant = ChatItem.assistant("");
            partialAssistant.node = pendingNode;
            partialAssistant.time = time;
            partialAssistant.streaming = true;
            if (turn != null) partialAssistant.turnKey = turn.turnKey;
            sink.addRow(partialAssistant);
        }
        partialAssistant.text += text;
        schedulePublish();
    }

    /** 思考增量：同一条 partial reasoning 行内追加。 */
    void reasoning(String text, long time) {
        if (text.isEmpty()) return;
        if (partialReasoning == null) {
            // 正文若已经先到，先把这段正文收尾，保证正文/思考在转录里的先后顺序。
            closeStep();
            partialReasoning = ChatItem.reasoning(text);
            partialReasoning.streaming = true;
            partialReasoning.time = time;
            if (turn != null) partialReasoning.turnKey = turn.turnKey;
            sink.addRow(partialReasoning);
        } else {
            partialReasoning.text += text;
        }
        schedulePublish();
    }

    /** 工具调用开始：先把流式正文/思考落定，再落一条运行中的工具行。 */
    ChatItem toolStarted(String name, String args, String id, long time) {
        closeStep();
        ChatItem tool = ChatItem.tool(name, args, id);
        tool.time = time;
        tool.toolExpanded = false;
        if (turn != null) tool.turnKey = turn.turnKey;
        runningTools.put(id == null ? "" : id, tool);
        lastTool = tool;
        sink.addRow(tool);
        sink.scrollToTail();
        return tool;
    }

    /** 工具结果回填；找不到对应行时什么都不做。 */
    void toolResult(String id, String content, String workspace) {
        ChatItem tool = runningTools.remove(id == null ? "" : id);
        if (tool == null) tool = lastTool;
        if (tool == null) return;
        if (tool == lastTool) lastTool = null;
        tool.toolRunning = false;
        tool.toolOutput = content == null ? "" : content;
        tool.toolError = tool.toolOutput.startsWith("ERROR:")
            || tool.toolOutput.matches("(?s).*\\[exit [1-9][0-9]*\\].*");
        Matcher exit = EXIT.matcher(tool.toolOutput);
        tool.toolExit = exit.find() ? Integer.parseInt(exit.group(1)) : Integer.MIN_VALUE;
        if (!tool.toolError
            && ("write".equals(tool.toolName) || "edit".equals(tool.toolName))) {
            int[] stat = tool.toolDiffStat();
            changes.record(tool.toolPath(), stat[0], stat[1], workspace);
        }
        sink.updateRow(tool);
    }

    /** 轮次正常结束：落定流式行与仍在跑的工具行 + 追加改动卡；返回这一轮的过程头。 */
    ChatItem endTurn(long time) {
        closeStep();
        failRunningTools();
        ChatItem ended = turn;
        if (ended != null) ended.endedAt = time;
        turn = null;
        emitChanges();
        flushPublications();
        return ended;
    }

    /** 轮次被停止：过程头标成取消，其余与正常结束一致。 */
    ChatItem cancelled(long time) {
        closeStep();
        failRunningTools();
        ChatItem ended = turn;
        if (ended != null) {
            ended.cancelled = true;
            ended.endedAt = time;
        }
        turn = null;
        emitChanges();
        flushPublications();
        return ended;
    }

    /** 出错/命令/压缩等边界：只收尾流式行，轮次状态留给调用方。 */
    void closeStep() {
        ChatItem assistant = partialAssistant;
        partialAssistant = null;
        if (assistant != null) {
            assistant.streaming = false;
            sink.updateRow(assistant);
        }
        ChatItem reasoning = partialReasoning;
        partialReasoning = null;
        if (reasoning != null) {
            reasoning.streaming = false;
            sink.updateRow(reasoning);
        }
    }

    /** 会话切换：丢掉所有流式状态。 */
    void reset() {
        cancelScheduledPublish();
        turn = null;
        partialAssistant = null;
        partialReasoning = null;
        lastTool = null;
        pendingNode = -1;
        runningTools.clear();
        changes.clear();
    }

    /** 服务端已不在跑：把仍显示运行中的工具行补一条中断说明。 */
    void failRunningTools() {
        for (ChatItem tool : runningTools.values()) {
            if (tool == null || !tool.toolRunning) continue;
            tool.toolRunning = false;
            if (tool.toolOutput == null || tool.toolOutput.trim().isEmpty()) {
                tool.toolOutput = "ERROR: 工具调用未返回结果（轮次已中断）。";
            }
            sink.updateRow(tool);
        }
        runningTools.clear();
        lastTool = null;
    }

    /** 立即把攒下的流式更新推给渲染端（轮次边界用；不等节流时钟）。 */
    void flushPublications() {
        if (!publishScheduled) return;
        cancelScheduledPublish();
        publishNow();
    }

    private void emitChanges() {
        ChatItem card = changes.toItem();
        if (card != null) sink.addRow(card);
    }

    private void schedulePublish() {
        if (publishScheduled) return;
        publishScheduled = true;
        poster.postDelayed(publishTask, PUBLISH_MS);
    }

    private void cancelScheduledPublish() {
        publishScheduled = false;
        poster.cancel(publishTask);
    }

    /** 一次批量发布：把流式行各自通知一次，然后跟随尾部。 */
    private void publishNow() {
        publishScheduled = false;
        boolean painted = false;
        if (partialAssistant != null) {
            sink.updateRow(partialAssistant);
            painted = true;
        }
        if (partialReasoning != null) {
            sink.updateRow(partialReasoning);
            painted = true;
        }
        if (painted) sink.scrollToTail();
    }

    /** 单测/调试：当前是否还有未发布的流式增量。 */
    boolean publishPending() {
        return publishScheduled;
    }

    /** 单测用：当前流式正文行。 */
    ChatItem partialAssistant() {
        return partialAssistant;
    }

    /** 单测用：当前流式思考行。 */
    ChatItem partialReasoningItem() {
        return partialReasoning;
    }
}
