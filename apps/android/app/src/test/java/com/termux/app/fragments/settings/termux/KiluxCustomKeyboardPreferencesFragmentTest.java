package com.termux.app.fragments.settings.termux;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.AlertDialog;
import android.content.Context;
import android.os.Bundle;
import android.os.Looper;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;

import androidx.appcompat.app.AppCompatActivity;
import androidx.preference.Preference;

import com.termux.R;
import com.termux.app.KiluxCustomKeyboard;
import com.termux.app.KiluxCustomKeyboardKey;
import com.termux.app.KiluxCustomKeyboardStore;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;

import java.util.List;

/**
 * The "Custom keyboard" settings screen lists 14 rows and edits one key through a compact
 * Title / Content / Auto Enter dialog.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class KiluxCustomKeyboardPreferencesFragmentTest {

    public static class HostActivity extends AppCompatActivity {
        @Override
        protected void onCreate(Bundle savedInstanceState) {
            setTheme(R.style.Theme_TermuxActivity_DayNight_NoActionBar);
            super.onCreate(savedInstanceState);
            setContentView(new FrameLayout(this));
        }
    }

    private Context context;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences(KiluxCustomKeyboardStore.PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit();
    }

    private KiluxCustomKeyboardPreferencesFragment showFragment() {
        HostActivity activity = Robolectric.buildActivity(HostActivity.class)
            .create().start().resume().get();
        KiluxCustomKeyboardPreferencesFragment fragment = new KiluxCustomKeyboardPreferencesFragment();
        activity.getSupportFragmentManager().beginTransaction()
            .add(android.R.id.content, fragment)
            .commitNow();
        return fragment;
    }

    @Test
    public void screenListsFourteenKeyRows() {
        KiluxCustomKeyboardPreferencesFragment fragment = showFragment();

        for (int i = 0; i < KiluxCustomKeyboard.KEY_COUNT; i++) {
            Preference preference = fragment.findPreference("kilux_custom_key_" + i);
            assertNotNull("row missing for key " + (i + 1), preference);
            assertEquals("Key " + (i + 1), preference.getTitle().toString());
            assertEquals(context.getString(R.string.kilux_custom_keyboard_not_set),
                preference.getSummary().toString());
        }
        assertEquals(14, fragment.getPreferenceScreen().getPreferenceCount());
    }

    @Test
    public void tappingARowOpensATitleContentAutoEnterDialogAndSaves() {
        KiluxCustomKeyboardPreferencesFragment fragment = showFragment();

        Preference row = fragment.findPreference("kilux_custom_key_2");
        assertNotNull(row);
        row.performClick();

        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull("the key editor dialog must open", dialog);
        assertTrue(dialog.isShowing());

        EditText title = dialog.findViewById(R.id.kilux_custom_key_title);
        EditText content = dialog.findViewById(R.id.kilux_custom_key_content);
        CheckBox autoEnter = dialog.findViewById(R.id.kilux_custom_key_auto_enter);
        assertNotNull(title);
        assertNotNull(content);
        assertNotNull(autoEnter);

        title.setText("ls");
        content.setText("ls -la");
        autoEnter.setChecked(true);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        // AlertDialog dispatches its button callbacks asynchronously through its button handler.
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        List<KiluxCustomKeyboardKey> keys = KiluxCustomKeyboardStore.load(context);
        assertEquals("ls", keys.get(2).getTitle());
        assertEquals("ls -la", keys.get(2).getContent());
        assertTrue(keys.get(2).isAutoEnter());
        assertTrue("the list summary is refreshed",
            fragment.findPreference("kilux_custom_key_2").getSummary().toString().contains("ls -la"));
    }

    @Test
    public void dialogIsPrefilledWithTheSavedKey() {
        KiluxCustomKeyboardStore.saveKey(context, 4, new KiluxCustomKeyboardKey("git", "git status", true));
        KiluxCustomKeyboardPreferencesFragment fragment = showFragment();

        Preference row = fragment.findPreference("kilux_custom_key_4");
        assertNotNull(row);
        row.performClick();
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();

        assertEquals("git", ((EditText) dialog.findViewById(R.id.kilux_custom_key_title)).getText().toString());
        assertEquals("git status", ((EditText) dialog.findViewById(R.id.kilux_custom_key_content)).getText().toString());
        assertTrue(((CheckBox) dialog.findViewById(R.id.kilux_custom_key_auto_enter)).isChecked());
    }

}
