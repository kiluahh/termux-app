package com.termux.app.terminal;

import static org.junit.Assert.assertEquals;

import com.termux.terminal.TerminalBuffer;

import org.junit.Test;

/**
 * 取终端尾部内容：从最后一条有内容的行往上数「逻辑行」，折行算一条，
 * 屏幕下方的空白行不算内容。
 */
public class TerminalBufferTailTest {

    private static TerminalBuffer buffer(int columns, int rows) {
        return new TerminalBuffer(columns, rows, rows);
    }

    private static void type(TerminalBuffer buffer, int row, String text) {
        for (int i = 0; i < text.length(); i++) {
            buffer.setChar(i, row, text.charAt(i), 0);
        }
    }

    @Test
    public void tailCountsWrappedRowsAsOneLine() {
        // row1 写满并折行到 row2，所以内容只有三条逻辑行：one / abcdefghij / tail。
        TerminalBuffer buffer = buffer(6, 4);
        type(buffer, 0, "one");
        type(buffer, 1, "abcdef");
        buffer.setLineWrap(1);
        type(buffer, 2, "ghij");
        type(buffer, 3, "tail");

        assertEquals("tail", buffer.getTranscriptTextTail(1));
        assertEquals("abcdefghij\ntail", buffer.getTranscriptTextTail(2));
        assertEquals("one\nabcdefghij\ntail", buffer.getTranscriptTextTail(3));
        assertEquals("one\nabcdefghij\ntail", buffer.getTranscriptTextTail(10));
    }

    @Test
    public void tailIgnoresBlankRowsBelowTheLastOutput() {
        // 屏幕 5 行只用了前两行，下面三行是空白；tail(1) 应该是第二行而不是空白。
        TerminalBuffer buffer = buffer(6, 5);
        type(buffer, 0, "first");
        type(buffer, 1, "second");

        assertEquals("second", buffer.getTranscriptTextTail(1));
        assertEquals("first\nsecond", buffer.getTranscriptTextTail(2));
    }

    @Test
    public void tailNeverStartsInsideAWrappedLine() {
        // 只要求取一条，但最后一条逻辑行本身占两行：两行都必须给全。
        TerminalBuffer buffer = buffer(6, 3);
        type(buffer, 0, "head");
        type(buffer, 1, "abcdef");
        buffer.setLineWrap(1);
        type(buffer, 2, "gh");

        assertEquals("abcdefgh", buffer.getTranscriptTextTail(1));
    }

    @Test
    public void emptyBufferHasEmptyTail() {
        assertEquals("", buffer(6, 3).getTranscriptTextTail(5));
    }

    @Test
    public void cursorIsMarkedWhereItSits() {
        // 普通提示符：屏幕上是 "~ $ "（光标在第 4 列），行尾空格被 trim 掉后要补回来。
        TerminalBuffer buffer = buffer(6, 3);
        type(buffer, 0, "~ $ ");
        assertEquals("~ $ ☜", buffer.getTranscriptTextTail(3, 0, 4));

        // 行中间：光标位置插进去，两边字符都保留。
        TerminalBuffer middle = buffer(6, 3);
        type(middle, 0, "abcd");
        assertEquals("ab☜cd", middle.getTranscriptTextTail(3, 0, 2));
    }

    @Test
    public void cursorOnABlankRowExtendsTheTailToIt() {
        TerminalBuffer buffer = buffer(6, 4);
        type(buffer, 0, "hi");
        assertEquals("hi\n\n☜", buffer.getTranscriptTextTail(5, 2, 0));
    }

    @Test
    public void cursorAboveTheTailIsNotMarked() {
        TerminalBuffer buffer = buffer(6, 4);
        type(buffer, 0, "first");
        type(buffer, 1, "second");
        assertEquals("second", buffer.getTranscriptTextTail(1, 0, 3));
    }

    @Test
    public void cursorMarkerKeepsWrappedLinesJoined() {
        TerminalBuffer buffer = buffer(6, 3);
        type(buffer, 0, "abcdef");
        buffer.setLineWrap(0);
        type(buffer, 1, "gh");
        assertEquals("abcdefg☜h", buffer.getTranscriptTextTail(1, 1, 1));
    }

    @Test
    public void tailIsClampedToAtLeastOneLine() {
        TerminalBuffer buffer = buffer(6, 3);
        type(buffer, 0, "only");

        assertEquals("only", buffer.getTranscriptTextTail(0));
    }
}
