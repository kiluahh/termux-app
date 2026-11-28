package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class KiluxDebugLogBufferTest {

    @Test
    public void keeps_only_the_latest_lines() {
        KiluxDebugLogBuffer buffer = new KiluxDebugLogBuffer(3);
        for (int index = 0; index < 10; index += 1) buffer.add("line-" + index);
        String snapshot = buffer.snapshot();
        assertFalse(snapshot.contains("line-6"));
        assertTrue(snapshot.contains("line-7"));
        assertTrue(snapshot.contains("line-9"));
        assertEquals(3, buffer.size());
    }

    @Test
    public void ignores_null_lines() {
        KiluxDebugLogBuffer buffer = new KiluxDebugLogBuffer(2);
        buffer.add(null);
        assertEquals(0, buffer.size());
    }

    @Test
    public void snapshot_is_line_oriented() {
        KiluxDebugLogBuffer buffer = new KiluxDebugLogBuffer(2);
        buffer.add("a");
        buffer.add("b");
        assertEquals("a\nb\n", buffer.snapshot());
    }
}
