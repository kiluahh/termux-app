package com.termux.app.fragments.settings.termux;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Bundle;
import android.text.InputFilter;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;

import androidx.annotation.Keep;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceScreen;

import com.termux.R;
import com.termux.app.KiluxCustomKeyboard;
import com.termux.app.KiluxCustomKeyboardKey;
import com.termux.app.KiluxCustomKeyboardStore;

import java.util.List;

/**
 * "Custom keyboard" settings screen: one row per key of the 7×2 custom terminal keyboard page.
 * Tapping a row opens a compact editor with Title, Content and Auto Enter.
 */
@Keep
public class KiluxCustomKeyboardPreferencesFragment extends PreferenceFragmentCompat {

    private static final String KEY_ROW_PREFIX = "kilux_custom_key_";
    private static final int SUMMARY_CONTENT_MAX_LENGTH = 40;

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        buildPreferences();
    }

    @Override
    public void onResume() {
        super.onResume();
        buildPreferences();
    }

    private void buildPreferences() {
        Context context = getContext();
        if (context == null) return;

        PreferenceScreen screen = getPreferenceManager().createPreferenceScreen(context);
        setPreferenceScreen(screen);

        final List<KiluxCustomKeyboardKey> keys = KiluxCustomKeyboardStore.load(context);
        for (int index = 0; index < KiluxCustomKeyboard.KEY_COUNT; index++) {
            final int keyIndex = index;
            final KiluxCustomKeyboardKey key = keys.get(index);

            Preference preference = new Preference(context);
            preference.setKey(KEY_ROW_PREFIX + index);
            preference.setPersistent(false);
            preference.setTitle(context.getString(R.string.kilux_custom_keyboard_key_title, index + 1));
            preference.setSummary(summaryFor(context, key));
            preference.setOnPreferenceClickListener(pref -> {
                showEditor(keyIndex);
                return true;
            });
            screen.addPreference(preference);
        }
    }

    private String summaryFor(Context context, KiluxCustomKeyboardKey key) {
        if (key.getTitle().isEmpty() && key.getContent().isEmpty()) {
            return context.getString(R.string.kilux_custom_keyboard_not_set);
        }
        String content = key.getContent();
        if (content.length() > SUMMARY_CONTENT_MAX_LENGTH) {
            content = content.substring(0, SUMMARY_CONTENT_MAX_LENGTH) + "…";
        }
        if (key.getTitle().isEmpty()) return content;
        if (content.isEmpty()) return key.getTitle();
        return key.getTitle() + "  " + content;
    }

    private void showEditor(final int index) {
        final Activity activity = getActivity();
        final Context context = getContext();
        if (activity == null || context == null) return;

        List<KiluxCustomKeyboardKey> keys = KiluxCustomKeyboardStore.load(context);
        final KiluxCustomKeyboardKey key = keys.get(index);

        View view = LayoutInflater.from(activity).inflate(R.layout.dialog_kilux_custom_key, null);
        final EditText titleEdit = view.findViewById(R.id.kilux_custom_key_title);
        final EditText contentEdit = view.findViewById(R.id.kilux_custom_key_content);
        final CheckBox autoEnterCheckBox = view.findViewById(R.id.kilux_custom_key_auto_enter);

        titleEdit.setFilters(new InputFilter[]{
            new InputFilter.LengthFilter(KiluxCustomKeyboardKey.MAX_TITLE_LENGTH)});
        titleEdit.setText(key.getTitle());
        contentEdit.setText(key.getContent());
        autoEnterCheckBox.setChecked(key.isAutoEnter());

        new AlertDialog.Builder(activity)
            .setTitle(context.getString(R.string.kilux_custom_keyboard_key_title, index + 1))
            .setView(view)
            .setPositiveButton(R.string.kilux_custom_keyboard_save, (dialog, which) -> {
                KiluxCustomKeyboardKey updated = new KiluxCustomKeyboardKey(
                    titleEdit.getText().toString(), contentEdit.getText().toString(),
                    autoEnterCheckBox.isChecked());
                KiluxCustomKeyboardStore.saveKey(context, index, updated);
                buildPreferences();
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

}
