package com.termux.app;

import static org.junit.Assert.assertEquals;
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
public class KiluxEventCoalescerTest {

    private static JSONObject chunk(String text) throws Exception {
        return new JSONObject().put("type", "chunk").put("text", text);
    }

    @Test
    public void consecutiveChunksBecomeOneUiEventBeforeTheBoundary() throws Exception {
        KiluxEventCoalescer coalescer = new KiluxEventCoalescer();
        List<JSONObject> posted = new ArrayList<>();
        for (int i = 0; i < 500; i += 1) {
            coalescer.accept(chunk("x"), posted::add);
        }
        assertTrue("chunks must not hit the UI thread one by one", posted.isEmpty());

        coalescer.accept(new JSONObject().put("type", "turn_end"), posted::add);
        assertEquals(2, posted.size());
        assertEquals("chunk", posted.get(0).optString("type"));
        assertEquals(500, posted.get(0).optString("text").length());
        assertEquals("turn_end", posted.get(1).optString("type"));
    }

    @Test
    public void consecutiveReasoningDeltasBecomeOneUiEvent() throws Exception {
        KiluxEventCoalescer coalescer = new KiluxEventCoalescer();
        List<JSONObject> posted = new ArrayList<>();
        for (int i = 0; i < 200; i += 1) {
            coalescer.accept(new JSONObject().put("type", "reasoning").put("text", "想"), posted::add);
        }
        assertTrue("思考增量也不能逐个砸到 UI 线程", posted.isEmpty());

        // 类型切换时先把攒下的思考打出去，正文自己继续攒着。
        coalescer.accept(chunk("正文"), posted::add);
        assertEquals(1, posted.size());
        assertEquals("reasoning", posted.get(0).optString("type"));
        assertEquals(200, posted.get(0).optString("text").length());

        coalescer.flush(posted::add);
        assertEquals(2, posted.size());
        assertEquals("chunk", posted.get(1).optString("type"));
        assertEquals("正文", posted.get(1).optString("text"));
    }

    @Test
    public void reasoningAndBodyKeepTheirOrder() throws Exception {
        KiluxEventCoalescer coalescer = new KiluxEventCoalescer();
        List<JSONObject> posted = new ArrayList<>();
        coalescer.accept(new JSONObject().put("type", "reasoning").put("text", "想"), posted::add);
        coalescer.accept(chunk("答"), posted::add);
        coalescer.accept(new JSONObject().put("type", "reasoning").put("text", "再想"), posted::add);
        coalescer.flush(posted::add);

        assertEquals(3, posted.size());
        assertEquals("reasoning", posted.get(0).optString("type"));
        assertEquals("想", posted.get(0).optString("text"));
        assertEquals("chunk", posted.get(1).optString("type"));
        assertEquals("reasoning", posted.get(2).optString("type"));
        assertEquals("再想", posted.get(2).optString("text"));
    }

    @Test
    public void flushEmitsAPendingBodyAtTheEndOfAStream() throws Exception {
        KiluxEventCoalescer coalescer = new KiluxEventCoalescer();
        List<JSONObject> posted = new ArrayList<>();
        coalescer.accept(chunk("半截"), posted::add);
        coalescer.flush(posted::add);
        assertEquals(1, posted.size());
        assertEquals("半截", posted.get(0).optString("text"));
    }

    @Test
    public void emptyChunksDoNotProduceAnEvent() throws Exception {
        KiluxEventCoalescer coalescer = new KiluxEventCoalescer();
        List<JSONObject> posted = new ArrayList<>();
        coalescer.accept(chunk(""), posted::add);
        coalescer.flush(posted::add);
        assertTrue(posted.isEmpty());
    }
    @Test
    public void longBodiesAreFlushedInBoundedBatches() throws Exception {
        KiluxEventCoalescer coalescer = new KiluxEventCoalescer();
        List<JSONObject> posted = new ArrayList<>();
        String block = "x".repeat(KiluxEventCoalescer.MAX_PENDING_CHARS);
        coalescer.accept(chunk(block), posted::add);
        assertEquals("a very long body must not sit in one unbounded buffer", 1, posted.size());
        coalescer.accept(new JSONObject().put("type", "turn_end"), posted::add);
        assertEquals(2, posted.size());
        assertEquals(KiluxEventCoalescer.MAX_PENDING_CHARS, posted.get(0).optString("text").length());
        assertEquals("turn_end", posted.get(1).optString("type"));
    }

}
