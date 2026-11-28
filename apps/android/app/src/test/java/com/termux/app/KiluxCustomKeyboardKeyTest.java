package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * One editable key of the 7×2 custom terminal keyboard.
 *
 * <p>Rules: the title is trimmed and truncated to at most {@link KiluxCustomKeyboardKey#MAX_TITLE_LENGTH}
 * symbols (code points, so an emoji counts as one) because it has to fit on a toolbar button. The
 * content is never altered: it is exactly what gets written to the terminal. With "Auto Enter" on,
 * a carriage return is appended when the key is pressed. An empty content makes the key inert.
 */
public class KiluxCustomKeyboardKeyTest {

    @Test
    public void titleIsTrimmedAndTruncatedToFourSymbols() {
        assertEquals("abc", new KiluxCustomKeyboardKey("  abc  ", "x", false).getTitle());
        assertEquals("ABCD", new KiluxCustomKeyboardKey("ABCDE", "x", false).getTitle());
        // Code points, not UTF-16 units: four emoji must survive.
        assertEquals("😀😀😀😀", new KiluxCustomKeyboardKey("😀😀😀😀😀", "x", false).getTitle());
    }

    @Test
    public void nullTitleAndContentBecomeEmpty() {
        KiluxCustomKeyboardKey key = new KiluxCustomKeyboardKey(null, null, false);
        assertEquals("", key.getTitle());
        assertEquals("", key.getContent());
        assertTrue(key.isEmpty());
        assertEquals("", key.getTextToSend());
    }

    @Test
    public void contentIsPreservedExactly() {
        String content = "echo \"hi\" && ls -la  ";
        KiluxCustomKeyboardKey key = new KiluxCustomKeyboardKey("cmd", content, false);
        assertEquals(content, key.getContent());
        assertEquals(content, key.getTextToSend());
    }

    @Test
    public void autoEnterAppendsCarriageReturn() {
        KiluxCustomKeyboardKey withEnter = new KiluxCustomKeyboardKey("ls", "ls", true);
        assertEquals("ls\r", withEnter.getTextToSend());
        assertTrue(withEnter.isAutoEnter());

        KiluxCustomKeyboardKey withoutEnter = new KiluxCustomKeyboardKey("ls", "ls", false);
        assertEquals("ls", withoutEnter.getTextToSend());
        assertFalse(withoutEnter.isAutoEnter());
    }

    @Test
    public void emptyContentStaysInertEvenWithAutoEnter() {
        KiluxCustomKeyboardKey key = new KiluxCustomKeyboardKey("", "", true);
        assertTrue(key.isEmpty());
        assertEquals("", key.getTextToSend());
    }

    @Test
    public void equalKeysAreEqual() {
        KiluxCustomKeyboardKey a = new KiluxCustomKeyboardKey("a", "b", true);
        KiluxCustomKeyboardKey b = new KiluxCustomKeyboardKey("a", "b", true);
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
    }

}
