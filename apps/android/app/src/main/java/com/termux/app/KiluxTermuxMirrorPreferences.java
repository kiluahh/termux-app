package com.termux.app;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Persists the Termux mirror chosen in the terminal settings screen.
 *
 * <p>The id of the selected {@link KiluxTermuxMirror} is stored in a dedicated shared preferences
 * file so that the settings screen can show the current choice across restarts. The sources.list
 * remains the source of truth: if the user changes the mirror from the terminal (for example with
 * {@code termux-change-repo}), {@link #resolveEffectiveMirror(Context, KiluxTermuxMirror)} prefers
 * the detected mirror.
 */
public final class KiluxTermuxMirrorPreferences {

    static final String PREFERENCES_NAME = "kilux_termux_mirror";
    static final String KEY_SELECTED_MIRROR_ID = "selected_mirror_id";

    private KiluxTermuxMirrorPreferences() {
    }

    private static SharedPreferences preferences(Context context) {
        if (context == null) return null;
        return context.getApplicationContext()
            .getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE);
    }

    /** Returns the stored mirror id, or {@code null} if the user never picked one. */
    public static String getSelectedMirrorId(Context context) {
        SharedPreferences preferences = preferences(context);
        if (preferences == null) return null;
        return preferences.getString(KEY_SELECTED_MIRROR_ID, null);
    }

    /** Returns the stored mirror, or {@code null} if none or no longer in the catalog. */
    public static KiluxTermuxMirror getSelectedMirror(Context context) {
        return KiluxTermuxMirrors.findById(getSelectedMirrorId(context));
    }

    /** Stores the id of the chosen mirror. Passing {@code null} clears the selection. */
    public static void setSelectedMirrorId(Context context, String mirrorId) {
        SharedPreferences preferences = preferences(context);
        if (preferences == null) return;
        SharedPreferences.Editor editor = preferences.edit();
        if (mirrorId == null) {
            editor.remove(KEY_SELECTED_MIRROR_ID);
        } else {
            editor.putString(KEY_SELECTED_MIRROR_ID, mirrorId);
        }
        editor.apply();
    }

    public static void clearSelectedMirror(Context context) {
        setSelectedMirrorId(context, null);
    }

    /** Stored selection if there is one, otherwise the default official mirror. */
    public static KiluxTermuxMirror getEffectiveMirror(Context context) {
        KiluxTermuxMirror selected = getSelectedMirror(context);
        return selected != null ? selected : KiluxTermuxMirrors.defaultMirror();
    }

    /**
     * The mirror that is actually in effect: the one detected in sources.list when it is known,
     * otherwise the stored selection, otherwise the default official mirror.
     */
    public static KiluxTermuxMirror resolveEffectiveMirror(Context context, KiluxTermuxMirror detectedMirror) {
        if (detectedMirror != null) return detectedMirror;
        return getEffectiveMirror(context);
    }

}
