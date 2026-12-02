# 构建、测试与安装

## 前置条件

- JDK 17 或 21
- Android SDK：compileSdk 36、build-tools
- NDK：`29.0.14206865`（默认路径 `apps/android/local.properties` 指向本机 SDK）

`minSdk 21` / `targetSdk 28`；APK 包名 `com.termux`。

## 一键命令

从仓库根执行：

```bash
# 1) 更新版本号（可选；只构建验证时用 KILUX_NO_VERSION_BUMP=1）
./version.sh -m "本次改动摘要"

# 2) 构建 Debug APK
scripts/build-android.sh assembleDebug

# 3) 交付时同时出 Debug 和 Release（同版本号）
KILUX_NO_VERSION_BUMP=1 scripts/build-android.sh assembleDebug assembleRelease
```

产物：

```text
apps/android/app/build/outputs/apk/debug/termux-app_apt-android-7-debug_<abi>.apk
apps/android/app/build/outputs/apk/release/termux-app_apt-android-7-release_<abi>.apk
```

不 bump 版本、只验证构建：

```bash
KILUX_NO_VERSION_BUMP=1 scripts/build-android.sh assembleDebug --offline
```

## 测试

```bash
# Android 单测
scripts/test.sh
```

只跑 Android 单测：

```bash
cd apps/android
GRADLE_USER_HOME=../../.build/gradle-home \
ANDROID_USER_HOME=../../.build/android-home \
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 \
./gradlew :app:testDebugUnitTest --offline
```

## 安装到模拟器

```bash
APK=$(ls apps/android/app/build/outputs/apk/debug/*x86_64*.apk | head -1)
adb -s emulator-5554 install -r "$APK"
adb -s emulator-5554 shell am force-stop com.termux
adb -s emulator-5554 shell am start -n com.termux/com.termux.app.TermuxActivity
```

首次启动会解压 bootstrap，装好后即可 `pkg install`。

## 版本号

`version.sh` 是唯一入口：

```bash
./version.sh --dry-run
./version.sh -m "summary"
```

它会更新：

- `apps/android/app/build.gradle` 的 `versionName` / `versionCode`
- `changelogs/YYYY.MM.DD.N.md`

不要手工改这两处。

## 常见问题

- **Gradle 找不到 SDK**：检查 `apps/android/local.properties` 的 `sdk.dir`。
- **NDK 构建失败**：确认 `ndkVersion` 对应的 NDK 已安装，且 `local.properties` 的
  `ndk.dir` 指向它。
- **启动后不是终端**：检查 `AndroidManifest.xml` 中 `TermuxActivity` 的
  `MAIN`/`LAUNCHER` intent-filter 是否还在。
