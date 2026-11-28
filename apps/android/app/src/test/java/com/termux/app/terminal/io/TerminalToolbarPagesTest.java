package com.termux.app.terminal.io;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * The custom keyboard page is inserted at the far left of the terminal toolbar pager, while the
 * page that is opened by default must stay the extra keys page.
 */
public class TerminalToolbarPagesTest {

    @Test
    public void customPageIsLeftOfTheExtraKeysPage() {
        assertEquals(0, TerminalToolbarViewPager.PageAdapter.PAGE_CUSTOM_KEYBOARD);
        assertEquals(1, TerminalToolbarViewPager.PageAdapter.PAGE_EXTRA_KEYS);
        assertEquals(2, TerminalToolbarViewPager.PageAdapter.PAGE_SYMBOLS);
        assertEquals(3, TerminalToolbarViewPager.PageAdapter.PAGE_TEXT_INPUT);
        assertEquals(4, TerminalToolbarViewPager.PageAdapter.PAGE_COUNT);
    }

    @Test
    public void defaultPageStaysTheExtraKeysPage() {
        assertEquals(TerminalToolbarViewPager.PageAdapter.PAGE_EXTRA_KEYS,
            TerminalToolbarViewPager.PageAdapter.DEFAULT_PAGE);
    }

}
