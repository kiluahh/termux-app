package com.termux.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * 触发图标轮换：每天的 IconTick、开机、改时间/时区、App 更新。
 *
 * <p>切换要调 PackageManager，放在 goAsync 的后台线程里做，避免占住
 * BroadcastReceiver 主线程；完成后 finish 释放进程。
 */
public final class KiluxIconAlarmReceiver extends BroadcastReceiver {

    private static final String TAG = "KiluxIconAlarm";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (!KiluxIconRotation.ACTION_TICK.equals(action)
            && !Intent.ACTION_BOOT_COMPLETED.equals(action)
            && !Intent.ACTION_TIME_CHANGED.equals(action)
            && !Intent.ACTION_TIMEZONE_CHANGED.equals(action)
            && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            return;
        }
        PendingResult pending = goAsync();
        Context app = context.getApplicationContext();
        new Thread(() -> {
            try {
                KiluxIconRotation.syncNow(app);
                KiluxIconRotation.schedule(app);
            } catch (Throwable error) {
                Log.w(TAG, "icon tick failed", error);
            } finally {
                pending.finish();
            }
        }, "kilux-icon-tick").start();
    }
}
