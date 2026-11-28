package com.termux.app.fragments.settings.termux;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import androidx.annotation.Keep;
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceScreen;

import com.termux.R;
import com.termux.app.KiluxTermuxMirror;
import com.termux.app.KiluxTermuxMirrorAptUpdater;
import com.termux.app.KiluxTermuxMirrorInstaller;
import com.termux.app.KiluxTermuxMirrorPreferences;
import com.termux.app.KiluxTermuxMirrors;
import com.termux.shared.termux.TermuxConstants;

/**
 * "Termux mirror" settings screen.
 *
 * <p>The list is built from {@link KiluxTermuxMirrors#ALL}. Picking a mirror rewrites
 * {@code $PREFIX/etc/apt/sources.list} (and existing {@code sources.list.d/*.list} channels) and
 * stores the choice; the user is then told to run {@code apt update} to refresh the metadata.
 */
@Keep
public class KiluxTermuxMirrorPreferencesFragment extends PreferenceFragmentCompat {

    private static final String KEY_CURRENT = "kilux_termux_mirror_current";
    private static final String KEY_OFFICIAL = "kilux_termux_mirror_official";
    private static final String KEY_MIRROR_PREFIX = "kilux_termux_mirror_";
    private static final String KEY_RESTORE_OFFICIAL = "kilux_termux_mirror_restore_official";
    private static final String KEY_PROGRESS = "kilux_termux_mirror_progress";

    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private boolean mApplying;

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

        if (mApplying) {
            // Progress indication while the sources are rewritten and apt-get update runs.
            Preference progress = new Preference(context);
            progress.setKey(KEY_PROGRESS);
            progress.setPersistent(false);
            progress.setSelectable(false);
            progress.setTitle(R.string.termux_mirror_updating);
            screen.addPreference(progress);
        }

        String currentMainUrl = KiluxTermuxMirrorInstaller.detectCurrentMainUrl(TermuxConstants.TERMUX_PREFIX_DIR);
        KiluxTermuxMirror detectedMirror = KiluxTermuxMirrors.forMainUrl(currentMainUrl);
        KiluxTermuxMirror current = KiluxTermuxMirrorPreferences.resolveEffectiveMirror(context, detectedMirror);

        PreferenceCategory currentCategory = new PreferenceCategory(context);
        currentCategory.setTitle(R.string.termux_mirror_current_header);
        screen.addPreference(currentCategory);

        Preference currentPreference = new Preference(context);
        currentPreference.setKey(KEY_CURRENT);
        currentPreference.setPersistent(false);
        currentPreference.setSelectable(false);
        if (currentMainUrl != null && detectedMirror == null) {
            currentPreference.setTitle(R.string.termux_mirror_current_custom_title);
            currentPreference.setSummary(context.getString(
                R.string.termux_mirror_current_custom_summary, currentMainUrl));
        } else {
            currentPreference.setTitle(context.getString(
                R.string.termux_mirror_current_title, current.displayName));
            currentPreference.setSummary(current.mainUrl);
        }
        currentCategory.addPreference(currentPreference);

        PreferenceCategory availableCategory = new PreferenceCategory(context);
        availableCategory.setTitle(R.string.termux_mirror_available_header);
        screen.addPreference(availableCategory);

        for (KiluxTermuxMirror mirror : KiluxTermuxMirrors.ALL) {
            Preference preference = new Preference(context);
            preference.setKey(KEY_MIRROR_PREFIX + mirror.id);
            preference.setPersistent(false);
            preference.setTitle(mirror.displayName);
            String summary = mirror.mainUrl;
            if (mirror.equals(current)) {
                summary = summary + "\n" + context.getString(R.string.termux_mirror_current_marker);
            }
            preference.setSummary(summary);
            preference.setOnPreferenceClickListener(pref -> {
                confirmSwitch(mirror);
                return true;
            });
            availableCategory.addPreference(preference);
        }

        PreferenceCategory restoreCategory = new PreferenceCategory(context);
        restoreCategory.setTitle(R.string.termux_mirror_restore_header);
        screen.addPreference(restoreCategory);

        Preference restorePreference = new Preference(context);
        restorePreference.setKey(KEY_RESTORE_OFFICIAL);
        restorePreference.setPersistent(false);
        restorePreference.setTitle(R.string.termux_mirror_restore_title);
        restorePreference.setSummary(R.string.termux_mirror_restore_summary);
        restorePreference.setOnPreferenceClickListener(pref -> {
            confirmSwitch(KiluxTermuxMirrors.OFFICIAL_CDN);
            return true;
        });
        restoreCategory.addPreference(restorePreference);
    }

    private void confirmSwitch(KiluxTermuxMirror mirror) {
        if (mApplying || mirror == null) return;
        Activity activity = getActivity();
        Context context = getContext();
        if (activity == null || context == null) return;

        new AlertDialog.Builder(activity)
            .setTitle(R.string.termux_mirror_switch_title)
            .setMessage(context.getString(R.string.termux_mirror_switch_message,
                mirror.displayName, mirror.mainUrl))
            .setPositiveButton(R.string.termux_mirror_switch_positive, (dialog, which) -> applyMirror(mirror))
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void applyMirror(KiluxTermuxMirror mirror) {
        Context context = getContext();
        if (context == null) return;
        final Context appContext = context.getApplicationContext();
        mApplying = true;
        buildPreferences();
        Toast.makeText(appContext, R.string.termux_mirror_updating, Toast.LENGTH_SHORT).show();

        new Thread(() -> {
            final KiluxTermuxMirrorInstaller.Result applyResult =
                KiluxTermuxMirrorInstaller.apply(TermuxConstants.TERMUX_PREFIX_DIR, mirror);
            KiluxTermuxMirrorAptUpdater.Result updateResult = null;
            if (applyResult.success) {
                // The switch itself is done and persisted; refreshing the package lists is
                // best effort and must not turn a successful switch into a failure.
                KiluxTermuxMirrorPreferences.setSelectedMirrorId(appContext, mirror.id);
                updateResult = KiluxTermuxMirrorAptUpdater.update(TermuxConstants.TERMUX_PREFIX_DIR);
            }
            final KiluxTermuxMirrorAptUpdater.Result finalUpdateResult = updateResult;
            mMainHandler.post(() -> onMirrorApplied(appContext, mirror, applyResult, finalUpdateResult));
        }, "kilux-termux-mirror").start();
    }

    private void onMirrorApplied(Context appContext, KiluxTermuxMirror mirror,
                                 KiluxTermuxMirrorInstaller.Result result,
                                 KiluxTermuxMirrorAptUpdater.Result updateResult) {
        mApplying = false;

        Activity activity = getActivity();
        if (activity == null || activity.isFinishing()) return;
        buildPreferences();

        if (result.success) {
            Toast.makeText(appContext,
                appContext.getString(R.string.termux_mirror_switched, mirror.displayName),
                Toast.LENGTH_LONG).show();
            if (updateResult != null) {
                if (updateResult.success) {
                    Toast.makeText(appContext, R.string.termux_mirror_update_success,
                        Toast.LENGTH_SHORT).show();
                } else {
                    showUpdateFailedDialog(activity, appContext, updateResult);
                }
            }
            return;
        }

        StringBuilder message = new StringBuilder();
        for (String error : result.errors) {
            if (message.length() > 0) message.append('\n');
            message.append(error);
        }
        if (message.length() == 0) {
            message.append(appContext.getString(R.string.termux_mirror_failed_unknown_reason));
        }
        if (result.restoredPreviousSources) {
            message.append("\n\n").append(appContext.getString(R.string.termux_mirror_previous_sources_restored));
        }

        new AlertDialog.Builder(activity)
            .setTitle(R.string.termux_mirror_failed_title)
            .setMessage(message.toString())
            .setPositiveButton(android.R.string.ok, null)
            .show();
    }

    private void showUpdateFailedDialog(Activity activity, Context appContext,
                                        KiluxTermuxMirrorAptUpdater.Result updateResult) {
        String error = updateResult.error != null
            ? updateResult.error
            : appContext.getString(R.string.termux_mirror_failed_unknown_reason);
        String tail = updateResult.tail(1500);
        String message = tail.isEmpty() ? error
            : appContext.getString(R.string.termux_mirror_update_failed_message, error, tail);

        new AlertDialog.Builder(activity)
            .setTitle(R.string.termux_mirror_update_failed_title)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .show();
    }

}
