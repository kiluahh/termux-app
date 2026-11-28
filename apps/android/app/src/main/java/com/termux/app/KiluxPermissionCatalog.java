package com.termux.app;

import android.Manifest;
import android.app.Activity;
import android.app.AppOpsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.PowerManager;
import android.os.Process;
import android.provider.Settings;

import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 新手引导的权限目录：把 Manifest 里的权限按“核心 / 高级 / 特殊访问 / 系统限制”分组，
 * 并集中处理每一组的状态查询和系统设置入口。
 *
 * <p>只列普通 App 真能申请或跳设置开启的权限；READ_LOGS、DUMP、
 * WRITE_SECURE_SETTINGS、READ_PRIVILEGED_PHONE_STATE 属于系统签名/特权权限，
 * 只放进 {@link #blocked()} 作为说明。
 */
final class KiluxPermissionCatalog {

    enum Kind { CORE, RUNTIME, SPECIAL, BLOCKED }

    static final class Item {
        final String id;
        final String title;
        final String detail;
        final Kind kind;
        final String[] permissions;

        Item(String id, String title, String detail, Kind kind, String... permissions) {
            this.id = id;
            this.title = title;
            this.detail = detail;
            this.kind = kind;
            this.permissions = permissions;
        }
    }

    private KiluxPermissionCatalog() {
    }

    static List<Item> core() {
        return Arrays.asList(
            new Item("storage", "存储与文件",
                "让 Agent 读写共享目录、导出 ZIP，并建立 ~/storage 链接。",
                Kind.CORE, Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE),
            new Item("notifications", "通知",
                "内核在后台运行时显示常驻通知，任务结束后提醒你。",
                Kind.CORE, Manifest.permission.POST_NOTIFICATIONS),
            new Item("battery", "电池优化",
                "把 Kilux 加入不受限制名单，降低后台内核被系统杀掉的概率。",
                Kind.SPECIAL),
            new Item("overlay", "悬浮窗",
                "后台终端需要显示在其他应用上层；不授权不影响普通对话。",
                Kind.SPECIAL)
        );
    }

    static List<Item> advancedRuntime() {
        return Arrays.asList(
            new Item("camera", "相机",
                "供 termux-camera-photo 等命令拍照。",
                Kind.RUNTIME, Manifest.permission.CAMERA),
            new Item("microphone", "麦克风",
                "供 termux-microphone-record 录音。",
                Kind.RUNTIME, Manifest.permission.RECORD_AUDIO),
            new Item("contacts", "通讯录",
                "供 termux-contact-list 读取联系人。",
                Kind.RUNTIME, Manifest.permission.READ_CONTACTS),
            new Item("location", "定位",
                "供 termux-location 获取当前位置。",
                Kind.RUNTIME, Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION),
            new Item("phone", "电话",
                "读取电话状态并拨打号码。",
                Kind.RUNTIME, Manifest.permission.READ_PHONE_STATE,
                Manifest.permission.CALL_PHONE),
            new Item("call_log", "通话记录",
                "供 termux-call-log 读取通话记录。",
                Kind.RUNTIME, Manifest.permission.READ_CALL_LOG),
            new Item("sms", "短信",
                "供 termux-sms-list / termux-sms-send 读取和发送短信。",
                Kind.RUNTIME, Manifest.permission.READ_SMS,
                Manifest.permission.SEND_SMS),
            new Item("sensors", "身体传感器",
                "供 termux-sensor 读取心率等身体传感器。",
                Kind.RUNTIME, Manifest.permission.BODY_SENSORS)
        );
    }

    static List<Item> advancedSpecial() {
        return Arrays.asList(
            new Item("background_location", "后台定位",
                "锁屏或切到后台后仍允许定位；需要先允许前台定位。",
                Kind.SPECIAL, Manifest.permission.ACCESS_BACKGROUND_LOCATION),
            new Item("usage", "使用情况访问",
                "供 termux-usage-stats 读取应用使用统计。",
                Kind.SPECIAL),
            new Item("notification_listener", "通知监听",
                "供 termux-notification-list 读取通知。",
                Kind.SPECIAL),
            new Item("write_settings", "修改系统设置",
                "供 termux-settings 修改亮度、音量等系统设置。",
                Kind.SPECIAL),
            new Item("install_unknown", "安装未知应用",
                "仅在通过终端安装 APK 时需要。",
                Kind.SPECIAL)
        );
    }

    static List<Item> blocked() {
        return Arrays.asList(
            new Item("read_logs", "读取系统日志",
                "READ_LOGS 只对系统应用或 adb 授权开放。", Kind.BLOCKED),
            new Item("dump", "诊断转储",
                "DUMP 只对系统应用或 adb 授权开放。", Kind.BLOCKED),
            new Item("secure_settings", "写入安全设置",
                "WRITE_SECURE_SETTINGS 只能由 adb/root 授予。", Kind.BLOCKED),
            new Item("privileged_phone", "特权电话状态",
                "READ_PRIVILEGED_PHONE_STATE 只对系统签名应用开放。", Kind.BLOCKED)
        );
    }

    static String[] allAdvancedRuntimePermissions() {
        List<String> names = new ArrayList<>();
        for (Item item : advancedRuntime()) names.addAll(Arrays.asList(item.permissions));
        return names.toArray(new String[0]);
    }

    static boolean isGranted(Context context, Item item) {
        switch (item.id) {
            case "storage":
                return storageGranted(context);
            case "notifications":
                return notificationGranted(context);
            case "battery":
                return batteryOptimizationIgnored(context);
            case "overlay":
                return overlayGranted(context);
            case "background_location":
                return backgroundLocationGranted(context);
            case "usage":
                return usageAccessGranted(context);
            case "notification_listener":
                return notificationListenerGranted(context);
            case "write_settings":
                return writeSettingsGranted(context);
            case "install_unknown":
                return installUnknownGranted(context);
            default:
                return runtimeGranted(context, item.permissions);
        }
    }

    /** 运行时权限是否可直接弹系统对话框；特殊访问返回 false。 */
    static boolean isRuntimeRequest(Item item) {
        if (item.permissions.length == 0) return false;
        if ("background_location".equals(item.id)) return false;
        // targetSdk 28 的 App 不能直接请求 POST_NOTIFICATIONS；target<33 时系统
        // 在首次创建通知渠道时才提示，所以这里统一走应用通知设置。
        if ("notifications".equals(item.id)) return false;
        if ("storage".equals(item.id) && Build.VERSION.SDK_INT >= 30) return false;
        return true;
    }

    static boolean storageGranted(Context context) {
        if (Build.VERSION.SDK_INT >= 30) {
            return Environment.isExternalStorageManager();
        }
        return runtimeGranted(context, new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE});
    }

    static boolean notificationGranted(Context context) {
        if (Build.VERSION.SDK_INT < 33) return true;
        return runtimeGranted(context, new String[]{Manifest.permission.POST_NOTIFICATIONS});
    }

    static boolean batteryOptimizationIgnored(Context context) {
        if (Build.VERSION.SDK_INT < 23) return true;
        PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        return power != null && power.isIgnoringBatteryOptimizations(context.getPackageName());
    }

    static boolean overlayGranted(Context context) {
        if (Build.VERSION.SDK_INT < 23) return true;
        return Settings.canDrawOverlays(context);
    }

    /** 新手引导是否该主动弹出悬浮窗授权页。 */
    static boolean shouldRequestOverlay(int sdkInt, boolean granted, boolean alreadyAsked) {
        if (sdkInt < Build.VERSION_CODES.M) return false;
        return !granted && !alreadyAsked;
    }

    static boolean backgroundLocationGranted(Context context) {
        if (Build.VERSION.SDK_INT < 29) return true;
        return runtimeGranted(context, new String[]{Manifest.permission.ACCESS_BACKGROUND_LOCATION});
    }

    static boolean usageAccessGranted(Context context) {
        AppOpsManager appOps = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
        if (appOps == null) return false;
        int mode = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(), context.getPackageName());
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    static boolean notificationListenerGranted(Context context) {
        return NotificationManagerCompat.getEnabledListenerPackages(context)
            .contains(context.getPackageName());
    }

    static boolean writeSettingsGranted(Context context) {
        if (Build.VERSION.SDK_INT < 23) return true;
        return Settings.System.canWrite(context);
    }

    static boolean installUnknownGranted(Context context) {
        if (Build.VERSION.SDK_INT < 26) return true;
        return context.getPackageManager().canRequestPackageInstalls();
    }

    static boolean runtimeGranted(Context context, String[] permissions) {
        for (String permission : permissions) {
            if (ContextCompat.checkSelfPermission(context, permission)
                != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }
        return true;
    }

    /**
     * 是否应该改跳应用详情：之前申请过、现在仍未授权，而且系统不再展示理由。
     * 首次申请前 shouldShowRequestPermissionRationale 也返回 false，所以调用方必须传 asked。
     */
    static boolean shouldOpenAppSettings(Activity activity, Item item, boolean asked) {
        if (Build.VERSION.SDK_INT < 23) return false;
        if (!asked || isGranted(activity, item) || !isRuntimeRequest(item)) return false;
        for (String permission : item.permissions) {
            if (activity.shouldShowRequestPermissionRationale(permission)) return false;
        }
        return true;
    }

    static Intent settingsIntent(Context context, Item item) {
        switch (item.id) {
            case "storage":
                if (Build.VERSION.SDK_INT >= 30) {
                    Intent allFiles = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                    allFiles.setData(Uri.parse("package:" + context.getPackageName()));
                    return allFiles;
                }
                return appDetails(context);
            case "battery":
                if (Build.VERSION.SDK_INT < 23) return appDetails(context);
                Intent battery = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                battery.setData(Uri.parse("package:" + context.getPackageName()));
                return battery;
            case "overlay":
                if (Build.VERSION.SDK_INT < 23) return appDetails(context);
                Intent overlay = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION);
                overlay.setData(Uri.parse("package:" + context.getPackageName()));
                return overlay;
            case "notifications":
                if (Build.VERSION.SDK_INT >= 26) {
                    Intent notifications = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                    notifications.putExtra("android.provider.extra.APP_PACKAGE",
                        context.getPackageName());
                    return notifications;
                }
                return appDetails(context);
            case "background_location":
                return appDetails(context);
            case "usage":
                return new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
            case "notification_listener":
                return new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
            case "write_settings":
                if (Build.VERSION.SDK_INT >= 23) {
                    Intent write = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS);
                    write.setData(Uri.parse("package:" + context.getPackageName()));
                    return write;
                }
                return appDetails(context);
            case "install_unknown":
                if (Build.VERSION.SDK_INT >= 26) {
                    Intent install = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES);
                    install.setData(Uri.parse("package:" + context.getPackageName()));
                    return install;
                }
                return appDetails(context);
            default:
                return appDetails(context);
        }
    }

    static Intent appDetails(Context context) {
        Intent details = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
        details.setData(Uri.parse("package:" + context.getPackageName()));
        return details;
    }
}
