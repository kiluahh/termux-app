package com.termux.app;

import android.content.Context;

import com.termux.BuildConfig;
import com.termux.R;

/** The single place UI code reads the app version from. */
final class KiluxVersion {

    private KiluxVersion() {
    }

    static String name() {
        return BuildConfig.VERSION_NAME;
    }

    /** Localized version row; the only string that knows the label and placeholder. */
    static String label(Context context) {
        return context.getString(R.string.kilux_current_version, name());
    }
}
