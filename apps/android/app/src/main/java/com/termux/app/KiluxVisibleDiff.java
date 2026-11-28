package com.termux.app;

import androidx.recyclerview.widget.DiffUtil;

import java.util.List;

/** 可见行的 Diff：只在结构变化时使用，流式热路径不经过这里。 */
final class KiluxVisibleDiff extends DiffUtil.Callback {

    private final List<ChatItem> before;
    private final List<ChatItem> after;

    KiluxVisibleDiff(List<ChatItem> before, List<ChatItem> after) {
        this.before = before;
        this.after = after;
    }

    @Override
    public int getOldListSize() {
        return before.size();
    }

    @Override
    public int getNewListSize() {
        return after.size();
    }

    @Override
    public boolean areItemsTheSame(int oldPos, int newPos) {
        return sameItem(before.get(oldPos), after.get(newPos));
    }

    @Override
    public boolean areContentsTheSame(int oldPos, int newPos) {
        return sameContent(before.get(oldPos), after.get(newPos));
    }

    static boolean sameItem(ChatItem a, ChatItem b) {
        if (a == b) return true;
        if (a == null || b == null || a.kind != b.kind) return false;
        switch (a.kind) {
            case ChatItem.TURN:
                return a.turnKey == b.turnKey;
            case ChatItem.TOOL:
                return a.toolCallId != null && !a.toolCallId.isEmpty()
                && a.toolCallId.equals(b.toolCallId);
            case ChatItem.LOAD_MORE:
                return true;
            default:
                return false;
        }
    }

    static boolean sameContent(ChatItem a, ChatItem b) {
        return a.kind == b.kind
            && equal(a.text, b.text)
            && a.expanded == b.expanded
            && a.turn == b.turn
            && a.startedAt == b.startedAt
            && a.endedAt == b.endedAt
            && a.cancelled == b.cancelled
            && a.toolRunning == b.toolRunning
            && a.toolError == b.toolError
            && equal(a.toolOutput, b.toolOutput)
            && a.toolExit == b.toolExit
            && a.showActions == b.showActions
            && equal(a.copyText, b.copyText)
            && a.compactionSeq == b.compactionSeq
            && sameChanges(a.changes, b.changes);
    }

    private static boolean equal(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    private static boolean sameChanges(List<ChatItem.FileChange> a, List<ChatItem.FileChange> b) {
        if (a == b) return true;
        if (a == null || b == null || a.size() != b.size()) return false;
        for (int index = 0; index < a.size(); index += 1) {
            ChatItem.FileChange left = a.get(index);
            ChatItem.FileChange right = b.get(index);
            if (!equal(left.path, right.path)
                || left.added != right.added
                || left.deleted != right.deleted) return false;
        }
        return true;
    }
}
