package com.termux.api.apis;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * 会话列表走 @{code 序号\t名字\t标题} 这种一行一条的文本协议，
 * 名字或标题里自带的制表符/换行会破坏解析，必须在编码时压平。
 */
public class SessionApiTest {

    @Test
    public void encodesIndexNameAndTitleTabSeparated() {
        assertEquals("2\tbash\t~/proj", SessionAPI.encodeRow(2, "bash", "~/proj"));
    }

    @Test
    public void flattensTabsAndNewlinesInsideNameAndTitle() {
        assertEquals("3\tshell\ta b c", SessionAPI.encodeRow(3, "shell", "a\tb\nc"));
        assertEquals("4\ta b\t~", SessionAPI.encodeRow(4, "a\nb", "~"));
    }

    @Test
    public void linesKeepTheDefaultAndClampToTheContract() {
        assertEquals(SessionAPI.DEFAULT_LINES, 10);
        assertEquals(SessionAPI.MAX_LINES, 1000);
        assertEquals(10, SessionAPI.clampLines(SessionAPI.DEFAULT_LINES));
        assertEquals(1, SessionAPI.clampLines(0));
        assertEquals(1, SessionAPI.clampLines(-5));
        assertEquals(1000, SessionAPI.clampLines(5000));
    }

    @Test
    public void titlePrefersTheOscTitleAndFallsBackToTheWorkingDirectory() {
        String home = "/data/data/com.termux/files/home";
        assertEquals("vim notes.txt", SessionAPI.displayTitle("vim notes.txt", home + "/proj", home));
        assertEquals("~/proj", SessionAPI.displayTitle(null, home + "/proj", home));
        assertEquals("~", SessionAPI.displayTitle("  ", home, home));
        assertEquals("/sdcard/Download", SessionAPI.displayTitle(null, "/sdcard/Download", home));
        assertEquals("", SessionAPI.displayTitle(null, null, home));
    }

    @Test
    public void keepsMissingTitleEmpty() {
        assertEquals("5\tpython\t", SessionAPI.encodeRow(5, "python", null));
    }
}
