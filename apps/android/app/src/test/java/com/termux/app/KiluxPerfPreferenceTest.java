package com.termux.app;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/**
 * 性能与用量的“关闭”档位：关闭后输入框底部不再显示轮数/步数/tokens，
 * 其余档位（简洁、详细）仍然显示。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class KiluxPerfPreferenceTest {

    private Context context() {
        return RuntimeEnvironment.getApplication();
    }

    @Test
    public void defaultKeepsUsageVisible() {
        KiluxPrefs.put(context(), KiluxPrefs.PERF, "detailed");
        assertFalse(KiluxPrefs.isPerfHidden(context()));
    }

    @Test
    public void offHidesUsage() {
        KiluxPrefs.put(context(), KiluxPrefs.PERF, "off");
        assertTrue(KiluxPrefs.isPerfHidden(context()));
    }

    @Test
    public void compactStillShowsUsage() {
        KiluxPrefs.put(context(), KiluxPrefs.PERF, "compact");
        assertFalse(KiluxPrefs.isPerfHidden(context()));
    }
}
