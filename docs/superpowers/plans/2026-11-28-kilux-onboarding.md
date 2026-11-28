# Kilux Onboarding Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** 首次启动展示 4 步原生引导，申请可授予的系统权限，并可选保存 DeepSeek API 密钥。

**Architecture:** 独立 `KiluxOnboardingActivity` 承载流程；`KiluxPermissionCatalog` 统一定义/查询权限；`KiluxOnboardingStore` 保存完成标记与待应用密钥；主界面在引导未完成时拦截启动，内核就绪后通过现有 providers API 应用密钥。

**Tech Stack:** Java 8, AppCompat, Android SDK min 21 / target 28 / compile 36, SharedPreferences, 现有 kilux-agent `/v1/providers` API。

---

## 文件结构

- Create `super-termux/apps/android/app/src/main/java/com/termux/app/KiluxOnboardingStore.java`
- Create `super-termux/apps/android/app/src/main/java/com/termux/app/KiluxPermissionCatalog.java`
- Create `super-termux/apps/android/app/src/main/java/com/termux/app/KiluxOnboardingActivity.java`
- Create `super-termux/apps/android/app/src/main/res/layout/activity_kilux_onboarding.xml`
- Create test `super-termux/apps/android/app/src/test/java/com/termux/app/KiluxPermissionCatalogTest.java`
- Modify `KiluxAgentActivity.java` (gate + apply pending key)
- Modify `KiluxSettingsActivity.java` (entry row)
- Modify `AndroidManifest.xml` (activity + POST_NOTIFICATIONS)

---

### Task 1: 引导状态存储

**Files:**
- Create: `super-termux/apps/android/app/src/main/java/com/termux/app/KiluxOnboardingStore.java`
- Test: `super-termux/apps/android/app/src/test/java/com/termux/app/KiluxOnboardingStoreTest.java`

- [x] **Step 1: 写失败测试**

```java
package com.termux.app;

import android.content.Context;

import org.junit.After;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

@RunWith(RobolectricTestRunner.class)
public class KiluxOnboardingStoreTest {
    private final Context context = RuntimeEnvironment.getApplication();

    @After public void clean() {
        KiluxOnboardingStore.resetForTests(context);
    }

    @Test public void doneDefaultsFalseAndPersists() {
        Assert.assertFalse(KiluxOnboardingStore.isDone(context));
        KiluxOnboardingStore.markDone(context);
        Assert.assertTrue(KiluxOnboardingStore.isDone(context));
    }

    @Test public void pendingKeyIsTrimmedAndClearable() {
        KiluxOnboardingStore.setPendingDeepSeekKey(context, "  sk-test  ");
        Assert.assertEquals("sk-test", KiluxOnboardingStore.pendingDeepSeekKey(context));
        KiluxOnboardingStore.clearPendingDeepSeekKey(context);
        Assert.assertEquals("", KiluxOnboardingStore.pendingDeepSeekKey(context));
    }
}
```

- [x] **Step 2: 运行确认失败**

Run: `cd super-termux && ./gradlew :app:testDebugUnitTest --tests com.termux.app.KiluxOnboardingStoreTest --offline`
Expected: FAIL，找不到 `KiluxOnboardingStore`。

- [x] **Step 3: 实现存储类**

```java
package com.termux.app;

import android.content.Context;
import android.content.SharedPreferences;

final class KiluxOnboardingStore {
    private static final String FILE = "kilux_onboarding";
    private static final String DONE = "done";
    private static final String PENDING_KEY = "pending_deepseek_key";

    private KiluxOnboardingStore() {}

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
        if (value.isEmpty()) clearPendingDeepSeekKey(context);
        else prefs(context).edit().putString(PENDING_KEY, value).apply();
    }

    static void clearPendingDeepSeekKey(Context context) {
        prefs(context).edit().remove(PENDING_KEY).apply();
    }

    static void resetForTests(Context context) {
        prefs(context).edit().clear().commit();
    }
}
```

- [x] **Step 4: 跑测试**

Run: `cd super-termux && ./gradlew :app:testDebugUnitTest --tests com.termux.app.KiluxOnboardingStoreTest --offline`
Expected: PASS。

---

### Task 2: 权限目录与状态

**Files:**
- Create: `super-termux/apps/android/app/src/main/java/com/termux/app/KiluxPermissionCatalog.java`
- Test: `super-termux/apps/android/app/src/test/java/com/termux/app/KiluxPermissionCatalogTest.java`

- [x] **Step 1: 写权限定义测试**

```java
package com.termux.app;

import android.Manifest;

import org.junit.Assert;
import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public class KiluxPermissionCatalogTest {
    @Test public void coreCoversStorageNotificationBatteryOverlay() {
        Set<String> ids = new HashSet<>();
        for (KiluxPermissionCatalog.Item item : KiluxPermissionCatalog.core()) ids.add(item.id);
        Assert.assertEquals(new HashSet<>(Arrays.asList(
            "storage", "notifications", "battery", "overlay")), ids);
    }

    @Test public void advancedRuntimeNeverContainsSpecialOrBackgroundLocation() {
        Set<String> names = new HashSet<>();
        for (KiluxPermissionCatalog.Item item : KiluxPermissionCatalog.advancedRuntime()) {
            names.addAll(Arrays.asList(item.permissions));
        }
        Assert.assertTrue(names.contains(Manifest.permission.CAMERA));
        Assert.assertTrue(names.contains(Manifest.permission.RECORD_AUDIO));
        Assert.assertFalse(names.contains(Manifest.permission.ACCESS_BACKGROUND_LOCATION));
        Assert.assertFalse(names.contains(Manifest.permission.PACKAGE_USAGE_STATS));
        Assert.assertFalse(names.contains(Manifest.permission.WRITE_SETTINGS));
    }

    @Test public void blockedPermissionsAreNotRequestable() {
        Set<String> names = new HashSet<>();
        for (KiluxPermissionCatalog.Item item : KiluxPermissionCatalog.advancedRuntime()) {
            names.addAll(Arrays.asList(item.permissions));
        }
        Assert.assertFalse(names.contains(Manifest.permission.READ_LOGS));
        Assert.assertFalse(names.contains(Manifest.permission.DUMP));
        Assert.assertFalse(names.contains(Manifest.permission.WRITE_SECURE_SETTINGS));
        Assert.assertFalse(names.contains(Manifest.permission.READ_PRIVILEGED_PHONE_STATE));
    }
}
```

- [x] **Step 2: 运行确认失败**

Run: `cd super-termux && ./gradlew :app:testDebugUnitTest --tests com.termux.app.KiluxPermissionCatalogTest --offline`
Expected: FAIL，找不到 `KiluxPermissionCatalog`。

- [x] **Step 3: 实现目录与状态查询**

实现 `Item`（`id/title/detail/kind/permissions`）、`Kind`（`RUNTIME/SPECIAL/BLOCKED`）、`core()`、`advancedRuntime()`、`advancedSpecial()`、`blocked()`、`allAdvancedRuntimePermissions()`、`isGranted(Context,Item)`、`isPermanentlyDenied(Activity,Item)`、`settingsIntent(Context,Item)`、`storageGranted(Context)`、`requestStorage` 所需常量。

关键规则：
- 核心：`storage` 在 API 30+ 用 `Environment.isExternalStorageManager()`，低版本查 `WRITE_EXTERNAL_STORAGE`；`notifications` 在 API <33 视为已允许；`battery` 查 `PowerManager.isIgnoringBatteryOptimizations`；`overlay` 查 `Settings.canDrawOverlays`。
- 高级 runtime：相机、麦克风、通讯录、前台定位、电话、通话记录、短信、身体传感器；不含后台定位与任何特殊权限。
- 特殊：后台定位、使用情况、通知监听、修改系统设置、安装未知应用。
- 系统限制：`READ_LOGS`、`DUMP`、`WRITE_SECURE_SETTINGS`、`READ_PRIVILEGED_PHONE_STATE`。

- [x] **Step 4: 跑测试**

Run: `cd super-termux && ./gradlew :app:testDebugUnitTest --tests com.termux.app.KiluxPermissionCatalogTest --offline`
Expected: PASS。

---

### Task 3: 引导界面骨架与四个步骤

**Files:**
- Create: `super-termux/apps/android/app/src/main/res/layout/activity_kilux_onboarding.xml`
- Create: `super-termux/apps/android/app/src/main/java/com/termux/app/KiluxOnboardingActivity.java`

- [x] **Step 1: 写布局**

根 `LinearLayout`：`fitsSystemWindows`、`@color/kilux_page`、垂直。顶部 52dp 行（返回按钮、4 个进度点 `kilux_onboarding_dots`）；`ScrollView` 权重 1、内部 `LinearLayout id=kilux_onboarding_content`；底部 64dp 区（`TextView kilux_onboarding_skip` 与 `TextView kilux_onboarding_primary`）。

- [x] **Step 2: 实现 Activity 流程**

```java
public final class KiluxOnboardingActivity extends AppCompatActivity {
    static final String EXTRA_FIRST_RUN = "first_run";
    private static final int STEP_COUNT = 4;
    private int step;
    private EditText keyInput;
    private TextView skip;
    private TextView primary;

    @Override protected void onCreate(Bundle state) {
        KiluxTheme.apply(this);
        super.onCreate(state);
        setContentView(R.layout.activity_kilux_onboarding);
        // bind, back, primary, skip; showStep(0)
    }
}
```

- [x] **Step 3: 实现四个页面**

`renderWelcome()`、`renderCore()`、`renderAdvanced()`、`renderKey()`。用 `KiluxFormKit.card/text/primaryButton/outlineButton/hint` 建行。第 3 步底部“继续”，第 4 步主按钮“保存并完成”、次按钮“暂时跳过”。返回：`step>0` 上一步，否则 `finish()`。

- [x] **Step 4: 完成逻辑**

`finishOnboarding()`：
```java
String key = keyInput == null ? "" : keyInput.getText().toString().trim();
KiluxOnboardingStore.setPendingDeepSeekKey(this, key);
if (KiluxPermissionCatalog.storageGranted(this)) {
    TermuxInstaller.setupStorageSymlinks(this);
}
KiluxOnboardingStore.markDone(this);
if (getIntent().getBooleanExtra(EXTRA_FIRST_RUN, false)) {
    startActivity(new Intent(this, KiluxAgentActivity.class));
}
finish();
```

- [x] **Step 5: 编译**

Run: `cd super-termux && ./gradlew :app:compileDebugJavaWithJavac --offline`
Expected: BUILD SUCCESSFUL。

---

### Task 4: 权限按钮与系统设置跳转

**Files:**
- Modify: `KiluxOnboardingActivity.java`
- Modify: `KiluxPermissionCatalog.java`

- [x] **Step 1: 核心权限操作**

- 存储：API 30+ 跳 `ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION`；低版本 `requestPermissions(WRITE_EXTERNAL_STORAGE)`。
- 通知：API 33+ 请求 `POST_NOTIFICATIONS`；否则状态已允许。
- 电池：`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` + `package:`。
- 悬浮窗：`ACTION_MANAGE_OVERLAY_PERMISSION` + `package:`。

- [x] **Step 2: 高级运行时权限**

`Item` 按钮请求自身权限；“全部允许”合并所有缺失运行时权限，排除后台定位。`onRequestPermissionsResult` 后 `markAsked()` 并重绘当前页。永久拒绝的按钮改“去设置”，跳 `ACTION_APPLICATION_DETAILS_SETTINGS`。

- [x] **Step 3: 特殊访问**

后台定位、使用情况、通知监听、修改系统设置、安装未知应用分别跳对应设置页；`onResume` 重绘当前页。跳转失败 `Toast`，不崩溃。

- [x] **Step 4: 编译并手测**

Run: `cd super-termux && ./gradlew :app:compileDebugJavaWithJavac --offline`
Expected: BUILD SUCCESSFUL。

---

### Task 5: 首次启动门禁与密钥应用

**Files:**
- Modify: `KiluxAgentActivity.java`
- Modify: `KiluxSettingsActivity.java`
- Modify: `AndroidManifest.xml`

- [x] **Step 1: 主界面门禁**

`KiluxAgentActivity.onCreate` 在 `super.onCreate` 后、`setContentView` 前：

```java
if (!KiluxOnboardingStore.isDone(this)) {
    startActivity(new Intent(this, KiluxOnboardingActivity.class)
        .putExtra(KiluxOnboardingActivity.EXTRA_FIRST_RUN, true));
    finish();
    return;
}
```

- [x] **Step 2: 应用待处理密钥**

`resume()` 的 `listSessions` 成功回调里调用 `applyPendingDeepSeekKey()`：

```java
private void applyPendingDeepSeekKey() {
    String key = KiluxOnboardingStore.pendingDeepSeekKey(this);
    if (key.isEmpty()) return;
    client.providers(new KiluxClient.Callback<KiluxClient.ProvidersSnapshot>() {
        @Override public void onResult(KiluxClient.ProvidersSnapshot snapshot) {
            boolean exists = false;
            for (KiluxClient.ProviderInfo provider : snapshot.providers) {
                if ("deepseek".equals(provider.id)) { exists = true; break; }
            }
            KiluxClient.Callback<KiluxClient.ProviderInfo> done =
                new KiluxClient.Callback<KiluxClient.ProviderInfo>() {
                    @Override public void onResult(KiluxClient.ProviderInfo value) {
                        KiluxOnboardingStore.clearPendingDeepSeekKey(KiluxAgentActivity.this);
                        toast("DeepSeek 密钥已保存");
                    }
                    @Override public void onError(String message) {
                        Logger.logWarn(LOG_TAG, "apply onboarding key failed: " + message);
                    }
                };
            try {
                JSONObject body = new JSONObject().put("apiKey", key);
                if (exists) client.updateProvider("deepseek", body, done);
                else client.createProvider(body.put("id", "deepseek"), done);
            } catch (org.json.JSONException error) {
                Logger.logWarn(LOG_TAG, "apply onboarding key: " + error.getMessage());
            }
        }
        @Override public void onError(String message) {
            Logger.logWarn(LOG_TAG, "providers for onboarding key failed: " + message);
        }
    });
}
```

- [x] **Step 3: 设置入口**

`buildGeneral()` 在“权限”行之后添加：

```java
addRow(section, selectorRow("新手引导",
    "重新查看权限与 DeepSeek API 密钥", "打开",
    control -> startActivity(new Intent(this, KiluxOnboardingActivity.class))));
```

- [x] **Step 4: Manifest**

增加 `POST_NOTIFICATIONS`；注册 `KiluxOnboardingActivity`（`exported=false`，现有 NoActionBar 主题，`configChanges` 同其他 Kilux Activity）。

- [x] **Step 5: 编译**

Run: `cd super-termux && ./gradlew :app:assembleDebug --offline`
Expected: BUILD SUCCESSFUL。

---

### Task 6: 设备验收与文档

**Files:**
- Modify: `docs/agent/native-ui-parity.md`
- Modify: `docs/agent/kilux-agent.md`

- [x] **Step 1: 安装并清数据**

```bash
cd super-termux
adb -s emulator-5554 install -r apps/android/app/build/outputs/apk/debug/termux-app_apt-android-7-debug_x86_64.apk
adb -s emulator-5554 shell pm clear com.termux
adb -s emulator-5554 shell am start -n com.termux/com.termux.app.KiluxAgentActivity
```

- [x] **Step 2: 验收引导**

逐项检查：4 步、核心权限状态、高级“全部允许”、特殊设置返回刷新、密钥显示/隐藏与跳过、深色/横屏、返回栈。

- [x] **Step 3: 验收密钥落盘**

填写测试密钥完成引导，进入主界面后：

```bash
adb -s emulator-5554 shell run-as com.termux cat files/home/.kilux/providers.json
```

Expected: `deepseek` 条目含测试密钥；`kilux_onboarding` 中 `pending_deepseek_key` 已清空。

- [x] **Step 4: 回归**

- 跳过密钥路径：不写 `providers.json`，主界面正常。
- 设置入口重开：完成后返回设置。
- 第二次启动：不再出现引导。
- `cd kilux-agent && cargo test`：157 passed, 1 ignored。

- [x] **Step 5: 更新文档与版本**

记录引导流程、权限矩阵、密钥应用时机、无法授予权限说明；构建脚本自动递增版本并同步内核资产。
