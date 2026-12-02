# Termux 系统权限汇总

日期：2026-12-02
对应版本：2026.12.02.10（Android 16 / API 36 模拟器实测）

`targetSdkVersion=28`，所以运行时权限和 Android 13+ 的通知权限要分开处理。
下面只列当前 Manifest 真正声明的权限，不把系统签名权限伪装成可授予。

## 核心

| 权限 | 用途 | 处理方式 |
|---|---|---|
| `READ_EXTERNAL_STORAGE` / `WRITE_EXTERNAL_STORAGE` | Android 10 及以下的共享存储 | 运行时请求 |
| `MANAGE_EXTERNAL_STORAGE` | Android 11+ 的共享存储、`~/storage`、ZIP 导出 | 跳“所有文件访问”系统页；授权后 `~/storage/downloads` 可写 |
| `POST_NOTIFICATIONS` | Android 13+ 通知 | 首次创建通知时由系统提示 |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | 降低后台终端被系统杀掉 | 系统对话框 |
| `SYSTEM_ALERT_WINDOW` | 后台终端悬浮窗、Claude Code 安装流程 | 系统设置页 |

## Termux:API（按需请求）

| 权限 | 用途 |
|---|---|
| `CAMERA` | `termux-camera-photo` 等 |
| `RECORD_AUDIO` | `termux-microphone-record` |
| `READ_CONTACTS` | `termux-contact-list` |
| `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION` | `termux-location` |
| `ACCESS_BACKGROUND_LOCATION` | 后台定位；单独跳应用设置 |
| `READ_PHONE_STATE` / `CALL_PHONE` | 电话状态、拨号 |
| `READ_CALL_LOG` | `termux-call-log` |
| `READ_SMS` / `SEND_SMS` | `termux-sms-list` / `termux-sms-send` |
| `BODY_SENSORS` | `termux-sensor` 身体传感器 |

## 特殊访问

| 能力 | 权限/入口 |
|---|---|
| 使用情况访问 | `PACKAGE_USAGE_STATS` → `ACTION_USAGE_ACCESS_SETTINGS` |
| 通知监听 | `BIND_NOTIFICATION_LISTENER_SERVICE` → `ACTION_NOTIFICATION_LISTENER_SETTINGS` |
| 修改系统设置 | `WRITE_SETTINGS` → `ACTION_MANAGE_WRITE_SETTINGS` |
| 安装未知应用 | `REQUEST_INSTALL_PACKAGES` → `ACTION_MANAGE_UNKNOWN_APP_SOURCES` |

## 安装即授予（不逐项弹窗）

`INTERNET`、`ACCESS_NETWORK_STATE`、`ACCESS_WIFI_STATE`、`CHANGE_WIFI_STATE`、
`WAKE_LOCK`、`VIBRATE`、`FOREGROUND_SERVICE`、`RECEIVE_BOOT_COMPLETED`、
`NFC`、`TRANSMIT_IR`、`SET_WALLPAPER`、`USE_BIOMETRIC`、`USE_FINGERPRINT`、
`REQUEST_DELETE_PACKAGES`、`com.android.alarm.permission.SET_ALARM`。

## 普通 App 无法授予

| 权限 | 限制 |
|---|---|
| `READ_LOGS` | 系统应用或 adb 授权 |
| `DUMP` | 系统应用或 adb 授权 |
| `WRITE_SECURE_SETTINGS` | 仅 adb/root |
| `READ_PRIVILEGED_PHONE_STATE` | 仅系统签名应用 |
| `com.termux.permission.RUN_COMMAND` | 给外部调用方用的自定义危险权限，不是自身申请项 |

## 实测结论

- 首次启动直接进入终端；bootstrap 解压完成后出现 `$` 提示符。
- 核心权限逐项可授予；拒绝不崩溃。
- “所有文件访问”授权后，文件管理器可浏览 `/sdcard`，app 进程可写 `/sdcard/Download`。
