package com.termux.app.fragments.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import androidx.preference.Preference;
import androidx.preference.PreferenceManager;
import androidx.preference.PreferenceScreen;

import com.termux.R;
import com.termux.app.fragments.settings.termux.KiluxCustomKeyboardPreferencesFragment;
import com.termux.app.fragments.settings.termux.KiluxTermuxMirrorPreferencesFragment;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

/**
 * The terminal settings screen must expose the "Termux mirror" entry that opens the mirror
 * selector fragment.
 */
@RunWith(RobolectricTestRunner.class)
public class TermuxPreferencesXmlTest {

    @Test
    public void terminalSettingsHaveATermuxMirrorRow() {
        PreferenceManager preferenceManager = new PreferenceManager(RuntimeEnvironment.getApplication());
        PreferenceScreen screen = preferenceManager.inflateFromResource(
            RuntimeEnvironment.getApplication(), R.xml.termux_preferences, null);

        Preference mirrorPreference = screen.findPreference("kilux_termux_mirror");
        assertNotNull("the terminal settings screen must contain the Termux mirror row", mirrorPreference);
        assertEquals(RuntimeEnvironment.getApplication().getString(R.string.termux_mirror_preferences_title),
            mirrorPreference.getTitle().toString());
        assertEquals(KiluxTermuxMirrorPreferencesFragment.class.getName(),
            mirrorPreference.getFragment());
    }

    @Test
    public void terminalSettingsHaveACustomKeyboardRow() {
        PreferenceManager preferenceManager = new PreferenceManager(RuntimeEnvironment.getApplication());
        PreferenceScreen screen = preferenceManager.inflateFromResource(
            RuntimeEnvironment.getApplication(), R.xml.termux_preferences, null);

        Preference keyboardPreference = screen.findPreference("kilux_custom_keyboard");
        assertNotNull("the terminal settings screen must contain the Custom keyboard row",
            keyboardPreference);
        assertEquals(RuntimeEnvironment.getApplication()
                .getString(R.string.termux_custom_keyboard_preferences_title),
            keyboardPreference.getTitle().toString());
        assertEquals(KiluxCustomKeyboardPreferencesFragment.class.getName(),
            keyboardPreference.getFragment());
    }

}
