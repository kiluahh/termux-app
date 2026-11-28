# 仓库分层与依赖边界

日期：2026-11-28

## 目标

一个仓库里同时容纳 Android 应用、Rust 内核和开发期工具，但保持边界清楚：

- APK 只从 `apps/android/` 构建；
- 内核只从 `crates/kilux-agent/` 构建；
- 浏览器前端、截图工具、mock provider 不进入 APK；
- 第三方安装器隔离在 `third_party/`，不参与主构建。

## 目录职责

| 路径 | 职责 | 可以依赖 |
|---|---|---|
| `apps/android/` | Android UI、Termux 运行时、bootstrap、termux-api、APK 打包 | Android SDK、Gradle、`crates/kilux-agent` 编译产物 |
| `crates/kilux-agent/` | 本机 HTTP/SSE 内核、模型协议、工具、会话、插件、自动化任务 | Rust crates、Android 系统命令、Termux 环境 |
| `tools/` | 演示、截图、覆盖率、模拟器 smoke test | 上述产品单元，但不被产品单元依赖 |
| `scripts/` | 构建、测试、版本号入口 | 上述所有目录 |
| `docs/` | 设计、协议、操作手册、截图 | 无代码依赖 |
| `third_party/dsh-termux/` | 独立 DSH-on-Termux 安装器 | 自己的仓库与发布流程 |
| `../refs/`（工作区） | 上游参考仓库：DSH、Termux、工具语料 | 只读；不参与 Kilux 构建 |

## 依赖方向

```text
apps/android ──packages──> crates/kilux-agent (kilux-agent 二进制 + assets)
      │                              │
      │ HTTP/SSE 127.0.0.1:7878      │
      └──────────────────────────────┘

tools/* ──调用──> 以上任意单元
scripts/* ──构建/测试──> 以上任意单元
```

Android 与内核之间没有 Gradle 模块依赖，也没有 JNI：内核作为独立可执行文件放进
`apps/android/app/src/main/assets/kilux/<abi>/kilux-agent`，首次启动解压到
`$HOME/.kilux/kilux-agent`，由 `TermuxService` 以 `serve --port 7878` 启动。

## 构建流

```text
scripts/build-kilux-agent.sh
  crates/kilux-agent --cargo build--> target/<target>/release/kilux-agent
  --copy--> apps/android/app/src/main/assets/kilux/<abi>/kilux-agent

scripts/build-android.sh
  version.sh（可选）--> apps/android/app/build.gradle + assets/kilux/VERSION
  apps/android/gradlew assembleDebug
  --> apps/android/app/build/outputs/apk/debug/*.apk
```

`version.sh` 仍是版本号的唯一来源；它同时写 APK 的 `versionName` 和内核 assets 的
`VERSION`，避免 APK 与内核版本漂移。

## 生成物策略

- `crates/kilux-agent/target/`、`tools/ui-capture/**/node_modules/` 是标准构建缓存，保留但
  gitignore。
- `docs/reference/kilux-agent-ui/` 保留人工查看的截图、gallery 和 token。
- `.build/legacy/agent-demo/` 保存迁移前的 `out/`、`jsdom/` 和旧 assets；只在需要追溯时使用。
- 不把 APK、Gradle 缓存、SDK、NDK 放进仓库。

## 命名

- 产品名：**Kilux**；Agent 内核：**kilux-agent**；Agent 界面：**Kilux Agent 前端**。
- `kiluxd` 是旧名字（demo 时期），新代码、新文档、新二进制不再使用。
- `DSH` 仅指 DeepSeek Harness；在兼容格式、UI 对照、上游来源说明中保留。
