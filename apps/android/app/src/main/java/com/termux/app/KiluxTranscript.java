package com.termux.app;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把一页历史 JSON event 还原成聊天行。
 *
 * <p>实时流走 {@link KiluxAgentActivity#handleEvent}；分页打开/加载更早时，
 * 历史页是有限的一段完整 turn，用这里一次性构建 ChatItem 列表，不经过
 * RecyclerView，也不会触发实时流的滚动/网络副作用。
 */
final class KiluxTranscript {

    private KiluxTranscript() {
    }

    static List<ChatItem> build(List<JSONObject> events) {
        return build(events, null);
    }

    /**
     * @param events 一页历史事件
     * @param workspace 工作区根目录，用来把改动卡里的绝对路径缩成相对路径；可为空
     */
    static List<ChatItem> build(List<JSONObject> events, String workspace) {
        List<ChatItem> out = new ArrayList<>();
        KiluxFileChanges changes = new KiluxFileChanges();
        Map<String, ChatItem> tools = new HashMap<>();
        StringBuilder assistant = new StringBuilder();
        long assistantTime = 0;
        int assistantNode = -1;
        int pendingNode = -1;
        long eventTime = 0;
        ChatItem turn = null;
        ChatItem reasoning = null;
        ChatItem lastTool = null;

        for (JSONObject event : events) {
            if (event == null) continue;
            switch (event.optString("type")) {
                case "time":
                    eventTime = event.optLong("time", 0);
                    break;
                case "user": {
                    String text = event.optString("text");
                    if (text.trim().isEmpty()) break;
                    flushChanges(out, changes);
                    ChatItem user = ChatItem.user(text);
                    user.node = event.optInt("node", -1);
                    user.time = eventTime > 0 ? eventTime : System.currentTimeMillis();
                    out.add(user);
                    turn = ChatItem.turnHeader(0);
                    turn.startedAt = user.time;
                    out.add(turn);
                    assistant.setLength(0);
                    pendingNode = -1;
                    reasoning = null;
                    tools.clear();
                    lastTool = null;
                    break;
                }
                case "steer": {
                    ChatItem steer = ChatItem.user(event.optString("text"));
                    steer.node = event.optInt("node", -1);
                    steer.time = eventTime > 0 ? eventTime : System.currentTimeMillis();
                    out.add(steer);
                    break;
                }
                case "node_mark":
                    flush(out, assistant, assistantNode, assistantTime);
                    assistantNode = event.optInt("node", -1);
                    pendingNode = assistantNode;
                    reasoning = null;
                    break;
                case "reasoning": {
                    flush(out, assistant, assistantNode, assistantTime);
                    String text = event.optString("text");
                    if (text.isEmpty()) break;
                    if (reasoning == null) {
                        reasoning = ChatItem.reasoning(text);
                        reasoning.time = eventTime > 0 ? eventTime : System.currentTimeMillis();
                        if (turn != null) reasoning.turnKey = turn.turnKey;
                        out.add(reasoning);
                    } else {
                        reasoning.text += text;
                    }
                    break;
                }
                case "chunk": {
                    String text = event.optString("text");
                    if (text.isEmpty()) break;
                    if (assistant.length() == 0) {
                        assistantTime = eventTime > 0 ? eventTime : System.currentTimeMillis();
                        assistantNode = pendingNode;
                    }
                    assistant.append(text);
                    break;
                }
                case "tool": {
                    flush(out, assistant, assistantNode, assistantTime);
                    reasoning = null;
                    String id = event.optString("id");
                    ChatItem tool = ChatItem.tool(
                        event.optString("name"), event.optString("args"), id);
                    tool.time = eventTime > 0 ? eventTime : System.currentTimeMillis();
                    if (turn != null) tool.turnKey = turn.turnKey;
                    out.add(tool);
                    lastTool = tool;
                    if (!id.isEmpty()) tools.put(id, tool);
                    break;
                }
                case "tool_result": {
                    String id = event.optString("id");
                    ChatItem tool = id.isEmpty() ? lastTool : tools.get(id);
                    if (tool == null) tool = lastTool;
                    if (tool != null) {
                        String content = event.optString("content");
                        tool.toolRunning = false;
                        tool.toolOutput = content;
                        tool.toolError = content.startsWith("ERROR:")
                            || content.matches("(?s).*\\[exit [1-9][0-9]*\\].*");
                        Matcher exit = Pattern.compile("\\[exit (-?\\d+)\\]").matcher(content);
                        tool.toolExit = exit.find() ? Integer.parseInt(exit.group(1)) : Integer.MIN_VALUE;
                        if (!tool.toolError
                            && ("write".equals(tool.toolName) || "edit".equals(tool.toolName))) {
                            int[] stat = tool.toolDiffStat();
                            changes.record(tool.toolPath(), stat[0], stat[1], workspace);
                        }
                        if (tool == lastTool) lastTool = null;
                    }
                    break;
                }
                case "turn_end": {
                    flush(out, assistant, assistantNode, assistantTime);
                    flushChanges(out, changes);
                    if (turn != null) {
                        turn.endedAt = eventTime > 0 ? eventTime : System.currentTimeMillis();
                        turn = null;
                    }
                    reasoning = null;
                    tools.clear();
                    lastTool = null;
                    break;
                }
                case "cancelled": {
                    flush(out, assistant, assistantNode, assistantTime);
                    flushChanges(out, changes);
                    if (turn != null) {
                        turn.cancelled = true;
                        turn.endedAt = eventTime > 0 ? eventTime : System.currentTimeMillis();
                        turn = null;
                    }
                    reasoning = null;
                    tools.clear();
                    lastTool = null;
                    break;
                }
                case "command":
                    flush(out, assistant, assistantNode, assistantTime);
                    out.add(ChatItem.note(
                        event.optString("name") + " · " + event.optString("text")));
                    break;
                case "compacted":
                    flush(out, assistant, assistantNode, assistantTime);
                    out.add(ChatItem.compaction(
                        event.optInt("seq"),
                        event.optInt("shadowed_item_count"),
                        event.optInt("shadowed_token_count")));
                    break;
                case "error":
                    flush(out, assistant, assistantNode, assistantTime);
                    flushChanges(out, changes);
                    out.add(ChatItem.error(event.optString("message")));
                    break;
                default:
                    break;
            }
        }
        flush(out, assistant, assistantNode, assistantTime);
        flushChanges(out, changes);
        return out;
    }

    /** 一轮结束后追加改动卡；没有 write/edit 时什么都不加。 */
    private static void flushChanges(List<ChatItem> out, KiluxFileChanges changes) {
        ChatItem item = changes.toItem();
        if (item != null) out.add(item);
    }

    private static void flush(List<ChatItem> out, StringBuilder text, int node, long time) {
        if (text.length() == 0) return;
        ChatItem item = ChatItem.assistant(text.toString());
        item.node = node;
        item.time = time;
        out.add(item);
        text.setLength(0);
    }
}
