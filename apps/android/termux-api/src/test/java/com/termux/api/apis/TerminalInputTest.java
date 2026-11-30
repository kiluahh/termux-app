package com.termux.api.apis;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

/**
 * 注入终端的字符串：text 原样，keys 用 {@code ctrl+c} 这种写法翻译成终端序列。
 * 这里只测纯函数，真正写 pty 的是 {@link SessionAPI}。
 */
public class TerminalInputTest {

    private static String keys(String... specs) {
        return TerminalInput.encode(null, specs, false, false);
    }

    @Test
    public void textIsWrittenVerbatim() {
        assertEquals("ls -la\n", TerminalInput.encode("ls -la\n", null, false, false));
        assertEquals("", TerminalInput.encode("", null, false, false));
    }

    @Test
    public void controlLettersBecomeControlCharacters() {
        assertEquals("\u0003", keys("ctrl+c"));
        assertEquals("\u0004", keys("ctrl+d"));
        assertEquals("\u0000", keys("ctrl+space"));
        // 大小写、空格都无所谓。
        assertEquals("\u0003", keys(" Ctrl+C "));
        assertEquals("\u001bZ", keys(" ALT+SHIFT+z "));
    }

    @Test
    public void altPrefixesEscape() {
        assertEquals("\u001bb", keys("alt+b"));
        assertEquals("\u001b\u0003", keys("ctrl+alt+c"));
    }

    @Test
    public void shiftTabIsBackTab() {
        assertEquals("\u001b[Z", keys("shift+tab"));
        assertEquals("\t", keys("tab"));
    }

    @Test
    public void plainNamedKeysMapToTerminalSequences() {
        assertEquals("\u001b", keys("esc"));
        assertEquals("\r", keys("enter"));
        assertEquals(" ", keys("space"));
        assertEquals("\u007f", keys("backspace"));
        assertEquals("\u001b[3~", keys("delete"));
        assertEquals("\u001b[2~", keys("insert"));
        assertEquals("\u001b[H", keys("home"));
        assertEquals("\u001b[F", keys("end"));
        assertEquals("\u001b[5~", keys("pageup"));
        assertEquals("\u001b[6~", keys("pagedown"));
    }

    @Test
    public void arrowsFollowTheApplicationCursorMode() {
        assertEquals("\u001b[A", keys("up"));
        assertEquals("\u001bOA", TerminalInput.encode(null, new String[]{"up"}, true, false));
        assertEquals("\u001b[D", keys("left"));
    }

    @Test
    public void modifiedArrowsUseXtermModifierParameters() {
        assertEquals("\u001b[1;5A", keys("ctrl+up"));
        assertEquals("\u001b[1;4D", keys("shift+alt+left"));
        assertEquals("\u001b[1;2F", keys("shift+end"));
    }

    @Test
    public void functionKeys() {
        assertEquals("\u001bOP", keys("f1"));
        assertEquals("\u001b[15~", keys("f5"));
        assertEquals("\u001b[24~", keys("f12"));
        assertEquals("\u001b[1;5Q", keys("ctrl+f2"));
    }

    @Test
    public void shiftUppercasesLettersAndRejectsKeysWithoutAShiftedForm() {
        assertEquals("A", keys("shift+a"));
        assertEquals("a", keys("a"));
        try {
            keys("shift+1");
            fail("shift+digit has no shifted form in this tool");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("shift+1"));
        }
    }

    @Test
    public void unknownKeysAndModifiersAreRejected() {
        try {
            keys("hyper+a");
            fail("unknown modifier must fail");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("hyper"));
        }
        try {
            keys("f13");
            fail("unknown key must fail");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("f13"));
        }
    }

    @Test
    public void textAndKeysKeepTheirOrder() {
        assertEquals("hi\u0003\r", TerminalInput.encode("hi", new String[]{"ctrl+c", "enter"}, false, false));
    }
}
