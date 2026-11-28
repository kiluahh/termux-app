# Kilux Agent v0.1 设计

> 目标：证明「自己的小内核 + 抄来的工具 + 跑在 Termux 里」这条路线成立。
> 当前状态：单二进制 3.8 MB（Android x86_64 release），CLI 跑通 mock provider 的完整 turn loop。

## 1. 范围

| 做 | 不做（v0.2+） |
|---|---|
| DeepSeek（OpenAI 兼容）流式 + tool_calls | 其他 provider |
| turn loop、工具调度、审批、JSONL 会话 | 上下文压缩、多模态 |
| 工具：bash / read / write / edit / glob / grep | web_fetch、subagent（另一 agent 并行开发中） |
| CLI：`run` / `doctor` / `sessions` | `serve`（HTTP/SSE，另一 agent 并行开发中） |
| 交叉编译 x86_64 / aarch64-linux-android | Android App 壳、WebView UI |

## 2. 进程与数据

```
kilux-agent run "<task>" --yes
  ├─ ~/.kilux/config.toml        配置（provider / policy / workspace / max_steps）
  ├─ ~/.kilux/sessions/<id>.jsonl 追加式会话（每行一个事件）
  └─ $KILUX_WORKSPACE             文件围栏根 + bash 的 cwd
```

密钥只从 `DEEPSEEK_API_KEY` 或配置文件读取，从不写入会话与日志。

## 3. 循环

```
messages = [system] + session.messages() + [user]
loop (≤ max_steps):
    stream = provider.stream(messages, tools)
    messages += assistant(stream.content, stream.tool_calls)
    if no tool_calls: break
    for call in tool_calls:
        result = execute(tool, args)        # 审批在这里发生
        messages += tool(call.id, result)
```

每一步都 `session.record(...)`，所以进程被杀后可用 `--session <id>` 续跑。

## 4. 工具与安全

| 工具 | 行为 | 围栏 |
|---|---|---|
| `bash` | `bash -lc <cmd>`，cwd = workspace，默认 120s 超时 | 默认每次审批；`read-only` 拒绝 |
| `read` | 带行号读取，最多 2000 行 | 路径必须在 workspace 内 |
| `write` | 建父目录并整体写入 | 同上；`read-only` 拒绝 |
| `edit` | 精确替换，多处匹配必须 `replace_all` | 同上 |
| `glob` / `grep` | 基于 `ignore` 遍历，跳过 .git/target/node_modules | 从 workspace（或其中子目录）出发 |

三种策略：`read-only` / `workspace-write`（默认）/ `danger-full-access`（跳过审批与围栏）。

## 5. 验收（已达成 / 待达成）

- [x] `cargo build` 通过，mock provider 下完整跑通「工具调用 → 执行 → 结果 → 最终回答」
- [x] 会话 JSONL 落盘，可用 `grep` 检查
- [x] Android x86_64 release 交叉编译：ELF PIE，仅依赖 `libc/libm/libdl`，3.8 MB
- [x] 在模拟器 Termux 里执行 `kilux-agent doctor` 与一次 mock 对话（2026-11-26 22:4x，Android 16 x86_64，TCG）
- [x] `serve` HTTP/SSE 在模拟器 Termux 跑通（config / sessions / turns / events 全链路，工具结果真实）
- [ ] serve 的审批事件（POST /v1/approvals）尚未接 UI，目前用 `--auto-approve` 开闸
- [ ] aarch64 真机验证（二进制已产出：3.5 MB）
