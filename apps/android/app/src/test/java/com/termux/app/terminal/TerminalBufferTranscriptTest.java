package com.termux.app.terminal;

import static org.junit.Assert.assertEquals;

import com.termux.terminal.TerminalBuffer;

import org.junit.Test;

/**
 * 导出终端内容时不能带屏幕宽度造成的自动折行：折行行要接回去，真正的换行保留。
 */
public class TerminalBufferTranscriptTest {

    private static TerminalBuffer buffer(int columns, int rows) {
        return new TerminalBuffer(columns, rows, rows);
    }

    private static void type(TerminalBuffer buffer, int row, String text) {
        for (int i = 0; i < text.length(); i++) {
            buffer.setChar(i, row, text.charAt(i), 0);
        }
    }

    @Test
    public void wrappedLinesAreJoinedWithoutLosingRealLineBreaks() {
        // 6 列的屏：第一行写满且终端记住了折行，第二行还是同一条逻辑行。
        TerminalBuffer buffer = buffer(6, 3);
        type(buffer, 0, "abcdef");
        buffer.setLineWrap(0);
        type(buffer, 1, "ghij");
        type(buffer, 2, "tail");

        assertEquals("abcdefghij\ntail", buffer.getTranscriptTextWithWrappedLinesJoined());
    }

    @Test
    public void aLineThatMerelyFillsTheWidthKeepsItsNewline() {
        // 写满一行但终端没有标记折行：这是真正的一行结束，换行必须保留。
        TerminalBuffer buffer = buffer(6, 3);
        type(buffer, 0, "abcdef");
        type(buffer, 1, "ghij");
        type(buffer, 2, "tail");

        assertEquals("abcdef\nghij\ntail", buffer.getTranscriptTextWithWrappedLinesJoined());
        // 旧的「整行拼接」按宽度判断，把这一行吃掉了，导出里就少了换行。
        assertEquals("abcdefghij\ntail", buffer.getTranscriptTextWithFullLinesJoined());
    }
}
