package com.termux.app;

import static org.junit.Assert.assertEquals;

import android.content.Context;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** Kilux 的浅色/深色偏好要能翻译成 Termux 的 NightMode 名称。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class KiluxThemeTest {

    private Context context;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
    }

    @Test
    public void explicitAppearanceIsForwardedToTermux() {
        KiluxPrefs.put(context, KiluxPrefs.APPEARANCE, "dark");
        assertEquals("true", KiluxTheme.appearanceName(context));

        KiluxPrefs.put(context, KiluxPrefs.APPEARANCE, "light");
        assertEquals("false", KiluxTheme.appearanceName(context));
    }

    @Test
    public void systemAppearanceStaysSystem() {
        KiluxPrefs.put(context, KiluxPrefs.APPEARANCE, "system");
        assertEquals("system", KiluxTheme.appearanceName(context));
    }
}
