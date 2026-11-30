package com.termux.api.apis;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import org.junit.Test;

/**
 * stdin 上的有序步骤：每段是 {@code 类型字节 + 4 字节大端长度 + 负载}。
 * 文本原样、按键翻译，顺序必须原封不动。
 */
public class TerminalStepsTest {

    private static void segment(ByteArrayOutputStream out, char type, String payload) {
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        out.write(type);
        out.write((bytes.length >>> 24) & 0xff);
        out.write((bytes.length >>> 16) & 0xff);
        out.write((bytes.length >>> 8) & 0xff);
        out.write(bytes.length & 0xff);
        out.write(bytes, 0, bytes.length);
    }

    private static byte[] body(Object... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < parts.length; i += 2) {
            segment(out, (Character) parts[i], (String) parts[i + 1]);
        }
        return out.toByteArray();
    }

    @Test
    public void textStepsAreWrittenVerbatim() {
        assertEquals("ls -la\n", TerminalSteps.encode(body('T', "ls -la\n"), false, false));
        assertEquals("带 空格\n和换行", TerminalSteps.encode(body('T', "带 空格\n和换行"), false, false));
    }

    @Test
    public void keyStepsAreTranslated() {
        assertEquals("\u0003", TerminalSteps.encode(body('K', "ctrl+c"), false, false));
        assertEquals("\u001b[Z", TerminalSteps.encode(body('K', "shift+tab"), false, false));
        assertEquals("\u001b[A", TerminalSteps.encode(body('K', "up"), false, false));
    }

    @Test
    public void stepsKeepTheirOrder() {
        assertEquals("abc\u001bZ", TerminalSteps.encode(body('T', "abc", 'K', "esc", 'T', "Z"), false, false));
        assertEquals("\u0003:q!\r", TerminalSteps.encode(body('K', "ctrl+c", 'T', ":q!", 'K', "enter"), false, false));
    }

    @Test
    public void applicationCursorModeReachesTheKeyTable() {
        assertEquals("\u001bOA", TerminalSteps.encode(body('K', "up"), true, false));
    }

    @Test
    public void truncatedSegmentsAreRejected() {
        byte[] headerOnly = {'T', 0, 0, 0, 9};
        try {
            TerminalSteps.encode(headerOnly, false, false);
            fail("truncated body must fail");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("truncated"));
        }
    }

    @Test
    public void unknownSegmentTypesAreRejected() {
        try {
            TerminalSteps.encode(body('X', "abc"), false, false);
            fail("unknown type must fail");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("X"));
        }
    }

    @Test
    public void emptyBodyEncodesToNothing() {
        assertEquals("", TerminalSteps.encode(new byte[0], false, false));
    }
}
