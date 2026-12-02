# 仓库分层与依赖边界

## 目标

一个仓库里容纳 Android 应用与开发期辅助脚本，保持边界清楚：

- APK 只从 `apps/android/` 构建；
- 开发脚本放在 `scripts/`，不进入 APK；
- 参考上游代码放在工作区的 `refs/`，不参与构建。

## 目录职责

| 路径 | 职责 |
|---|---|
| `apps/android/` | Android UI、Termux 运行时、bootstrap、termux-api、APK 打包 |
| `scripts/` | 构建、版本号与测试入口 |
| `docs/` | 使用、构建与架构文档 |
| `changelogs/` | 每个版本的更新记录 |

## Gradle 模块

| 模块 | 职责 |
|---|---|
| `app` | 主界面、设置、文件管理器、编辑器、Claude Code 安装器 |
| `terminal-emulator` | 终端仿真核心 |
| `terminal-view` | Canvas 终端渲染与手势 |
| `termux-shared` | 共享常量、主题、工具 |
| `termux-api` | Termux:API 集成 |

## 产品边界

- 终端、文件管理器、Termux API 是核心能力；
- 不包含 AI 对话界面或本机 Agent 内核；
- 桌面启动器直接打开 `TermuxActivity`，图标使用 Termux 原版 `>_` 图标。
