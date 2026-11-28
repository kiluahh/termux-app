package com.termux.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;

import com.termux.BuildConfig;

import java.time.LocalDate;
import java.time.ZonedDateTime;

/**
 * 桌面图标轮换：20 张表情图各对应一个 activity-alias，每天本地时间 00:01 切到下一张。
 *
 * <p>Android 不允许直接改 application icon，只能启用/禁用一个带 MAIN/LAUNCHER 的
 * alias。这里只保留一个 alias 为 enabled，其余 disabled；切换时先启用目标 alias，
 * 再禁用其余，避免出现“一个图标都没有”的空档。
 *
 * <p>第一次装上后从 01 乖巧开始，之后按 02、03…20 循环。日期以首次运行那天为
 * base day，因此中间隔了几天再打开也会跳到当天该显示的那一张。
 */
final class KiluxIconRotation {

    static final int COUNT = 20;
    static final String ACTION_TICK = "com.termux.app.action.ICON_TICK";

    /** 仅用于日志/文档，顺序必须和 activity-alias 一致。 */
    static final String[] LABELS = {
        "乖巧", "无语", "微笑", "平淡", "伤心",
        "嘿嘿笑", "平淡2", "吃惊", "不情愿", "十字眼",
        "愤怒", "嘴巴卡住", "流口水", "目瞪口呆", "憋笑/害羞",
        "晕", "流泪", "委屈", "发呆", "香肠嘴",
    };

    private static final String TAG = "KiluxIconRotation";
    private static final String PREFS = "kilux_icons";
    private static final String KEY_BASE_DAY = "base_day";
    private static final String KEY_APPLIED_DAY = "applied_day";
    private static final String KEY_APPLIED_INDEX = "applied_index";
    private static final String KEY_APPLIED_VERSION = "applied_version";
    private static final int ALARM_REQUEST = 0x4b49; // "KI"
    private static final Object LOCK = new Object();

    private static final String[] ALIASES = new String[COUNT];

    static {
        for (int i = 0; i < COUNT; i += 1) {
            ALIASES[i] = BuildConfig.APPLICATION_ID + ".app.launcher.Icon"
                + (i < 9 ? "0" : "") + (i + 1);
        }
    }

    private KiluxIconRotation() {
    }

    static String aliasFor(int index) {
        if (index < 0 || index >= COUNT) {
            throw new IllegalArgumentException("icon index out of range: " + index);
        }
        return ALIASES[index];
    }

    /** 首次运行是第 0 张，之后按自然日递增；日期回拨也能安全回绕。 */
    static int indexFor(long baseDay, long day) {
        return (int) Math.floorMod(day - baseDay, (long) COUNT);
    }

    /**
     * 下一次切换时间：本地明天 00:01。加一分钟是为了避开 00:00 附近的
     * alarm 提前触发以及“刚跨日但日期还没稳定”的边界。
     */
    static long nextTickMillis(ZonedDateTime now) {
        return now.toLocalDate()
            .plusDays(1)
            .atStartOfDay(now.getZone())
            .plusMinutes(1)
            .toInstant()
            .toEpochMilli();
    }

    /** 后台同步，供 Activity 启动时调用；不阻塞 UI。 */
    static void syncAndSchedule(Context context) {
        Context app = context.getApplicationContext();
        new Thread(() -> {
            try {
                syncNow(app);
                schedule(app);
            } catch (Throwable error) {
                Log.w(TAG, "cannot rotate launcher icon", error);
            }
        }, "kilux-icon-sync").start();
    }

    /** 按今天应显示的序号启用一个 alias，其余全部禁用。 */
    static void syncNow(Context context) {
        Context app = context.getApplicationContext();
        synchronized (LOCK) {
            long today = LocalDate.now().toEpochDay();
            SharedPreferences prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            long baseDay = prefs.getLong(KEY_BASE_DAY, Long.MIN_VALUE);
            if (baseDay == Long.MIN_VALUE) {
                baseDay = today;
                prefs.edit().putLong(KEY_BASE_DAY, baseDay).apply();
            }
            int index = indexFor(baseDay, today);
            int version = BuildConfig.VERSION_CODE;
            if (prefs.getLong(KEY_APPLIED_DAY, Long.MIN_VALUE) == today
                && prefs.getInt(KEY_APPLIED_INDEX, -1) == index
                && prefs.getInt(KEY_APPLIED_VERSION, -1) == version) {
                return;
            }
            applyAlias(app, index);
            prefs.edit()
                .putLong(KEY_APPLIED_DAY, today)
                .putInt(KEY_APPLIED_INDEX, index)
                .putInt(KEY_APPLIED_VERSION, version)
                .apply();
            Log.i(TAG, "launcher icon " + (index + 1) + "/" + COUNT + " " + LABELS[index]);
        }
    }

    private static void applyAlias(Context context, int index) {
        PackageManager manager = context.getPackageManager();
        // Enable the target first: there must never be a moment with no launcher entry.
        manager.setComponentEnabledSetting(
            new ComponentName(context, aliasFor(index)),
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP);
        for (int i = 0; i < COUNT; i += 1) {
            if (i == index) continue;
            manager.setComponentEnabledSetting(
                new ComponentName(context, aliasFor(i)),
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP);
        }
    }

    /** 排下一次 00:01 的本地闹钟；不用精确闹钟权限，Doze 下允许唤醒。 */
    static void schedule(Context context) {
        AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarms == null) return;
        Intent intent = new Intent(context, KiluxIconAlarmReceiver.class)
            .setAction(ACTION_TICK);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pending = PendingIntent.getBroadcast(
            context, ALARM_REQUEST, intent, flags);
        long at = nextTickMillis(ZonedDateTime.now());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending);
        } else {
            alarms.set(AlarmManager.RTC_WAKEUP, at, pending);
        }
    }
}
