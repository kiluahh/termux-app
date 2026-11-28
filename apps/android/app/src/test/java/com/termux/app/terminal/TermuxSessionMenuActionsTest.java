package com.termux.app.terminal;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * Mapping between the three items of the long-press session menu and their actions.
 * The order is user facing, so it is pinned down by a test.
 */
public class TermuxSessionMenuActionsTest {

    @Test
    public void menuOrderIsRenameExportEnd() {
        assertEquals(TermuxSessionMenuActions.ACTION_RENAME, TermuxSessionMenuActions.actionAt(0));
        assertEquals(TermuxSessionMenuActions.ACTION_EXPORT_TRANSCRIPT, TermuxSessionMenuActions.actionAt(1));
        assertEquals(TermuxSessionMenuActions.ACTION_END_SESSION, TermuxSessionMenuActions.actionAt(2));
        assertEquals(3, TermuxSessionMenuActions.ITEM_COUNT);
    }

    @Test
    public void outOfRangeItemsAreIgnored() {
        assertEquals(TermuxSessionMenuActions.ACTION_NONE, TermuxSessionMenuActions.actionAt(-1));
        assertEquals(TermuxSessionMenuActions.ACTION_NONE, TermuxSessionMenuActions.actionAt(3));
        assertEquals(TermuxSessionMenuActions.ACTION_NONE, TermuxSessionMenuActions.actionAt(100));
    }

    @Test
    public void dialogTitlePrefersTheSessionName() {
        assertEquals("my session",
            TermuxSessionMenuActions.dialogTitle("my session", "user@host: ~", "Session"));
    }

    @Test
    public void dialogTitleFallsBackToTerminalTitleThenFallback() {
        assertEquals("user@host: ~",
            TermuxSessionMenuActions.dialogTitle("   ", "user@host: ~", "Session"));
        assertEquals("Session",
            TermuxSessionMenuActions.dialogTitle(null, "", "Session"));
        assertEquals("Session",
            TermuxSessionMenuActions.dialogTitle(null, null, "Session"));
    }

}
