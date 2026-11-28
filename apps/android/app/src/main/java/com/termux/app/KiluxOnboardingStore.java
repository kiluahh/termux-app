package com.termux.app;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 新手引导的持久状态：是否完成、待应用的 DeepSeek 密钥。
 *
 * <p>密钥只在应用私有目录里短暂停留；主界面把它写入本机 providers.json 后立即删除。
 */
final class KiluxOnboardingStore {

    private static final String FILE = "kilux_onboarding";
    private static final String DONE = "done";
    private static final String PENDING_KEY = "pending_deepseek_key";

    private KiluxOnboardingStore() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    static boolean isDone(Context context) {
        return prefs(context).getBoolean(DONE, false);
    }

    static void markDone(Context context) {
        prefs(context).edit().putBoolean(DONE, true).apply();
    }

    static String pendingDeepSeekKey(Context context) {
        return prefs(context).getString(PENDING_KEY, "").trim();
    }

    static void setPendingDeepSeekKey(Context context, String key) {
        String value = key == null ? "" : key.trim();
        if (value.isEmpty()) {
            clearPendingDeepSeekKey(context);
        } else {
            prefs(context).edit().putString(PENDING_KEY, value).apply();
        }
    }

    static void clearPendingDeepSeekKey(Context context) {
        prefs(context).edit().remove(PENDING_KEY).apply();
    }

    /** 只给单元测试清理用；正式流程不会调用。 */
    static void resetForTests(Context context) {
        prefs(context).edit().clear().commit();
    }
}
