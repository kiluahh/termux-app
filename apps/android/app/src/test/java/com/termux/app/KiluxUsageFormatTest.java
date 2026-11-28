package com.termux.app;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** DSH shows a cache-hit rate, not the raw cached token count. */
public class KiluxUsageFormatTest {

    @Test
    public void cacheHitIsARateAgainstPromptTokens() {
        assertEquals("0", KiluxUsageFormat.cacheHitPercent(0, 100));
        assertEquals("25", KiluxUsageFormat.cacheHitPercent(50, 200));
        assertEquals("100", KiluxUsageFormat.cacheHitPercent(200, 200));
    }

    @Test
    public void aPartialHitNeverRoundsUpToOneHundred() {
        assertEquals("99.5", KiluxUsageFormat.cacheHitPercent(199, 200));
    }

    @Test
    public void missingPromptUsageHasNoRate() {
        assertEquals("", KiluxUsageFormat.cacheHitPercent(10, 0));
    }

    @Test
    public void contextPercentUsesTheModelsWindow() {
        assertEquals(2, KiluxUsageFormat.contextPercent(3164, 131072));
        assertEquals(0, KiluxUsageFormat.contextPercent(10, 0));
        assertEquals(100, KiluxUsageFormat.contextPercent(200, 100));
    }
}
