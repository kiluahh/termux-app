# Kilux 新手引导：权限与 DeepSeek 密钥

日期：2026-11-28
状态：已实施，模拟器验证通过（2026.11.28.31）

## 目标

首次启动 Kilux 时展示一个原生中文引导，完成两件事：

1. 汇总并申请当前 Manifest 中**可授予**的系统权限；核心权限逐项说明，Termux:API 敏感权限放在可选高级页。
2. 提供可跳过的 DeepSeek API 密钥输入，完成引导后自动写入本机 `~/.kilux/providers.json`。

不伪造无法授予的权限，不引入 DSH 插件/工作流等无关范围。

## 权限清单（实现依据）

### 核心（引导第 2 步）

| 项 | 权限/机制 | 说明 |
|---|---|---|
| 存储 | `READ/WRITE_EXTERNAL_STORAGE`；API 30+ 必要时 `MANAGE_EXTERNAL_STORAGE` | `~/storage`、文件工具、ZIP 导出 |
| 通知 | `POST_NOTIFICATIONS`（Manifest 新增） | targetSdk 28 不能直接请求运行时权限；API 33+ 跳应用通知设置，由用户打开总开关 |
| 电池优化 | `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` + 系统对话框 | 后台内核不被杀 |
| 悬浮窗 | `SYSTEM_ALERT_WINDOW` + `ACTION_MANAGE_OVERLAY_PERMISSION` | 后台终端 |

### 高级（引导第 3 步，可跳过）

运行时权限，逐项或“全部允许”：

- `CAMERA`
- `RECORD_AUDIO`
- `READ_CONTACTS`
- `ACCESS_FINE_LOCATION` + `ACCESS_COARSE_LOCATION`
- `ACCESS_BACKGROUND_LOCATION`（前台定位之后单独处理）
- `READ_PHONE_STATE`
- `CALL_PHONE`
- `READ_CALL_LOG`
- `READ_SMS`
- `SEND_SMS`
- `BODY_SENSORS`

特殊访问，逐项跳系统设置并回读状态：

- 使用情况访问 `PACKAGE_USAGE_STATS`
- 通知监听 `BIND_NOTIFICATION_LISTENER_SERVICE`
- 修改系统设置 `WRITE_SETTINGS`
- 安装未知应用 `REQUEST_INSTALL_PACKAGES`

### 安装即授予（只说明，不逐项占位）

网络、Wi‑Fi 状态、唤醒锁、振动、前台服务、开机启动、NFC、壁纸、闹钟、安装/删除包等。

### 不可由普通 App 授予（只说明）

`READ_LOGS`、`DUMP`、`WRITE_SECURE_SETTINGS`、`READ_PRIVILEGED_PHONE_STATE` 需要 adb/root/系统签名。引导不提供假按钮。

## 页面与交互

新增 `KiluxOnboardingActivity`，4 步，单页滚动，无 ViewPager：

1. **欢迎**：图标、标题、三句说明、“开始设置”。
2. **核心权限**：四行状态 + 操作按钮；底部“继续”。未授权只提示风险，不阻断。
3. **高级能力**：运行时权限列表 + “全部允许”；特殊访问列表；可折叠“系统限制”；底部“继续”。
4. **DeepSeek 密钥**：密码输入、显示/隐藏、获取密钥链接、“保存并完成”与“暂时跳过”。不联网校验。

顶部：返回箭头 + 4 个进度点。底部主按钮固定。系统栏跟随深浅色。

权限行状态：

- `已允许`：绿色状态点或对勾，按钮隐藏。
- `未允许`：按钮“允许”。
- `需系统设置`：按钮“去设置”。
- `系统限制`：灰字说明，无操作。
- 永久拒绝：按钮“去设置”，跳 `ACTION_APPLICATION_DETAILS_SETTINGS`。

所有权限拒绝都不阻塞进入主界面。

## 密钥与首次启动

- 独立 SharedPreferences `kilux_onboarding`：
  - `done`：引导完成标记。
  - `pending_deepseek_key`：待应用密钥。
- 完成引导：非空密钥写入 `pending_deepseek_key`，空值清除；随后 `done=true`。
- `KiluxAgentActivity` 在 `loadToken` 成功后调用 `applyPendingOnboardingKey()`：
  1. `GET /v1/providers`；
  2. 有 `deepseek` → `PATCH /v1/providers/deepseek`，body `{"apiKey":...}`；
  3. 无 → `POST /v1/providers`，body `{"id":"deepseek","apiKey":...}`；
  4. 成功清除 `pending_deepseek_key`；失败保留，下次启动重试。
- 密钥只存应用私有 SharedPreferences，成功后立即删除；不打日志、不回显。
- 首次启动门禁：`KiluxAgentActivity.onCreate` 检测 `done`，未完成则启动引导并 `finish()`；完成引导后启动主界面。
- 现有安装升级后也会看到一次；设置→通用设置新增“新手引导 / 权限与 API 密钥”入口，可重看。从设置进入时完成后返回设置。
- 中途返回不标记完成、不保存密钥。

## 代码边界

| 文件 | 职责 |
|---|---|
| `KiluxOnboardingActivity.java` | 4 步流程、权限回调、密钥输入、完成 |
| `KiluxPermissionCatalog.java` | 权限分组、标题/说明、权限数组、设置 Intent、状态查询、拒绝判断 |
| `KiluxOnboardingStore.java` | 完成标记、待应用密钥 |
| `activity_kilux_onboarding.xml` | 顶部栏、进度点、内容 ScrollView、底部按钮骨架 |
| `KiluxAgentActivity.java` | 首次启动拦截、应用待处理密钥 |
| `KiluxSettingsActivity.java` | 设置入口 |
| `AndroidManifest.xml` | 注册引导 Activity，补 `POST_NOTIFICATIONS` |

复用 `KiluxFormKit`、`kilux_*` 颜色、现有 drawable。不新增依赖，不改 Rust 内核。

## 错误与边界

- 内核未启动/端口未开：密钥保留，下次重试；不影响进入主界面。
- 内核拒绝密钥：保留待应用值，日志记录（不含密钥）。
- 权限设置页返回：`onResume` 刷新所有行。
- 旋转/分屏：声明 `configChanges`，保留当前步骤和密钥输入。
- 权限被永久拒绝：跳应用详情设置，不重复弹窗。
- 后台定位：API 30+ 只能去系统设置，不直接请求。
- 通知权限在 targetSdk 28 下不能直接弹运行时对话框；已在 Android 16 模拟器验证应用通知设置可打开、返回后状态刷新。

## 验收

- 全新安装/清除数据：首次启动进入引导；完成后进入主界面；第二次启动不再出现。
- 设置入口可重开；从设置完成返回设置。
- 核心权限逐项可授予；拒绝不崩溃；永久拒绝能跳设置。
- 高级“全部允许”触发运行时权限；特殊访问返回后状态更新。
- 输入 DeepSeek 密钥完成引导后，`~/.kilux/providers.json` 出现密钥；首次对话可用；跳过不写入。
- 深色、浅色、横屏、返回栈、系统栏颜色正常。
- `assembleDebug` 通过，版本号自动递增，模拟器安装实测；Rust 157 个测试不受影响。
