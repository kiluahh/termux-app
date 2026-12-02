package com.termux.app;

import android.content.Context;
import android.content.SharedPreferences;

/** Kilux 的本地界面偏好（目前只有浅色/深色/跟随系统）。 */
final class KiluxPrefs {

    private static final String FILE = "kilux_settings";

    /** light / dark / system。 */
    static final String APPEARANCE = "appearance";

    private KiluxPrefs() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    static String get(Context context, String key, String fallback) {
        return prefs(context).getString(key, fallback);
    }

    static void put(Context context, String key, String value) {
        prefs(context).edit().putString(key, value).apply();
    }
}
