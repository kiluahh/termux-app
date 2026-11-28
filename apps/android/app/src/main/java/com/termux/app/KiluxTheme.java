package com.termux.app;

import android.app.Activity;
import android.content.Context;

import androidx.appcompat.app.AppCompatDelegate;

/**
 * 外观偏好（浅色 / 深色 / 跟随系统）落到 AppCompat 的夜间模式上。
 *
 * <p>颜色本身在 {@code values/kilux_colors.xml} 与 {@code values-night/kilux_colors.xml}
 * 两套里，取值来自 DSH design-platform 的浅色与深色令牌，所以切换夜间模式即可整屏换肤。
 */
final class KiluxTheme {

    private KiluxTheme() {
    }

    /** 按偏好设置全局夜间模式；在 Activity 的 onCreate（super 之前也可）调用。 */
    static void apply(Activity activity) {
        int mode = modeFor(appearanceName(activity));
        if (AppCompatDelegate.getDefaultNightMode() != mode) {
            AppCompatDelegate.setDefaultNightMode(mode);
        }
    }

    /** Kilux 外观偏好的 Termux NightMode 名称：true / false / system。 */
    static String appearanceName(Context context) {
        switch (KiluxPrefs.get(context, KiluxPrefs.APPEARANCE, "system")) {
            case "light":
                return "false";
            case "dark":
                return "true";
            default:
                return "system";
        }
    }

    private static int modeFor(String name) {
        switch (name) {
            case "false":
                return AppCompatDelegate.MODE_NIGHT_NO;
            case "true":
                return AppCompatDelegate.MODE_NIGHT_YES;
            default:
                return AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        }
    }
}
