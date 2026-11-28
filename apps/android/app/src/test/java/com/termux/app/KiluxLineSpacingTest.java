package com.termux.app;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * Conversation text uses a line gap of two thirds of the font height, not a
 * multiplier on the font's built-in line box. Android's multiplier applies to
 * the font's natural line height, so 1.71 produced a gap closer to a full font
 * height and looked too airy next to DSH.
 */
public class KiluxLineSpacingTest {

    @Test
    public void lineHeightIsTheFontHeightPlusTwoThirds() {
        assertEquals(14f * 5f / 3f, KiluxLineSpacing.lineHeight(14f), 0.001f);
        assertEquals(18f * 5f / 3f, KiluxLineSpacing.lineHeight(18f), 0.001f);
    }

    @Test
    public void extraIsMeasuredAgainstTheFontsNaturalLineBox() {
        assertEquals(14f * 5f / 3f - 16.4f,
            KiluxLineSpacing.extra(14f, 16.4f), 0.001f);
    }

    @Test
    public void extraNeverGoesNegative() {
        assertEquals(0f, KiluxLineSpacing.extra(14f, 40f), 0.001f);
    }
}
