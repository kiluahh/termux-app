package com.termux.terminal;

/**
 * 尾部读取要能穿过滚动历史：内容滚出屏幕后仍然按逻辑行从最新往上数。
 */
public class TerminalBufferTailScrollbackTest extends TerminalTestCase {

	public void testTailReachesIntoTheScrollback() {
		// 3 行的屏，写 5 行：前两行进入滚动历史。
		withTerminalSized(5, 3).enterString("one\r\ntwo\r\nthree\r\nfour\r\nfive");
		TerminalBuffer screen = mTerminal.getScreen();

		assertEquals(2, screen.getActiveTranscriptRows());
		assertEquals("five", screen.getTranscriptTextTail(1));
		assertEquals("four\nfive", screen.getTranscriptTextTail(2));
		assertEquals("two\nthree\nfour\nfive", screen.getTranscriptTextTail(4));
	}

	public void testTailJoinsWrappedRowsInTheScrollback() {
		// 5 列宽写 12 个字符：一条逻辑行折成三行（中间还滚过一次）。
		withTerminalSized(5, 2).enterString("abcdefghijkl");
		assertEquals("abcdefghijkl", mTerminal.getScreen().getTranscriptTextTail(1));
	}
}
