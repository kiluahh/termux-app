package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class KiluxTranscriptTest {

    private static JSONObject event(String type) {
        try {
            return new JSONObject().put("type", type);
        } catch (Exception error) {
            throw new AssertionError(error);
        }
    }

    @Test
    public void fileEditsBecomeAChangedFilesCardAtTheTurnEnd() throws Exception {
        List<JSONObject> events = new ArrayList<>();
        events.add(event("user").put("text", "改一下").put("node", 1));
        events.add(event("tool").put("name", "write").put("id", "w1")
            .put("args", new JSONObject().put("path", "/work/a.txt").put("content", "1\n2\n3")));
        events.add(event("tool_result").put("id", "w1").put("content", "wrote 3 bytes"));
        events.add(event("tool").put("name", "edit").put("id", "e1")
            .put("args", new JSONObject().put("path", "/work/a.txt")
                .put("old_string", "x").put("new_string", "y\nz")));
        events.add(event("tool_result").put("id", "e1").put("content", "edited a.txt (1 match(es))"));
        events.add(event("turn_end"));

        List<ChatItem> items = KiluxTranscript.build(events, "/work");
        ChatItem card = items.get(items.size() - 1);
        assertEquals(ChatItem.CHANGES, card.kind);
        assertEquals(1, card.changes.size());
        assertEquals("同一文件的多处改动合并成一行，路径换成工作区相对路径",
            "a.txt", card.changes.get(0).path);
        assertEquals(5, card.changes.get(0).added);
        assertEquals(1, card.changes.get(0).deleted);
    }

    @Test
    public void failedFileToolsDoNotCountAsEdits() throws Exception {
        List<JSONObject> events = new ArrayList<>();
        events.add(event("user").put("text", "改一下").put("node", 1));
        events.add(event("tool").put("name", "edit").put("id", "e1")
            .put("args", new JSONObject().put("path", "/work/a.txt").put("old_string", "x")));
        events.add(event("tool_result").put("id", "e1").put("content", "ERROR: old_string not found"));
        events.add(event("turn_end"));

        List<ChatItem> items = KiluxTranscript.build(events, "/work");
        for (ChatItem item : items) {
            assertFalse("失败的编辑不应生成改动卡", item.kind == ChatItem.CHANGES);
        }
    }

    @Test
    public void pageBuildsOneAssistantBodyAndKeepsToolResult() throws Exception {
        List<JSONObject> events = new ArrayList<>();
        events.add(event("user").put("text", "hi").put("node", 1));
        events.add(event("turn_start"));
        events.add(event("time").put("time", 1000));
        events.add(event("node_mark").put("node", 2));
        events.add(event("chunk").put("text", "body"));
        events.add(event("tool").put("name", "bash").put("args", "ls").put("id", "t1"));
        events.add(event("tool_result").put("name", "bash").put("content", "ok").put("id", "t1"));
        events.add(event("turn_end"));

        List<ChatItem> items = KiluxTranscript.build(events);
        assertEquals(4, items.size());
        assertEquals(ChatItem.USER, items.get(0).kind);
        assertEquals(ChatItem.TURN, items.get(1).kind);
        assertEquals(ChatItem.ASSISTANT, items.get(2).kind);
        assertEquals("body", items.get(2).text);
        assertEquals(ChatItem.TOOL, items.get(3).kind);
        assertEquals("ok", items.get(3).toolOutput);
        assertFalse(items.get(3).toolRunning);
        assertTrue(items.get(1).endedAt > 0);
    }
}
