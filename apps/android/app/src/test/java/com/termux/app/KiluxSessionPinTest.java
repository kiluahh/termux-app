package com.termux.app;

import static org.junit.Assert.assertEquals;

import com.termux.R;

import org.junit.Test;

/** 置顶动作在未置顶时用空心图，置顶后才填充。 */
public class KiluxSessionPinTest {

    @Test
    public void unpinnedActionUsesOutlineIcon() {
        assertEquals(R.drawable.ic_dsh_pin_outline, KiluxPin.iconRes(false));
        assertEquals("置顶会话", KiluxPin.actionLabel(false));
    }

    @Test
    public void pinnedActionUsesFilledIcon() {
        assertEquals(R.drawable.ic_dsh_pin_fill, KiluxPin.iconRes(true));
        assertEquals("取消置顶", KiluxPin.actionLabel(true));
    }
}
