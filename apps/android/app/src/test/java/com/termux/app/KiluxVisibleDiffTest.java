package com.termux.app;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class KiluxVisibleDiffTest {

    @Test
    public void same_instance_is_same_item() {
        ChatItem item = ChatItem.assistant("x");
        assertTrue(KiluxVisibleDiff.sameItem(item, item));
    }

    @Test
    public void different_turn_headers_are_different_items() {
        ChatItem a = ChatItem.turnHeader(1);
        ChatItem b = ChatItem.turnHeader(2);
        assertFalse(KiluxVisibleDiff.sameItem(a, b));
    }

    @Test
    public void tool_rows_match_by_call_id() {
        ChatItem a = ChatItem.tool("bash", "{}", "call-1");
        ChatItem b = ChatItem.tool("bash", "{}", "call-1");
        assertTrue(KiluxVisibleDiff.sameItem(a, b));
    }

    @Test
    public void expanded_toggle_changes_content() {
        ChatItem a = ChatItem.assistant("x");
        ChatItem b = ChatItem.assistant("x");
        a.expanded = true;
        b.expanded = true;
        assertTrue(KiluxVisibleDiff.sameContent(a, b));
        a.expanded = false;
        assertFalse(KiluxVisibleDiff.sameContent(a, b));
    }
}
