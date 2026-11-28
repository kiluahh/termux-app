package com.termux.app;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class KiluxScrollMathTest {

    @Test
    public void delta_is_zero_when_last_bottom_matches_viewport() {
        assertEquals(0, KiluxScrollController.tailDelta(800, 800, 0));
    }

    @Test
    public void delta_accounts_for_bottom_padding() {
        assertEquals(280, KiluxScrollController.tailDelta(1000, 800, 80));
    }

    @Test
    public void already_below_viewport_returns_negative() {
        assertEquals(-40, KiluxScrollController.tailDelta(700, 800, 60));
    }
}
