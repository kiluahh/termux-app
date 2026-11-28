# Kilux monorepo 合并与目录整理实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把 `agent-demo` 合并进 `super-termux`，把原 `kiluxd` 改名为 `kilux-agent`，并按现代 monorepo 结构整理 Android、Rust、文档、工具和脚本。

**Architecture:** 以 `apps/android`（Android 主工程）、`crates/kilux-agent`（Rust 内核）、`apps/kilux-agent-web`（浏览器调试前端）为三个产品单元；`docs/`、`tools/`、`scripts/` 作为共享层；`third_party/dsh-termux` 原样保留。所有生成物不删除，有标准位置的留在标准位置，其余移到 `.build/legacy/`。

**Tech Stack:** Java/AppCompat/Gradle、Rust 2021/Cargo/axum、Bash、Android SDK 36/NDK 29、Node/npm（仅 UI 调试工具）。

---

### Task 1: 确认备份

**Files:**
- Backup: `/home/kilua/Programming/agent-termux-backups/2026-11-28-pre-monorepo/`

- [x] **Step 1: 复制三项内容和两份报告**

```bash
cp -a agent-demo super-termux docs /home/kilua/Programming/agent-termux-backups/2026-11-28-pre-monorepo/
cp -a DSH-Termux-代码分析报告.md DSH-Termux-已验证实现记录.md \
  /home/kilua/Programming/agent-termux-backups/2026-11-28-pre-monorepo/
```

Expected: 备份目录包含三项和两份报告。

- [x] **Step 2: 校验文件数与大小**

```bash
find agent-demo -type f | wc -l
find /home/kilua/Programming/agent-termux-backups/2026-11-28-pre-monorepo/agent-demo -type f | wc -l
```

Expected: `agent-demo` 17,688 个文件；`super-termux` 121,846 个文件（备份开始后新增设计文档，源目录多 1 个）；`docs` 4 个文件。

- [x] **Step 3: 抽查关键文件校验和**

```bash
sha256sum agent-demo/kiluxd/Cargo.toml \
  /home/kilua/Programming/agent-termux-backups/2026-11-28-pre-monorepo/agent-demo/kiluxd/Cargo.toml
```

Expected: 两行哈希一致。

---

### Task 2: 建立新骨架并迁移顶层目录

**Files:**
- Move: `super-termux/kilux-app-main/` → `super-termux/apps/android/`
- Move: `super-termux/dsh-termux/` → `super-termux/third_party/dsh-termux/`
- Move: `super-termux/preview/` → `super-termux/assets/preview/`

- [x] **Step 1: 创建目录**

```bash
cd /home/kilua/Programming/agent-termux/super-termux
mkdir -p apps crates third_party docs/agent docs/architecture docs/guides docs/reference
mkdir -p docs/superpowers assets/preview tools/demo tools/ui-capture tools/termux scripts
```

- [x] **Step 2: 移动 Android 工程、安装器和预览图**

```bash
cd /home/kilua/Programming/agent-termux/super-termux
mv kilux-app-main apps/android
mv dsh-termux third_party/dsh-termux
[ -d preview ] && mv preview assets/preview
```

Expected: `apps/android/`, `third_party/dsh-termux/`, `assets/preview/` 存在，旧路径消失。

- [x] **Step 3: 验证 Android 工程完整**

```bash
test -f apps/android/settings.gradle
test -f apps/android/app/build.gradle
test -f apps/android/gradlew
find apps/android -maxdepth 1 -type d -printf '%f\n' | sort
```

Expected: 能看到 `app`、`termux-shared`、`terminal-emulator`、`terminal-view`、`termux-api` 五个模块目录。

---

### Task 3: 迁移 Rust 内核并改名为 kilux-agent

**Files:**
- Move: `agent-demo/kiluxd/` → `super-termux/crates/kilux-agent/`
- Modify: `crates/kilux-agent/Cargo.toml`
- Modify: `crates/kilux-agent/src/**` 中的 `kiluxd` 文案
- Modify: `crates/kilux-agent/Cargo.lock`

- [x] **Step 1: 移动整个 crate（含 target 缓存）**

```bash
cd /home/kilua/Programming/agent-termux
mv agent-demo/kiluxd super-termux/crates/kilux-agent
```

Expected: `super-termux/crates/kilux-agent/target/` 仍然存在。

- [x] **Step 2: 改 package 和二进制名**

```toml
[package]
name = "kilux-agent"
version = "0.1.0"
edition = "2021"
description = "Kilux personal agent (DeepSeek-only, Termux/Android)"
license = "MIT"

[[bin]]
name = "kilux-agent"
path = "src/main.rs"
```

- [x] **Step 3: 改 Rust 源内的名称**

```bash
cd /home/kilua/Programming/agent-termux/super-termux/crates/kilux-agent
grep -RIl --exclude-dir=target 'kilux-agent' src Cargo.toml .cargo | \
  xargs -r perl -0pi -e 's/kilux-agent/kilux-agent/g'
```

Expected: `src/main.rs` 的 `#[command(name = "kilux-agent")]`、User-Agent、日志前缀全部更新。

- [x] **Step 4: 更新 Cargo.lock 并编译**

```bash
cd /home/kilua/Programming/agent-termux/super-termux/crates/kilux-agent
CARGO_HOME=/home/kilua/Programming/agent-termux/.toolchain/cargo \
RUSTUP_HOME=/home/kilua/Programming/agent-termux/.toolchain/rustup \
PATH=/home/kilua/Programming/agent-termux/.toolchain/cargo/bin:$PATH \
cargo test --offline
```

Expected: `157 passed; 0 failed; 1 ignored`，`Cargo.lock` 中包名为 `kilux-agent`。

---

### Task 4: 迁移 web、文档、工具和生成物

**Files:**
- Move: `apps/kilux-agent-web/` → `apps/kilux-agent-web/`
- Move: `apps/kilux-agent-web/tools/` → `tools/ui-capture/web/`
- Move: `docs/reference/kilux-agent-ui/` → `docs/reference/kilux-agent-ui/`
- Move: `docs/reference/kilux-agent-ui/jsdom/` → `.build/legacy/web-ref/jsdom/`
- Move: `docs/agent/` → `docs/agent/`
- Move: `tools/demo/` → `tools/demo/`
- Move: `tools/ui-capture/scripts/` → `tools/ui-capture/scripts/` + `tools/termux/`
- Move: `vitest/` → `tools/ui-capture/vitest/`
- Move: `.build/legacy/out/` → `.build/legacy/.build/legacy/out/`
- Move: `README.md` → `crates/kilux-agent/README.md`

- [x] **Step 1: 移动 web 前端和工具**

```bash
cd /home/kilua/Programming/agent-termux
mv web super-termux/apps/kilux-agent-web
mv super-termux/apps/kilux-agent-web/tools super-termux/tools/ui-capture/web
mv vitest super-termux/tools/ui-capture/vitest
mkdir -p super-termux/tools/ui-capture/scripts super-termux/tools/termux
mv tools/ui-capture/scripts/termux-emulator-smoke.sh super-termux/tools/termux/
mv tools/ui-capture/scripts/* super-termux/tools/ui-capture/scripts/
mv demo super-termux/tools/demo
mv docs super-termux/docs/agent
mv README.md super-termux/crates/kilux-agent/README.md
```

- [x] **Step 2: 分离截图参考和 jsdom 生成物**

```bash
cd /home/kilua/Programming/agent-termux
mkdir -p super-termux/docs/reference/kilux-agent-ui
mv super-termux/apps/kilux-agent-docs/reference/kilux-agent-ui/* super-termux/docs/reference/kilux-agent-ui/
rmdir super-termux/apps/kilux-agent-web/ref
mkdir -p super-termux/.build/legacy/web-ref
mv super-termux/docs/reference/kilux-agent-ui/jsdom super-termux/.build/legacy/web-ref/jsdom
mv out super-termux/.build/legacy/out
```

Expected: 前端目录只剩 `index.html`、`app.js`、`style.css`、`preview.png`；截图在 docs/reference；jsdom 在 legacy。

- [x] **Step 3: 清理空目录**

```bash
cd /home/kilua/Programming/agent-termux
rmdir agent-demo 2>/dev/null || find agent-demo -maxdepth 2 -print
```

Expected: `` 不存在，或只剩需要人工确认的文件。

---

### Task 5: Android 使用新二进制名

**Files:**
- Modify: `apps/android/app/src/main/java/com/termux/app/KiluxAssets.java`
- Modify: `apps/android/app/src/main/java/com/termux/app/KiluxAgentActivity.java`
- Modify: `apps/android/app/src/main/java/com/termux/app/*.java`（`kilux-agent` 文案）
- Modify: `apps/android/app/src/main/res/values/strings.xml`
- Move: 旧 assets `kilux-agent` → `.build/legacy/old-assets/`

- [x] **Step 1: 改二进制路径和 assets 路径**

```java
static final String AGENT_BINARY_PATH = AGENT_DIR + "/kilux-agent";
copyFile(context.getAssets(), "kilux/" + abiDir() + "/kilux-agent", binary);
```

- [x] **Step 2: 批量更新 Java 与字符串中的产品名**

```bash
cd /home/kilua/Programming/agent-termux/super-termux/apps/android/app/src/main
grep -RIl --include='*.java' --include='*.xml' 'kilux-agent' java res | \
  xargs -r perl -0pi -e 's/kilux-agent/kilux-agent/g'
```

Expected: 用户可见错误、日志、注释不再出现 `kilux-agent`。

- [x] **Step 3: 移除旧 assets 二进制**

```bash
cd /home/kilua/Programming/agent-termux/super-termux
mkdir -p .build/legacy/old-assets
mv apps/android/app/src/main/assets/kilux/x86_64/kilux-agent .build/legacy/old-assets/ 2>/dev/null || true
mv apps/android/app/src/main/assets/kilux/arm64-v8a/kilux-agent .build/legacy/old-assets/ 2>/dev/null || true
```

Expected: `assets/kilux/*/kilux-agent` 不存在；旧文件已保留到 legacy。

---

### Task 6: 提升并更新构建脚本

**Files:**
- Create: `scripts/build-android.sh`（从 `.build/build-apk.sh` 迁移）
- Create: `scripts/build-kilux-agent.sh`
- Create: `scripts/test.sh`
- Modify: `version.sh`
- Modify: `.gitignore`

- [x] **Step 1: 迁移 Android 构建脚本**

```bash
cd /home/kilua/Programming/agent-termux/super-termux
cp .build/build-apk.sh scripts/build-android.sh
chmod +x scripts/build-android.sh
```

然后把脚本中的：

```bash
KERNEL_VERSION_FILE="$ROOT/apps/android/app/src/main/assets/kilux/VERSION"
cd "$ROOT/kilux-app-main"
```

改为：

```bash
KERNEL_VERSION_FILE="$ROOT/apps/android/app/src/main/assets/kilux/VERSION"
cd "$ROOT/apps/android"
```

- [x] **Step 2: 写内核交叉编译脚本**

```bash
#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CRATE="$ROOT/crates/kilux-agent"
TOOLCHAIN="${KILUX_TOOLCHAIN:-$ROOT/../.toolchain}"
export CARGO_HOME="${CARGO_HOME:-$TOOLCHAIN/cargo}"
export RUSTUP_HOME="${RUSTUP_HOME:-$TOOLCHAIN/rustup}"
export PATH="$CARGO_HOME/bin:$PATH"
TARGETS="${KILUX_TARGETS:-x86_64-linux-android aarch64-linux-android}"
for target in $TARGETS; do
  cargo build --manifest-path "$CRATE/Cargo.toml" --release --target "$target"
  case "$target" in
    x86_64-linux-android) abi=x86_64 ;;
    aarch64-linux-android) abi=arm64-v8a ;;
    *) echo "unsupported target: $target" >&2; exit 2 ;;
  esac
  install -Dm755 "$CRATE/target/$target/release/kilux-agent" \
    "$ROOT/apps/android/app/src/main/assets/kilux/$abi/kilux-agent"
done
```

- [x] **Step 3: 写统一测试脚本**

```bash
#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TOOLCHAIN="${KILUX_TOOLCHAIN:-$ROOT/../.toolchain}"
export CARGO_HOME="${CARGO_HOME:-$TOOLCHAIN/cargo}"
export RUSTUP_HOME="${RUSTUP_HOME:-$TOOLCHAIN/rustup}"
export PATH="$CARGO_HOME/bin:$PATH"
(cd "$ROOT/crates/kilux-agent" && cargo test --offline)
(cd "$ROOT/apps/android" && \
  GRADLE_USER_HOME="${GRADLE_USER_HOME:-$ROOT/.build/gradle-home}" \
  ANDROID_USER_HOME="${ANDROID_USER_HOME:-$ROOT/.build/android-home}" \
  JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk-amd64}" \
  ./gradlew :app:testDebugUnitTest --offline)
```

- [x] **Step 4: 更新 version.sh 的两处路径**

```bash
BUILD_GRADLE="apps/android/app/build.gradle"
KERNEL_VERSION_FILE="apps/android/app/src/main/assets/kilux/VERSION"
```

- [x] **Step 5: 更新 .gitignore**

追加：

```gitignore
# Rust / Node build outputs
/crates/kilux-agent/target/
/tools/ui-capture/**/node_modules/

# Local legacy artifacts (preserved, not tracked)
/.build/legacy/

# Independent upstream installer
/third_party/dsh-termux/
```

---

### Task 7: 文档、README、CLAUDE 和术语

**Files:**
- Move: 根 `docs/` 内容 → `super-termux/docs/`
- Modify: `README.md`
- Modify: `CLAUDE.md`
- Create: `docs/README.md`
- Create: `docs/architecture/repository.md`
- Modify: `docs/agent/**`
- Rename: `docs/agent/kilux-app.md` → `docs/agent/kilux-agent-frontend.md`
- Rename: `docs/agent/kiluxd-agent.md` → `docs/agent/kilux-agent.md`
- Rename: `docs/agent/kiluxd-v0.1-spec.md` → `docs/agent/kilux-agent-v0.1-spec.md`

- [x] **Step 1: 合并根 docs 和两份报告**

```bash
cd /home/kilua/Programming/agent-termux
mv docs/kilux-permissions.md super-termux/docs/guides/permissions.md
cp -a docs/superpowers/. super-termux/docs/superpowers/
cp -a DSH-Termux-代码分析报告.md DSH-Termux-已验证实现记录.md super-termux/docs/reference/
rm -rf docs
rm -f DSH-Termux-代码分析报告.md DSH-Termux-已验证实现记录.md
```

- [x] **Step 2: 重命名 agent 文档并统一称呼**

```bash
cd /home/kilua/Programming/agent-termux/super-termux/docs/agent
mv kilux-app.md kilux-agent-frontend.md
mv kiluxd-agent.md kilux-agent.md
mv kiluxd-v0.1-spec.md kilux-agent-v0.1-spec.md
mv dsh-ui-copy.md kilux-agent-frontend-notes.md
mv super-termux-integration.md integration.md
perl -0pi -e 's/kiluxd/kilux-agent/g' *.md
```

- [x] **Step 3: 更新 README 结构、截图路径和构建命令**

README 中：

```markdown
| `apps/android/` | Android 主工程：app、termux-shared、terminal-emulator、terminal-view、termux-api |
| `crates/kilux-agent/` | Rust Agent 内核 |
| `apps/kilux-agent-web/` | 浏览器调试前端 |
| `docs/` | 使用、架构、Agent、参考与计划 |
| `tools/` | 演示、UI 截图、模拟器 smoke test |
| `scripts/` | 构建与测试入口 |
```

截图路径：

```markdown
![主界面](assets/preview/main.png)
![常用符号页](assets/preview/symbols.png)
![抽屉侧边栏](assets/preview/sidebar.jpg)
![文件管理器](assets/preview/file-manager.jpg)
```

构建命令：

```bash
scripts/build-android.sh assembleDebug
scripts/build-kilux-agent.sh
scripts/test.sh
```

- [x] **Step 4: 更新 CLAUDE.md 的路径和名称**

把 `apps/android/` 全部替换为 `apps/android/`；`kilux-agent` 替换为 `kilux-agent`；
补充 monorepo 分层说明和 `scripts/` 入口。

- [x] **Step 5: 写 docs/README.md 与 docs/architecture/repository.md**

`docs/README.md` 索引：

```markdown
- 使用与构建：guides/build.md、guides/permissions.md
- 架构：architecture/repository.md
- Agent：agent/kilux-agent.md、agent/kilux-agent-frontend.md
- 参考：reference/kilux-agent-ui/、reference/DSH-Termux-*.md
- 计划：superpowers/specs/、superpowers/plans/
```

`docs/architecture/repository.md` 说明：

```text
apps/android  →  Android UI / Termux 运行时
crates/kilux-agent →  本机 HTTP/SSE 内核
apps/kilux-agent-web →  浏览器调试前端（非发布物）
tools/ →  开发期辅助，不进入 APK
third_party/dsh-termux →  独立安装器，不参与主构建
```

- [x] **Step 6: 批量修正文档中的旧路径**

迁移时已用受控替换完成；用下面的只读检查确认没有遗漏：

```bash
cd /home/kilua/Programming/agent-termux/super-termux
grep -RIn --exclude-dir=.git --exclude-dir=.build --exclude-dir=build   --exclude-dir=target --exclude-dir=node_modules --exclude-dir=changelogs   -E 'kilux-app-main|agent-demo|kiluxd'   apps crates tools scripts docs README.md CLAUDE.md version.sh | head -100
```

Expected: 只出现在本迁移计划、设计文档的“原路径”表、`.build/legacy` 路径和
“旧名字”说明中；运行代码里没有旧名。

---

### Task 8: 构建、测试、资产检查

**Files:**
- Build: `apps/android/app/build/outputs/apk/debug/*.apk`
- Test: `crates/kilux-agent/src/**`

- [x] **Step 1: 跑 Rust 测试**

```bash
cd /home/kilua/Programming/agent-termux/super-termux
CARGO_HOME=/home/kilua/Programming/agent-termux/.toolchain/cargo \
RUSTUP_HOME=/home/kilua/Programming/agent-termux/.toolchain/rustup \
PATH=/home/kilua/Programming/agent-termux/.toolchain/cargo/bin:$PATH \
cargo test --manifest-path crates/kilux-agent/Cargo.toml --offline
```

Expected: `157 passed; 0 failed; 1 ignored`。

- [x] **Step 2: 构建双 ABI 内核并检查资产**

```bash
cd /home/kilua/Programming/agent-termux/super-termux
KILUX_TOOLCHAIN=/home/kilua/Programming/agent-termux/.toolchain \
scripts/build-kilux-agent.sh
file apps/android/app/src/main/assets/kilux/x86_64/kilux-agent
file apps/android/app/src/main/assets/kilux/arm64-v8a/kilux-agent
```

Expected: 两个 ELF 分别为 x86-64 和 ARM aarch64；目录下没有旧 `kiluxd`。

- [x] **Step 3: 构建 APK（不额外 bump 版本）**

```bash
cd /home/kilua/Programming/agent-termux/super-termux
KILUX_NO_VERSION_BUMP=1 scripts/build-android.sh assembleDebug --offline
```

Expected: `BUILD SUCCESSFUL`，产物在 `apps/android/app/build/outputs/apk/debug/`。

- [x] **Step 4: 检查 APK 内资产**

```bash
cd /home/kilua/Programming/agent-termux/super-termux
APK=$(ls apps/android/app/build/outputs/apk/debug/*x86_64*.apk | head -1)
unzip -l "$APK" | grep 'assets/kilux/' | sort
unzip -l "$APK" | grep -q 'assets/kilux/x86_64/kilux-agent'
! unzip -l "$APK" | grep -q 'assets/kilux/x86_64/kiluxd'
```

Expected: 只有 `kilux-agent`，没有旧 `kiluxd`。

- [x] **Step 5: 跑 Android 单测**

```bash
cd /home/kilua/Programming/agent-termux/super-termux/apps/android
GRADLE_USER_HOME=../../.build/gradle-home \
ANDROID_USER_HOME=../../.build/android-home \
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 \
./gradlew :app:testDebugUnitTest --offline
```

Expected: `BUILD SUCCESSFUL`，9 tests。

---

### Task 9: 安装到模拟器并验证新内核

**Files:**
- Device: `emulator-5554`

- [x] **Step 1: 安装 APK**

```bash
cd /home/kilua/Programming/agent-termux/super-termux
APK=$(ls apps/android/app/build/outputs/apk/debug/*x86_64*.apk | head -1)
adb -s emulator-5554 install -r "$APK"
adb -s emulator-5554 shell am force-stop com.termux
adb -s emulator-5554 shell am start -n com.termux/com.termux.app.KiluxAgentActivity
```

- [x] **Step 2: 确认进程名和端口**

```bash
adb -s emulator-5554 shell 'ps -A | grep kilux-agent || true'
adb -s emulator-5554 shell 'cat /data/data/com.termux/files/home/.kilux/VERSION'
adb -s emulator-5554 shell 'run-as com.termux ls -l files/.kilux/kilux-agent'
```

Expected: 进程/文件为 `kilux-agent`，VERSION 与 APK 一致。

- [x] **Step 3: 检查日志**

```bash
adb -s emulator-5554 logcat -d -t 300 | grep -E 'kilux-agent|KiluxAssets|FATAL EXCEPTION|AndroidRuntime' | tail -60
```

Expected: 有 `kilux-agent serve` 启动记录，无 `FATAL EXCEPTION`。

---

### Task 10: 最终静态检查和清理

**Files:**
- All repo docs/scripts

- [x] **Step 1: 搜索旧路径和旧名称**

```bash
cd /home/kilua/Programming/agent-termux/super-termux
find apps crates tools scripts docs -type f \( -name '*.java' -o -name '*.xml' -o -name '*.rs' -o -name '*.md' -o -name '*.sh' -o -name '*.py' -o -name '*.ts' \) \
  -not -path '*/build/*' -not -path '*/target/*' -not -path '*/node_modules/*' -print0 | \
  xargs -0 grep -nE 'kilux-app-main|agent-demo|kiluxd' | head -100
```

Expected: 只允许出现在历史 changelog、备份、legacy 或明确的“历史名称”说明中。

- [x] **Step 2: 检查工作区根目录**

```bash
cd /home/kilua/Programming/agent-termux
ls -la
```

Expected: 不再有 `agent-demo/`、`docs/` 和两份根目录分析报告；`super-termux/` 内是新结构。

- [x] **Step 3: 更新计划勾选并记录结果**

把本计划所有步骤勾选为 `[x]`，在末尾追加实际测试输出摘要。


---

## 实际执行结果（2026-11-28）

- 版本：`2026.11.28.32`（versionCode `2026112832`），changelog `changelogs/2026.11.28.32.md`。
- Rust：`157 passed; 0 failed; 1 ignored`。
- Android：9 tests，0 failures，0 errors。
- 内核：x86_64 5,013,152 bytes；arm64-v8a 4,280,936 bytes；均为 NDK r29 ELF。
- APK：`apps/android/app/build/outputs/apk/debug/termux-app_apt-android-7-debug_x86_64.apk`，43M。
- APK assets：只有 `assets/kilux/{x86_64,arm64-v8a}/kilux-agent`，没有旧 `kiluxd`。
- 模拟器：`emulator-5554` 安装 .32 成功，`~/.kilux/kilux-agent` 可执行，端口 7878 监听，
  主界面正常，无 `FATAL EXCEPTION`。
- 备份：`/home/kilua/Programming/agent-termux-backups/2026-11-28-pre-monorepo/`，139,540 个文件，约 11G。
- Git：已 `git add -A`，旧路径显示为 rename；未提交。
