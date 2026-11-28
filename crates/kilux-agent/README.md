# Kilux Agent 内核（kilux-agent）

Rust 写的本机 Agent 内核：单二进制、无 JS 运行时，工具直接在 Termux 的 shell 与 Android
API 上执行。Android 原生界面通过 `127.0.0.1:7878` 的 HTTP + SSE 与它通信。

## 结构

```text
crates/kilux-agent/
├─ src/
│  ├─ main.rs          CLI：run / serve / doctor / sessions
│  ├─ server.rs        HTTP/SSE 服务、会话与设置接口
│  ├─ agent.rs         turn loop（消息 → 流 → 工具 → 回填）
│  ├─ provider.rs      四类 provider 协议的流式客户端
│  ├─ providers.rs     ~/.kilux/providers.json 与模型路由
│  ├─ session.rs       JSONL 会话存储（~/.kilux/sessions/）
│  ├─ compaction.rs    上下文压缩与 checkpoint
│  ├─ permission.rs    权限档位
│  ├─ approval.rs      工具审批
│  ├─ plugin.rs        插件发现与安装
│  ├─ preset.rs        Agent 预设
│  ├─ schedule.rs      自动化任务
│  ├─ skill.rs         技能发现
│  └─ tools/           bash / 文件 / 搜索 / web / subagent / schedule / termux-api
├─ .cargo/config.toml  Android 交叉编译 linker
├─ Cargo.toml
└─ Cargo.lock
```

演示和截图工具不在 crate 内：

```text
tools/demo/            mock provider、端到端演示
tools/ui-capture/      UI 截图与覆盖率工具
tools/termux/          模拟器 smoke test
```

## 跑起来

```sh
cd crates/kilux-agent
cargo build

# 用假 provider 验证完整 turn loop（不需要 API key）
bash ../../tools/demo/run-demo.sh

# 真实 DeepSeek
export DEEPSEEK_API_KEY=sk-...
cargo run -- run --yes "看看当前目录，列出前 5 个文件"

# 本机 HTTP/SSE 服务（Android 界面使用）
cargo run -- serve --port 7878
```

配置优先级：环境变量 > `~/.kilux/config.toml` > 默认值。

| 变量 | 默认 | 作用 |
|---|---|---|
| `DEEPSEEK_API_KEY` | — | DeepSeek 密钥（真实调用时） |
| `KILUX_BASE_URL` | `https://api.deepseek.com/v1` | OpenAI 兼容端点 |
| `KILUX_MODEL` | `deepseek-chat` | 默认模型 |
| `KILUX_WORKSPACE` | `~/kilux-workspace` | 工作区（文件围栏的根） |
| `KILUX_POLICY` | `workspace-write` | `read-only` / `workspace-write` / `danger-full-access` |
| `KILUX_MAX_STEPS` | `50` | 每轮最多工具步数 |

Provider 注册表在 `~/.kilux/providers.json`，支持 OpenAI Completions、OpenAI Responses、
Anthropic Messages、Google Generative AI 四种协议。密钥只保存在本机，不写入会话。

## 安全模型

- 写入/修改文件默认被围栏在 workspace 内；`bash` 默认要审批（`--yes` 或
  `danger-full-access` 跳过）。
- 密钥只从环境变量/配置文件读，不写入会话。
- 会话是纯 JSONL，可 `grep`、可手改。
- `serve` 第一次启动写 `~/.kilux/token`，同 uid 的 App 直接读取；`/v1` 需要 Bearer token。

## 测试

```sh
cd crates/kilux-agent
cargo test
```

API、工具、会话回放、压缩、插件、预设、自动化任务与 provider 路由都有单元测试。
Android 侧测试见 [`docs/guides/build.md`](../../docs/guides/build.md)。
