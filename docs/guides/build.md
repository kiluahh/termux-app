# 构建、测试与安装

日期：2026-11-28
适用版本：2026.11.28.34

## 前置条件

- JDK 17 或 21
- Android SDK：compileSdk 36、build-tools
- NDK：`29.0.14206865`（默认路径 `apps/android/local.properties` 指向本机 SDK）
- Rust：`x86_64-linux-android` 与 `aarch64-linux-android` target
- 本机工具链默认放在工作区 `.toolchain/`：`cargo`、`rustup`、NDK、Gradle home

`minSdk 21` / `targetSdk 28`；APK 包名 `com.termux`。

## 一键命令

从仓库根执行：

```bash
# 1) 更新版本号（可选；只构建验证时用 KILUX_NO_VERSION_BUMP=1）
./version.sh -m "本次改动摘要"

# 2) 交叉编译内核，写入 apps/android assets
scripts/build-kilux-agent.sh

# 3) 构建 Debug APK
scripts/build-android.sh assembleDebug
```

产物：

```text
apps/android/app/build/outputs/apk/debug/termux-app_apt-android-7-debug_<abi>.apk
```

只构建模拟器 ABI：

```bash
KILUX_TARGETS=x86_64-linux-android scripts/build-kilux-agent.sh
```

不 bump 版本、只验证构建：

```bash
KILUX_NO_VERSION_BUMP=1 scripts/build-android.sh assembleDebug --offline
```

## 测试

```bash
# Rust 全部单测
(cd crates/kilux-agent && cargo test)

# Rust + Android 单测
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
adb -s emulator-5554 shell am start -n com.termux/com.termux.app.KiluxAgentActivity
```

首次启动会解压 bootstrap 和内核资源到 `$HOME/.kilux/`。确认内核：

```bash
adb -s emulator-5554 shell 'run-as com.termux ls -l files/.kilux/kilux-agent'
adb -s emulator-5554 shell 'run-as com.termux cat files/.kilux/VERSION'
adb -s emulator-5554 shell 'ps -A | grep kilux-agent || true'
```

## 内核单独运行

```bash
cd crates/kilux-agent
cargo run -- doctor
cargo run -- serve --port 7878
cargo run -- run --yes "看看当前目录"
```

HTTP 服务第一次启动会写 `~/.kilux/token`；所有 `/v1` 请求需要
`Authorization: Bearer <token>`。

## 版本号

`version.sh` 是唯一入口：

```bash
./version.sh --dry-run
./version.sh -m "summary"
```

它会同时更新：

- `apps/android/app/build.gradle` 的 `versionName` / `versionCode`
- `apps/android/app/src/main/assets/kilux/VERSION`
- `changelogs/YYYY.MM.DD.N.md`

不要手工改这三处，否则 APK 与 assets 的 VERSION 可能不一致。

## 常见问题

- **Gradle 找不到 SDK**：检查 `apps/android/local.properties` 的 `sdk.dir`。
- **NDK 链接失败**：检查 `crates/kilux-agent/.cargo/config.toml` 的 linker 路径，或设置
  `KILUX_TOOLCHAIN` 后重新运行 `scripts/build-kilux-agent.sh`。
- **APK 里是旧内核**：先运行 `scripts/build-kilux-agent.sh`，再构建 APK；确认
  `assets/kilux/<abi>/kilux-agent` 的时间戳。
- **模拟器上内核没起来**：查看 `adb logcat` 中 `KiluxAssets` / `kilux-agent` 行，确认
  `$HOME/.kilux/kilux-agent` 可执行。
