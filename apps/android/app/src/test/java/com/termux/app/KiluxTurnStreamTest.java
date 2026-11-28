package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

/**
 * 一轮的流式状态机（DSH 的 event-projection + partial assistant / running tool）：
 * 增量落同一条行、step 边界落定、工具结果回填、改动卡在轮末出现、重绘走节流。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class KiluxTurnStreamTest {

    /** 记录渲染端收到的行/更新/贴底次数。 */
    private static final class Recorder implements KiluxTurnStream.Sink {
        final List<ChatItem> added = new ArrayList<>();
        final List<ChatItem> updated = new ArrayList<>();
        int tails;

        @Override
        public void addRow(ChatItem item) {
            added.add(item);
        }

        @Override
        public void updateRow(ChatItem item) {
            updated.add(item);
        }

        @Override
        public void scrollToTail() {
            tails += 1;
        }

        ChatItem lastAdded() {
            return added.isEmpty() ? null : added.get(added.size() - 1);
        }

        ChatItem lastUpdated() {
            return updated.isEmpty() ? null : updated.get(updated.size() - 1);
        }
    }

    /** 手动时钟：只有调用 {@link #run()} 才发布一次。 */
    private static final class ManualPoster implements KiluxTurnStream.Poster {
        private Runnable pending;

        @Override
        public void postDelayed(Runnable runnable, long delayMs) {
            pending = runnable;
        }

        @Override
        public void cancel(Runnable runnable) {
            if (pending == runnable) pending = null;
        }

        void run() {
            Runnable runnable = pending;
            pending = null;
            if (runnable != null) runnable.run();
        }
    }

    private Recorder sink;
    private ManualPoster poster;
    private KiluxTurnStream stream;
    private ChatItem header;

    @Before
    public void setUp() {
        sink = new Recorder();
        poster = new ManualPoster();
        stream = new KiluxTurnStream(sink, poster);
        header = ChatItem.turnHeader(0);
        stream.startTurn(header);
    }

    @Test
    public void chunksGrowTheSamePartialRowAndPublishOncePerTick() {
        stream.chunk("你", 1000);
        stream.chunk("好", 1001);
        stream.chunk("呀", 1002);

        assertEquals("一条流式正文行", 1, sink.added.size());
        ChatItem partial = sink.lastAdded();
        assertTrue(partial.streaming);
        assertEquals("你好呀", partial.text);
        assertTrue("节流前不推 UI", sink.updated.isEmpty());
        assertTrue(stream.publishPending());

        poster.run();
        assertEquals("一次 tick 只通知一次", 1, sink.updated.size());
        assertSame(partial, sink.lastUpdated());
        assertEquals(1, sink.tails);
    }

    @Test
    public void stepBoundaryCommitsThePartialRowAndTheNextStepStartsANewOne() {
        stream.chunk("先看目录", 1000);
        ChatItem first = sink.lastAdded();

        stream.markNode(7);
        assertFalse("step 边界落定 markdown", first.streaming);
        assertSame(first, sink.lastUpdated());

        stream.chunk("再看文件", 1001);
        assertEquals(2, sink.added.size());
        ChatItem second = sink.lastAdded();
        assertTrue(second.streaming);
        assertEquals("新一步另起一行", 7, second.node);
        assertEquals("再看文件", second.text);
    }

    @Test
    public void reasoningAndBodyAreIndependentPartials() {
        stream.reasoning("想一", 1000);
        ChatItem reasoning = sink.lastAdded();
        assertTrue(reasoning.streaming);
        assertEquals(ChatItem.REASONING, reasoning.kind);

        stream.reasoning("想二", 1001);
        assertEquals("思考增量不新开行", 1, sink.added.size());
        assertEquals("想一想二", reasoning.text);

        stream.chunk("答", 1002);
        ChatItem body = sink.lastAdded();
        assertEquals(ChatItem.ASSISTANT, body.kind);
        assertSame("正文不打断思考行", reasoning, stream.partialReasoningItem());

        stream.markNode(9);
        assertFalse("边界同时落定思考与正文", reasoning.streaming);
        assertFalse(body.streaming);
    }

    @Test
    public void toolResultsFillTheRunningRowAndTurnEndAddsTheChangedFilesCard() throws Exception {
        JSONObject args = new JSONObject()
            .put("path", "/work/a.txt")
            .put("content", "1\n2\n3");
        ChatItem tool = stream.toolStarted("write", args.toString(), "call-1", 1000);
        assertTrue(tool.toolRunning);
        assertSame(tool, sink.lastAdded());

        stream.toolResult("call-1", "wrote 3 bytes", "/work");
        assertFalse("结果回填后不再显示运行中", tool.toolRunning);
        assertSame(tool, sink.lastUpdated());

        ChatItem ended = stream.endTurn(2000);
        assertSame(header, ended);
        assertEquals(2000, ended.endedAt);
        ChatItem card = sink.lastAdded();
        assertEquals(ChatItem.CHANGES, card.kind);
        assertEquals(1, card.changes.size());
        assertEquals("路径缩成工作区相对路径", "a.txt", card.changes.get(0).path);
        assertEquals(3, card.changes.get(0).added);
        assertEquals(0, card.changes.get(0).deleted);
        assertNull(stream.turn());
    }

    @Test
    public void failedEditsDoNotReachTheChangedFilesCard() throws Exception {
        JSONObject args = new JSONObject().put("path", "/work/a.txt").put("old_string", "x");
        stream.toolStarted("edit", args.toString(), "call-1", 1000);
        stream.toolResult("call-1", "ERROR: old_string not found", "/work");

        stream.endTurn(2000);
        for (ChatItem item : sink.added) {
            assertTrue("失败的编辑不应生成改动卡", item.kind != ChatItem.CHANGES);
        }
    }

    @Test
    public void interruptedToolsAreMarkedWhenTheTurnEnds() {
        ChatItem tool = stream.toolStarted("bash", "{\"command\":\"sleep 9\"}", "call-1", 1000);
        stream.endTurn(1500);

        assertFalse(tool.toolRunning);
        assertTrue(tool.toolOutput.startsWith("ERROR:"));
    }

    @Test
    public void cancelledTurnIsFlaggedAndClosed() {
        stream.chunk("半截", 1000);
        ChatItem partial = sink.lastAdded();
        ChatItem ended = stream.cancelled(1500);

        assertSame(header, ended);
        assertTrue(ended.cancelled);
        assertEquals(1500, ended.endedAt);
        assertFalse(partial.streaming);
        assertNull(stream.turn());
    }

    @Test
    public void resetDropsStreamingStateWithoutPublishing() {
        stream.chunk("半截", 1000);
        stream.reset();
        poster.run();

        assertNull(stream.turn());
        assertNull(stream.partialAssistant());
        assertFalse(stream.publishPending());
        assertFalse(sink.tails > 0);
    }

    @Test
    public void aNewTurnStartsWithNoCarriedOverPartials() {
        stream.chunk("第一轮", 1000);
        stream.endTurn(1100);

        ChatItem next = ChatItem.turnHeader(0);
        stream.startTurn(next);
        stream.chunk("第二轮", 1200);

        assertNotNull(stream.partialAssistant());
        assertEquals("第二轮", stream.partialAssistant().text);
        assertEquals(next.turnKey, stream.partialAssistant().turnKey);
    }
}
