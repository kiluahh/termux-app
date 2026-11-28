package com.termux.app.fragments.settings.termux;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.Bundle;
import android.widget.FrameLayout;

import androidx.appcompat.app.AppCompatActivity;
import androidx.preference.Preference;

import com.termux.R;
import com.termux.app.KiluxTermuxMirror;
import com.termux.app.KiluxTermuxMirrors;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * The terminal settings screen must list the current mirror and every curated mirror, in the
 * existing AndroidX preference style.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class KiluxTermuxMirrorPreferencesFragmentTest {

    public static class HostActivity extends AppCompatActivity {
        @Override
        protected void onCreate(Bundle savedInstanceState) {
            setTheme(R.style.Theme_TermuxActivity_DayNight_NoActionBar);
            super.onCreate(savedInstanceState);
            setContentView(new FrameLayout(this));
        }
    }

    @Test
    public void mirrorSwitchUiDescribesTheAutomaticPackageListUpdate() {
        Context context = RuntimeEnvironment.getApplication();

        String switched = context.getString(R.string.termux_mirror_switched, "TUNA");
        assertFalse("the success toast must not ask the user to run apt update",
            switched.contains("apt update"));
        assertTrue(switched.contains("TUNA"));

        String confirm = context.getString(R.string.termux_mirror_switch_message, "TUNA", "https://example.org");
        assertFalse("the confirm dialog must not ask the user to run apt update",
            confirm.contains("apt update"));
        assertTrue("the confirm dialog states the automatic refresh",
            confirm.contains("automatically"));

        assertFalse(context.getString(R.string.termux_mirror_updating).isEmpty());
        assertFalse(context.getString(R.string.termux_mirror_update_success).isEmpty());
        assertFalse(context.getString(R.string.termux_mirror_update_failed_title).isEmpty());
    }

    @Test
    public void screenListsCurrentMirrorAndEveryCatalogEntry() {
        HostActivity activity = Robolectric.buildActivity(HostActivity.class)
            .create().start().resume().get();
        KiluxTermuxMirrorPreferencesFragment fragment = new KiluxTermuxMirrorPreferencesFragment();
        activity.getSupportFragmentManager().beginTransaction()
            .add(android.R.id.content, fragment)
            .commitNow();

        assertNotNull("current mirror row is shown",
            fragment.findPreference("kilux_termux_mirror_current"));
        assertNotNull("restore official sources action is shown",
            fragment.findPreference("kilux_termux_mirror_restore_official"));

        int currentCount = 0;
        for (KiluxTermuxMirror mirror : KiluxTermuxMirrors.ALL) {
            Preference preference = fragment.findPreference("kilux_termux_mirror_" + mirror.id);
            assertNotNull("mirror row missing: " + mirror.id, preference);
            assertEquals(mirror.displayName, preference.getTitle().toString());
            assertTrue("mirror row must show its base URL: " + mirror.id,
                preference.getSummary().toString().contains(mirror.mainUrl));
            if (preference.getSummary().toString().contains("Current")) currentCount++;
        }
        assertEquals("exactly one mirror is marked as current", 1, currentCount);
    }

}
