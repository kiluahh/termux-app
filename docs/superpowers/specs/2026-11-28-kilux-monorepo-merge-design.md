# Kilux monorepo 合并与目录整理设计

日期：2026-11-28
状态：已执行（2026-11-28）

## 1. 目标

把当前平级的三块内容合并成一个可独立管理的 Kilux 仓库：

- `super-termux/`：Android 应用与 Termux 定制；
- ``：Rust agent 内核、浏览器调试前端、设计资料与验证脚本；
- 仓库外散落的 `docs/`：权限说明、superpowers 计划与规格。

同时把已经不再准确的 `kilux-agent` 名字统一为 **`kilux-agent`**：`d` 原本是 demo 的简写，
现在的内核已经是正式组件，不再用 demo 命名。产品界面统一称 **Kilux Agent 前端**，
`DSH` 只保留在“与 DeepSeek Harness 的技术对照/兼容说明”中。

## 2. 已确认的决策

| 决策 | 结果 |
|---|---|
| 目录形态 | 标准 monorepo：`apps/`、`crates/`、`docs/`、`tools/`、`scripts/` |
| Android 目录 | `apps/android/` → `apps/android/` |
| Rust 内核 | `crates/kilux-agent/` → `crates/kilux-agent/`，二进制名 `kilux-agent` |
| 浏览器调试前端 | `apps/kilux-agent-web/` → `apps/kilux-agent-web/` |
| 独立安装器 | `third_party/dsh-termux/` → `third_party/dsh-termux/`，原样保留 |
| 构建产物 | **全部保留，不删除**；有标准位置的留在标准位置（`target/`、`node_modules/`），其余生成物集中到 `.build/legacy/` |
| 备份 | 实施前完整备份 ``、`super-termux/`、`docs/` 与两份分析报告 |
| 兼容性 | 不改端口 `7878`、`~/.kilux` 数据目录、`/v1` 协议、包名 `com.termux` |

## 3. 目标目录

```text
super-termux/
├─ apps/
│  ├─ android/                    # Android 主工程（原 kilux-app-main）
│  └─ kilux-agent-web/            # 浏览器调试前端（原 web）
├─ crates/
│  └─ kilux-agent/                # Rust 内核（原 kilux-agent）
│     ├─ src/
│     ├─ .cargo/
│     ├─ Cargo.toml               # package/bin = kilux-agent
│     └─ target/                  # 原 2.4G 构建缓存，保留
├─ third_party/
│  └─ third_party/dsh-termux/                 # 独立 DSH-on-Termux 安装器，原样保留
├─ docs/
│  ├─ README.md                   # 文档索引
│  ├─ agent/                      # 原 docs
│  ├─ architecture/
│  │  └─ repository.md            # 本仓库分层、边界、构建入口
│  ├─ guides/
│  │  ├─ permissions.md           # 原 docs/kilux-permissions.md
│  │  └─ build.md                 # 构建/测试/安装
│  ├─ reference/
│  │  └─ kilux-agent-ui/          # 截图、gallery、tokens、jsdom 说明
│  └─ superpowers/                # 原 docs/superpowers
├─ tools/
│  ├─ demo/                       # mock provider / 端到端演示
│  ├─ ui-capture/                 # 原 scripts/、vitest/、web/tools/
│  └─ termux/                     # 模拟器 smoke test
├─ scripts/
│  ├─ build-android.sh            # 原 .build/build-apk.sh
│  ├─ build-kilux-agent.sh        # 交叉编译并写入 APK assets
│  └─ test.sh                     # Rust + Android 统一测试入口
├─ assets/
│  └─ preview/                    # 原 preview/
├─ changelogs/
├─ .build/                        # 本机 SDK/Gradle/legacy 产物（gitignored）
├─ .gitignore
├─ README.md
├─ CLAUDE.md
└─ version.sh
```

`docs/agent/` 保留原有文档内容，但把“Kilux 前端”相关标题改为 **Kilux Agent 前端**；
`cuts-vs-dsh.md`、`native-ui-parity.md` 等技术对照文档继续保留 DSH 名称，因为这里的 DSH
指的是实际对标的 DeepSeek Harness。

## 4. 文件映射

| 原路径 | 新路径 |
|---|---|
| `super-termux/kilux-app-main/` | `super-termux/apps/android/` |
| `agent-demo/kiluxd/` | `super-termux/crates/kilux-agent/` |
| `agent-demo/kiluxd/target/` | `crates/kilux-agent/target/`（保留在标准位置） |
| `agent-demo/docs/` | `super-termux/docs/agent/` |
| `agent-demo/demo/` | `super-termux/tools/demo/` |
| `agent-demo/scripts/` | `super-termux/tools/ui-capture/scripts/` + `tools/termux/` |
| `agent-demo/vitest/` | `super-termux/tools/ui-capture/vitest/` |
| `agent-demo/web/`（源文件） | `super-termux/apps/kilux-agent-web/` |
| `agent-demo/web/tools/` | `super-termux/tools/ui-capture/web/`（含 node_modules，保留） |
| `agent-demo/web/ref/` 截图/gallery/tokens | `super-termux/docs/reference/kilux-agent-ui/` |
| `agent-demo/web/ref/jsdom/` | `.build/legacy/agent-demo/web-ref/jsdom/`（保留，生成物） |
| `agent-demo/out/` | `.build/legacy/agent-demo/out/`（保留，生成物） |
| `super-termux/dsh-termux/` | `super-termux/third_party/dsh-termux/` |
| `super-termux/preview/` | `super-termux/assets/preview/` |
| `docs/kilux-permissions.md` | `super-termux/docs/guides/permissions.md` |
| `docs/superpowers/` | `super-termux/docs/superpowers/` |
| 根目录两份 `DSH-Termux-*.md` | `super-termux/docs/reference/` |

迁移完成后，工作区根目录不再保留 `agent-demo/`、`docs/` 和两份分析报告。
外部参考目录统一放在工作区 `refs/` 下：`refs/deepseek-harness-master/`、
`refs/termux-app-master/`、`refs/tools-corpus/`。它们不属于 Kilux 仓库，不参与构建。

## 5. 命名与运行时改动

### 5.1 Rust

- `Cargo.toml`：`package.name = "kilux-agent"`，`[[bin]].name = "kilux-agent"`。
- CLI 帮助、`--version`、错误前缀、日志前缀、User-Agent、MCP clientInfo 全部改为
  `kilux-agent`。
- `subagent` 仍通过 `std::env::current_exe()` 启动子进程，改名后自动使用新二进制。
- 不修改 `~/.kilux` 配置目录、`/v1` API、SSE 事件格式、端口。

### 5.2 Android

- `KiluxAssets.AGENT_BINARY_PATH` → `.kilux/kilux-agent`。
- APK assets → `assets/kilux/<abi>/kilux-agent`。
- `KiluxAgentActivity` 启动参数、日志、错误文案改成 Kilux Agent / kilux-agent。
- 新路径会让升级后的 APK 重新解压二进制，即使 VERSION 未变也不会误用旧 `kilux-agent`。
- 中文用户文案统一为“Kilux Agent 内核”，不再出现“kilux-agent 内核”。

### 5.3 构建脚本

- `scripts/build-android.sh` 承接原 `.build/build-apk.sh`，工作目录改为 `apps/android/`。
- `scripts/build-kilux-agent.sh`：
  - 用现有 Rust 工具链编译 `x86_64-linux-android` 与 `aarch64-linux-android`；
  - 把产物复制到 `apps/android/app/src/main/assets/kilux/<abi>/kilux-agent`；
  - 支持 `KILUX_TARGETS` 限制目标，便于只验证模拟器。
- `scripts/test.sh`：
  - `cargo test`（crate 新路径）；
  - `./gradlew :app:testDebugUnitTest --offline`（Android 新路径）。
- 根目录 `version.sh` 更新两处路径，继续同步 APK 版本与 assets VERSION。
- `.build/` 继续只放本机 SDK/Gradle/legacy 产物，不进入版本管理。

## 6. 文档整理

- 新增 `docs/README.md`：按“使用、架构、Agent、参考、计划”索引。
- 新增 `docs/architecture/repository.md`：说明 `apps/`、`crates/`、`tools/` 的职责边界、
  依赖方向和构建入口。
- `README.md` 重写“仓库结构 / 构建 / 运行”段落，使用新路径。
- `CLAUDE.md` 更新路径、构建命令、内核名。
- 所有计划/规格中的旧路径批量替换；历史 changelog 保留原文，不改写历史。
- 主称呼统一为 **Kilux Agent 前端**；DSH 只出现在上游对照、兼容格式、历史来源说明中。

## 7. 备份与回滚

备份目录：

```text
/home/kilua/Programming/agent-termux-backups/2026-11-28-pre-monorepo/
├─ 
├─ super-termux/
├─ docs/
├─ DSH-Termux-代码分析报告.md
└─ DSH-Termux-已验证实现记录.md
```

备份使用 `cp -a`（保留权限、时间戳、符号链接），实施前检查文件数与总大小。
已校验：`agent-demo` 17,688 个文件 / 2,920,950,108 字节，`docs` 4 个文件，均完全一致；
`super-termux` 121,846 个文件 / 7,689,486,886 字节，与源差异仅为备份开始后新增的本设计文档
和 Gradle 守护进程正在写入的日志。备份总计 139,540 个文件、约 11G。
回滚时删除新目录，把备份中的三项复制回工作区即可；`.build/legacy` 内的生成物可直接删除，
不影响源码。

## 8. 验证

1. 备份完整性：文件数、总大小与源目录一致；关键文件抽查。
2. Rust：`cargo test` 全部通过（当前基线 157 passed, 1 ignored）。
3. Android：`:app:testDebugUnitTest --offline` 通过（当前基线 9 tests）。
4. 构建：`scripts/build-android.sh assembleDebug --offline` 成功。
5. 资产：确认 APK 内只有 `kilux-agent`，没有旧 `kilux-agent`；VERSION 正确。
6. 运行：安装到 `emulator-5554`，确认内核以 `kilux-agent serve` 启动、端口 7878 可用、
   主界面正常加载；日志无 `FATAL EXCEPTION`。
7. 静态检查：`rg` 搜索旧路径与旧二进制名，除历史 changelog 和备份外无残留。
8. 文档链接：README 与 docs 中的相对路径可解析。

## 9. 不在本次范围

- 不删除任何构建缓存、截图或临时结果（只移动）。
- 不改应用包名、端口、数据目录、协议。
- 不重写历史 changelog。
- 不处理工作区外的参考仓库（`refs/`、`refs/deepseek-harness-master/` 等）。
- 不做与目录整理无关的功能开发。
