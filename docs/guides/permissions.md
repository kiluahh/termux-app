# Kilux 系统权限汇总

日期：2026-11-28
对应版本：2026.11.28.34（Android 16 / API 36 模拟器实测）

`targetSdkVersion=28`，所以运行时权限和 Android 13+ 的通知权限要分开处理。
下面只列当前 Manifest 真正声明的权限，不把系统签名权限伪装成可授予。

## 核心（新手引导第 2 步）

| 权限 | 用途 | 引导中的处理 |
|---|---|---|
| `READ_EXTERNAL_STORAGE` / `WRITE_EXTERNAL_STORAGE` | Android 10 及以下的共享存储 | 运行时请求 |
| `MANAGE_EXTERNAL_STORAGE` | Android 11+ 的共享存储、`~/storage`、ZIP 导出 | 跳“所有文件访问”系统页；实测授权后 `~/storage/downloads` 可写 |
| `POST_NOTIFICATIONS` | Android 13+ 通知 | targetSdk 28 不能直接请求，跳应用通知设置；返回刷新状态 |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | 降低后台内核被系统杀掉 | 系统对话框 |
| `SYSTEM_ALERT_WINDOW` | 后台终端悬浮窗 | 系统设置页 |

## 高级（新手引导第 3 步，可跳过）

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

## 特殊访问（新手引导第 3 步）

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

## 普通 App 无法授予（引导只说明）

| 权限 | 限制 |
|---|---|
| `READ_LOGS` | 系统应用或 adb 授权 |
| `DUMP` | 系统应用或 adb 授权 |
| `WRITE_SECURE_SETTINGS` | 仅 adb/root |
| `READ_PRIVILEGED_PHONE_STATE` | 仅系统签名应用 |
| `com.termux.permission.RUN_COMMAND` | 给外部调用方用的自定义危险权限，不是自身申请项 |

## 实测结论

- 全新安装/清除引导标记后进入四步引导；完成或跳过密钥后进入主界面，第二次启动不再出现。
- 核心权限逐项可授予；拒绝不崩溃；特殊页返回后刷新，滚动位置保留。
- “全部允许”能连续触发相机、定位、麦克风、通话记录、通讯录、电话、短信、身体传感器对话框。
- 所有文件访问授权后，实际 app 进程写 `/sdcard/Download` 成功。
- 引导完成标记为 `done=true`；未填密钥时 `providers.json` 不出现 `apiKey`，日志没有测试密钥。
