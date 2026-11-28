# Kilux

**Kilux** 是基于 [Termux](https://github.com/termux/termux-app) 0.118.0 的 Android 终端环境定制分支，合并了 `termux-api`，并内置文件管理器、带行号的文本编辑器、Claude Code 一键安装脚本，以及运行在本机的 **Kilux Agent**（Rust 内核 + 原生 Android 前端）。包管理、`pkg` 源与插件生态与原版 Termux 完全一致，可以继续 `pkg install` 任意软件包。

> 分支：`kilux-termux`　许可：GPLv3

## 下载

[![最新版本](https://img.shields.io/github/v/release/kiluahh/kilux?style=flat-square&label=%E6%9C%80%E6%96%B0%E7%89%88%E6%9C%AC)](https://github.com/kiluahh/kilux/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/kiluahh/kilux/total?style=flat-square&label=%E4%B8%8B%E8%BD%BD%E9%87%8F)](https://github.com/kiluahh/kilux/releases)
[![License](https://img.shields.io/badge/license-GPLv3-blue?style=flat-square)](apps/android/LICENSE.md)

**安装包在 [Releases](https://github.com/kiluahh/kilux/releases/latest)**，下载 `termux-app_apt-android-7-release_universal.apk` 直接安装即可（通用包，含 arm64-v8a / armeabi-v7a / x86 / x86_64 四种架构，无需 root）。

- 包名 `com.termux`，应用名 **Kilux**，最低 Android 5.0（API 21）
- 与原版 Termux / F-Droid 版包名相同但**签名不同**，两者不能共存，也无法覆盖安装；需要保留原版数据请先备份
- 首次启动会联网解压 bootstrap，装好即可 `pkg install` 任意软件包
- 同一签名的新版本可直接覆盖升级

## 截图

| 主界面 | 常用符号页 |
| --- | --- |
| ![主界面](assets/preview/main.png) | ![常用符号页](assets/preview/symbols.png) |

| 抽屉侧边栏 | 文件管理器 |
| --- | --- |
| ![侧边栏](assets/preview/sidebar.jpg) | ![文件管理器](assets/preview/file-manager.jpg) |

## 主要特性

- **20 张手绘表情图标**：桌面图标每天本地时间 00:01 自动轮换，20 天一轮（乖巧、无语、微笑、愤怒……）。原 Termux `>_` 图标保留，并在 Agent → 终端切换时以黑底放大显示，覆盖终端加载的卡顿。
- **长正文不逐 token 重绘**：SSE 正文在后台按批合并，一条 assistant 消息结束才一次性渲染；长回答不会持续触发 RecyclerView 重排。
- **尾页分页**：打开会话只加载最近两个完整 turn，列表顶部的「加载更早」按 `before` 向前 prepend；历史很长也不会从头渲染/滚动。
- **Kilux Agent**：原生 Android 对话界面 + 本机 `kilux-agent` Rust 内核，支持 DeepSeek、OpenAI 兼容、Anthropic Messages、Google Generative AI 协议，流式输出、工具调用、会话落盘、上下文压缩、审批与权限切换。
- **三页终端工具栏**：额外按键页 → 常用符号页（``+ = % ^ ` $ \ [ ] { } | < >`` 共 14 个符号键）→ 单行文本输入页。工具栏高度按两页中最大行数计算，翻页时不会跳动。
- **抽屉侧边栏**：会话列表，以及设置、文件管理器、Kilux Agent 快捷入口。
- **文件管理器**：目录浏览、多选、复制、移动、删除、重命名、用 Termux 打开文件。
- **文本编辑器**：带行号栏的编辑界面，支持打开与保存。
- **完整 termux-api**：约 55 个 API 脚本 + 8 个原生二进制（4 架构 × 2 程序），摄像头、剪贴板、通知、传感器等接口开箱可用。
- **Claude Code 一键安装**：安装脚本不依赖 RPATH，优先使用 bionic 库路径，无 root 也可运行。
- **细节打磨**：自定义欢迎语（`$PREFIX/etc/motd`）、底部工具栏分隔线、默认 `SHIFT` 键替换 `-`、安装时自动过滤 Windows `core.autocrlf` 产生的 CRLF 脚本。
- **日期版本号**：`YYYY.MM.DD.N`，每个版本都有独立的 `changelogs/` 记录。

## 仓库结构

```text
super-termux/
├─ apps/
│  └─ android/                 Android 主工程（5 个 Gradle 模块）
├─ crates/
│  └─ kilux-agent/             Rust Agent 内核 + 单元测试
├─ third_party/
│  └─ dsh-termux/              独立的 DSH-on-Termux 安装器（不参与主构建）
├─ docs/
│  ├─ agent/                   Agent 协议、前端、插件、权限与设计文档
│  ├─ architecture/            仓库分层与边界
│  ├─ guides/                  构建、安装、权限
│  ├─ reference/               分析报告、UI 截图
│  └─ superpowers/             设计规格与实施计划
├─ tools/
│  ├─ demo/                    mock provider / 端到端演示
│  ├─ ui-capture/              UI 截图与覆盖率工具
│  └─ termux/                  模拟器 smoke test
├─ scripts/
│  ├─ build-android.sh         构建 Debug/Release APK
│  ├─ build-kilux-agent.sh     交叉编译内核并写入 APK assets
│  └─ test.sh                  Rust + Android 统一测试
├─ assets/preview/             README 截图
├─ changelogs/                 每个版本的更新记录
├─ .build/                     本机 SDK / Gradle / legacy 产物（gitignored）
├─ version.sh                  日期版本号 + 内核 assets VERSION
├─ README.md
└─ CLAUDE.md
```

| 路径 | 说明 |
| --- | --- |
| `apps/android/` | Android 主工程：`app`、`termux-shared`、`terminal-emulator`、`terminal-view`、`termux-api` |
| `crates/kilux-agent/` | 本机 Agent 内核：HTTP/SSE、会话、工具、模型提供商、插件、自动化任务 |
| `docs/` | 使用、架构、Agent、参考与计划 |
| `tools/` | 开发期工具，不进入 APK |
| `scripts/` | 统一构建与测试入口 |

## 构建

前置条件：JDK 17 或 21、Android SDK（compileSdk 36）、NDK 29.0.14206865，`minSdk 21` / `targetSdk 28`；Rust 工具链需要 `x86_64-linux-android` 与 `aarch64-linux-android` target。

```bash
# 1. 更新版本号（日期 + 序号，生成 changelog）
./version.sh -m "本次改动摘要"

# 2. 构建内核并写入 APK assets（双 ABI）
scripts/build-kilux-agent.sh

# 3. 构建 Debug APK
scripts/build-android.sh assembleDebug
# 产物：apps/android/app/build/outputs/apk/debug/termux-app_apt-android-7-debug_*.apk
```

Release 构建需要 `apps/android/app/release-key.jks` 签名文件：

```bash
scripts/build-android.sh assembleRelease
```

APK 输出目录：`apps/android/app/build/outputs/apk/`。

## 开发与测试

```bash
# Rust 单元测试
(cd crates/kilux-agent && cargo test)

# Rust + Android 单测
scripts/test.sh

# 只构建模拟器 ABI
KILUX_TARGETS=x86_64-linux-android scripts/build-kilux-agent.sh
```

Android 工程单独构建：

```bash
cd apps/android
./gradlew assembleDebug
```

## 版本

当前版本 **2026.11.28.34**（versionCode `2026112834`）。版本号由 `version.sh` 统一维护，`apps/android/app/build.gradle` 中的 `validateVersionName()` 会校验日期格式。

## 许可证

本项目基于 Termux，遵循 [GPLv3](https://www.gnu.org/licenses/gpl-3.0.html)，详见 [`apps/android/LICENSE.md`](apps/android/LICENSE.md)。
