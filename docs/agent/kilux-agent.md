# Kilux Agent 内核：对话 / 工具 / 压缩上下文 / 权限切换

四个能力都按 **DSH 的行为规格**实现（TS 只能按行为移植），工具与执行细节对照 **codex**（Rust，
Apache-2.0，只做设计参考、不复制代码）。

| 能力 | 对标实现 | 本仓库落地 |
|---|---|---|
| 对话（流式 + 回放） | `dsh-agent-loop`、`dsh-session` | `src/agent.rs`、`src/provider.rs`、`src/session.rs` |
| 工具（schema/沙箱/升级） | `dsh-tools`、`dsh-tool-fs`、`dsh-tool-bash`；codex `core/src/safety.rs` | `src/tools/*` |
| 压缩上下文 | `dsh-compaction-basic`（提示词、阈值、保留尾部、checkpoint 框架） | `src/compaction.rs` |
| 权限切换（preset + 审批） | `dsh-permission-presets`、`dsh-sandbox-policy`、`dsh-user-approval` | `src/permission.rs`、`src/approval.rs`、`src/server.rs` |

## 1. 对话

- **真流式**：`Provider::stream()` 边收 SSE 边回调 `on_delta`，`agent::run` 立刻转成 `chunk` 事件推给 UI
  （此前是一整段结束后才推一次）。
- **请求组装**：每步都重新构造 `[system, ...surface]`。system prompt 不落盘，
  所以权限切换下一步就生效，也不污染历史。
- **持久化**：每条消息一行 JSONL（`~/.kilux/sessions/<id>.jsonl`）；回放见第 4 节。

## 2. 工具

`bash` / `read` / `write` / `edit` / `glob` / `grep` / `web_search` / `web_fetch` / `subagent` / `termux_api` /
`termux_sessions` / `termux_terminal` / `termux_input` / `schedule_create` / `schedule_list` / `schedule_delete`
（自动化任务，见 `automation-api.md`），以及**只有会话里真有技能时才广告**的 `skill`（见 2.1）。

`termux_api` 覆盖 Kilux APK 自带的 57 个 Termux:API 命令（电池、剪贴板、通知、短信、相机、
传感器、WiFi、TTS、SAF……）。入参 `{command, args[]}`，参数就是命令自己的命令行参数，
不确定时先 `-h`（脚本自带 usage）。门控只看**是否改设备**：读取类直接跑，
`toast`/`notification`/`sms-send`/`camera-photo`/`dialog` 这类走审批。

`termux_sessions` 列出抽屉里的终端会话（序号 / 名字 / 标题），序号就是界面上的 `[N]`；
标题优先取程序设置的 OSC 标题，没有就显示当前目录（`~` 开头），普通 shell 不会只剩空标题；
`termux_terminal` 按序号读该会话最近 `lines` 条逻辑行（默认 10，上限 1000），用 `☜` 标出光标位置：从最新一条
往上数，屏幕宽度造成的折行算一条且不会被从中间切开，输出仍按屏幕顺序（旧 → 新）。
内核进程看不到 App 的 `TerminalSession`，所以这两个工具借 App 内置的 Termux:API 通道转一圈：
`$PREFIX/libexec/termux-api Session …` → 广播 → App 进程里的 `SessionAPI`，由它在 UI 线程
取快照（`TerminalBuffer.getTranscriptTextTail`，拼接规则同导出的「折行接回去」）。
列标题只读、不审批；**读正文每次都要审批**。

`termux_input` 往会话里注入内容，参数是**有序的 `steps` 数组**：每一步要么 `{"text": "…"}`
（原样写，空格/换行都保真），要么 `{"keys": ["…"]}`（按顺序按），步骤从上到下执行：

```json
{"index": 1, "steps": [{"keys": ["esc"]}, {"text": ":wq"}, {"keys": ["enter"]}]}
```

按键写法 `ctrl+c` / `alt+shift+up` / `f5` / `esc`，也支持 `tab`、`enter`、`space`、`backspace`、
`delete`、`insert`、`home`、`end`、`pageup`、`pagedown`、`up/down/left/right`、`f1`..`f12`；
功能键序列走 Termux 自己的 `KeyHandler`，会跟随终端的「应用光标键/小键盘模式」，和手敲一致。
**不会自动回车**：要执行命令就自己在 `text` 里写换行，或在 `steps` 里加 `{"keys":["enter"]}`；
每次注入都要审批。

文本和按键都通过**子进程 stdin** 送进 App（`T`/`K` + 4 字节大端长度 + UTF-8 负载），
不再走广播 extra —— `am` 的命令行会把空白重新切分，这正是早期版本里 `text` 被截断的原因。
`termux_terminal` 的返回用 `☜` 标出光标所在位置。

工具不再自己判断策略，而是接收**当前沙箱模式**，并用两类结果返回：

```rust
pub enum Outcome {
    Content(String),   // 正常结果（含普通错误，渲染成 `ERROR: …`）
    Escalate(String),  // 这个动作在现有沙箱里做不了 → 交给审批/拒绝
}
```

- Android 上没有可用沙箱（无 root、无 landlock/seccomp 覆盖），所以 `read-only` 与
  `workspace-write` 下的**写文件/跑命令**一律 `Escalate`，理由里写清楚要什么权限；
  `read` 永不设限（和 DSH 一致）；写入围栏只在非 `danger-full-access` 时生效。
- 审批通过后用 `escaped = true` 重试同一次调用 → 该次按 full access 执行，**不改**会话里的常驻模式。

## 2.1 技能与插件（DSH 兼容）

插件目录直接读 DSH bundle 的包格式（`package.json` + `cordis.patch.yml` + `skills/`），
放在 `~/.kilux/plugins/<id>/`，接口见 [`plugins-api.md`](plugins-api.md)。
内核不执行插件的 JS，只执行**不需要 JS** 的那部分：

- **技能**：照 `@deepseek-ai/dsh-skill-filesystem` 的规则发现 ——
  目录式 `<root>/<name>/SKILL.md`、单文件 `<root>/<name>.md`，`---` frontmatter 的
  `name`/`description` 必填、`disable-model-invocation` 可选；同名技能按根优先级取胜
  （项目 `.dsh/skills` → 项目 `.agents/skills` → 插件 `skills/` → `~/.kilux/skills` 与 `~/.dsh/skills` → `~/.agents/skills`）。
- **目录注入**：`agent::request_messages` 每步在消息末尾追加一条 DSH 同款的
  `<system-reminder><available_skills>- `name`: 描述</available_skills>…` user 消息；
  不写进会话日志，所以重开会话不会重复。
- **`skill` 工具**：按名字取回 `<skill_content>` + 资源目录 + 正文（frontmatter 已剥掉），
  与 `@deepseek-ai/dsh-tool-skill` 的输出形状一致。
- **其余插件能力**（JS 注册的工具/提示词、`dsh.client` 浏览器插件、MCP）不执行，
  插件页照实标「不支持」，见 `cuts-vs-dsh.md` 第 5 节。

## 2.2 自动化任务

「自动化任务」= 到点把一段指令送进会话跑一轮 Agent，结果留在会话里。内核侧：

- 存储 `~/.kilux/schedules.json`（原子写：`.tmp` → rename）；数据模型、rrule 子集、
  投递语义见 [`automation-api.md`](automation-api.md)。
- `create_turn` 里「进 busy → 推 user/turn_start → spawn `agent::run` → 退出 busy」
  抽成 `start_turn(state, session, input, gate)`，普通回合和定时投递共用同一条路径，
  所以定时任务产生的事件、会话日志、SSE 回放和手动发消息完全一致。
- 调度：`serve` 启动一个 15s 轮询的 tokio 任务；`enabled && nextFireAt <= now` 就投递，
  错过多次只补一次，然后推进到下一个未来时刻。定时投递的 `Gate` 一律拒绝，
  被沙箱挡下的工具直接失败而不是把任务卡在等人审批。
- 目标会话：`lastSessionId` 还在就复用，否则新建一个并记住。
- **时区**：`DTSTART` 由客户端（Android `Calendar`）算成设备本地时间的 epoch 毫秒，
  内核只做「上次 + INTERVAL」的纯毫秒加法，不处理夏令时；换时区后重存一次即可。

## 2.3 组合系统：内置能力 + Agent 预设

对应 DSH 设置里的「内置插件」和「Agent 预设」两个页面，模型是 DSH 那一套：
**预设 = 一组能力 + 角色说明**。

- **能力注册表** `capability.rs`：14 个内置能力（12 个会话能力 + 2 个全局能力）。
  内建能力没有用户级开关，是否装配由 Agent 预设决定；全局能力（自动压缩、用量统计）
  对所有会话生效。
- **预设** `preset.rs`：内置 `standard`（工作模式）/ `chat`（对话模式）/ `cordis`（定制模式）
  只读，自定义的存 `~/.kilux/presets.json`；新会话默认值也在那里。
- **装配**：`agent::run` 每轮按「会话记录的预设 → 挂载能力」算出集合，
  然后裁工具 schema（`tools::schemas_mounted`）、拼提示词段
  （`prompt::mounted_extensions`：工作区 `AGENTS.md` → 当前 UTC 时间 → persona）、
  决定是否自动压缩与写 usage。模型硬调没挂载的工具时执行层给出
  `ERROR: tool \`bash\` is disabled by builtin plugin tool-bash`。
- 会话把创建时的预设记成旋钮 `agent/preset`，之后改默认值只影响新会话。
- 接口与偏差见 [`composition-api.md`](composition-api.md)。

### `web_search`

- 主后端是 Exa 的 **keyless MCP**（`https://mcp.exa.ai/mcp`）：先 `initialize`
  拿 `Mcp-Session-Id`，再 `tools/call` 调 `web_search_exa`；不需要账号即可用。
- 配了 `TAVILY_API_KEY` 时优先 Tavily（`api.tavily.com/search`），失败再回退 Exa；
  配了 `EXA_API_KEY` 会作为 `exaApiKey` 查询参数提高配额。
- 输入 `query`（≤500 字）和 `max_results`（1–10，默认 5）；结果渲染成
  `Search / Provider / 1. 标题 / URL / 摘要`，摘要每题最多 320 字。
- 30s 超时、5 分钟进程内缓存、结果条数与摘要长度都有硬上限；失败返回清晰的
  `Exa/Tavily` 错误，不把半截网页塞给模型。
- 属于 `tool-web` 能力，和 `web_fetch` 一起受预设/插件开关控制。

## 3. 压缩上下文

对齐 `dsh-compaction-basic`：

- **提示词**：`COMPACTION_INSTRUCTION` 与 DSH 逐字一致（结构化 checkpoint 七段式）；
  落地消息用 DSH 的 `CHECKPOINT_PREAMBLE` + `<compacted-summary>` 包裹。
- **阈值**：`threshold = min(window × 0.8, window − 预留输出 − 保留尾部)`；
  预留输出不超过窗口的 1/4（DSH 在配置不合法时报错，这里夹紧后继续）。
- **保留尾部**：从最新消息往前累计到 `window × 0.16`，再回退到不切开
  assistant tool_call / tool_result 的位置。
- **触发点**：每步请求前（等价 DSH 的 `agent/pre-step`）用
  `max(上次 provider 报的 prompt_tokens, 回放估算)` 判断压力；失败只告警、不中断 turn
  （DSH 也是 warn + continue）。
- **持久化**：日志保留全部原文，另写一行 `compaction`（`summary`、`shadowedThrough`、
  `shadowedItems`、`shadowedTokens`、`time`）。`Session::surface()` = 最后一条 compaction 的
  checkpoint 消息 + 它之后的原文，所以回放仍然完整、只有喂给模型的面收缩。
- **token 估算**：`bytes / 4`（与 codex `approx_token_count` 同法）。
- **手动**：`/compact` 命令或 `POST /v1/sessions/{id}/compact`。

## 4. 权限切换

DSH 里权限是两个独立旋钮 + 一张 preset 表：

| preset | `sandbox/mode` | `approval/policy` |
|---|---|---|
| `read-only` | read-only | ask |
| `workspace-write`（默认） | workspace-write | ask |
| `danger-full-access` | danger-full-access | never |

- 每次切换追加 `permission/preset`、`sandbox/mode`、`approval/policy`（只记变化的那几个），
  `permission::current()` 把日志折叠到 daemon 默认值之上；匹配不到任何 preset 时汇报 `custom`。
- **审批**：`approval=ask` 时 `Escalate` 会推 `approval {id,tool,args,reason}` 事件并挂起 turn，
  等 `POST /v1/approvals {id,approved}`；无答案/超时按拒绝处理。`approval=never` 直接拒绝。
- **system prompt** 用 DSH `renderPolicyContext` 的原文，外加一句审批策略说明
  （`src/prompt.rs`）。

## 5. HTTP / SSE 接口（`kilux-agent serve`）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/v1/permission` | 进程级 preset 目录 |
| GET | `/v1/sessions/{id}/permission` | 目录 + 该会话当前 `currentValue/sandbox/approval` |
| POST | `/v1/sessions/{id}/permission` | `{preset}` → 追加旋钮事件 |
| POST | `/v1/sessions/{id}/workspace` | `{workspace}` 重写草稿会话头的工作区（必须是已存在的目录），返回规范路径 |
| POST | `/v1/sessions/{id}/model` | `{provider,model,reasoning?}` 记录该会话的模型选择（DSH 的 per-session selection），返回该会话的 config |
| POST | `/v1/sessions/{id}/cancel` | 停止当前轮：置取消位并拒绝该会话等待中的审批；内核发 `cancelled` 事件、写 `cancelled` 日志行，并把已经流出的正文/思考落盘 |
| POST | `/v1/sessions/{id}/turns` | `{input}`；`/permission x`、`/compact` 走命令分支不进模型 |
| POST | `/v1/sessions/{id}/compact` | 强制压缩一次 |
| GET | `/v1/sessions/{id}/compaction?seq=` | 取某次压缩的摘要（UI 点标记时用） |
| GET | `/v1/sessions/{id}/markdown` | 整份会话导出为 Markdown（DSH 的「复制会话为 Markdown」：标题 + 引用提问 + `<details>` 折叠中间步骤 + 最终回复，`text/markdown`） |
| POST | `/v1/approvals` | `{id,approved}` 回答审批 |
| GET | `/v1/events?session=&after=` | SSE：`user/steer/turn_start/chunk/tool/tool_result/usage/compacted/command/approval/approval_settled/turn_end/cancelled/error`；tool 事件带 `id`，结果按 id 配对 |
| GET | `/v1/config` | 当前提供商/模型/推理档位、目录（跨提供商的 `models`）、工作区、preset、窗口与压缩阈值；`?session=` 读该会话记录的模型选择 |
| PATCH | `/v1/config` | `{provider?,model?,reasoning?,subagents?,preset?,baseUrl?,apiKey?}`；缺省字段保持不变，空串清空 |
| GET | `/v1/providers` | 提供商目录 + 尚未添加的内置目录项；不返回密钥 |
| POST | `/v1/providers` | 采用内置提供商（只传 `id`）或创建自定义提供商 |
| PATCH | `/v1/providers/{id}` | 改地址/协议/密钥/模型目录/重试策略；`clearApiKey`、`resetModels`、`resetRetryPolicy` |
| DELETE | `/v1/providers/{id}` | 删除自定义提供商（内置目录项不可删） |
| POST | `/v1/providers/{id}/fetch-models` | 询问提供商可用模型；可带草稿 `baseUrl/apiKey/protocol`，用于还没保存的自定义提供商 |
| GET | `/v1/plugins` | 插件列表：能力、兼容结论、生效技能、挂载行（`plugins-api.md`） |
| POST | `/v1/plugins/toggle` | `{id,enabled}` 开/关插件，下一轮请求生效 |
| POST | `/v1/plugins/install` | `{dir}` 把设备上的 DSH bundle 拷进 `~/.kilux/plugins` |
| POST | `/v1/plugins/uninstall` | `{id}` 删掉插件拷贝 |
| GET | `/v1/schedules` | 定时任务列表（含 `nextFireAt`、`timeZone/target/workspace`、投递记录，`automation-api.md`） |
| POST | `/v1/schedules` | `{title,prompt,rrule,enabled,timeZone,target,workspace}` 新建 |
| PATCH | `/v1/schedules` | `{id,…}` 改标题/指令/规则/开关/时区/执行位置/工作区 |
| POST | `/v1/schedules/run` | `{id}` 立即投递一次（不动排期） |
| POST | `/v1/schedules/delete` | `{id}` 删除任务（会话保留） |
| GET | `/v1/capabilities` | 内置能力（内置插件页）：分组、被哪些预设挂载 |
| GET | `/v1/presets` | Agent 预设（内置 + 自定义）与默认值；每项带 DSH 形状的 `config` YAML |
| POST/PATCH | `/v1/presets` | 新建/修改自定义预设（内置不可改） |
| POST | `/v1/presets/delete` | `{id}` 删自定义预设（删默认时回退工作模式 `standard`） |
| POST | `/v1/presets/default` | `{id}` 设为新会话默认 |
| POST | `/v1/sessions/{id}/preset` | `{preset}` 给已有会话换预设（记旋钮，下一轮生效） |

同一个会话同一时间只允许一个 turn（第二个返回 409，同 DSH 的 busy 语义）；
不同会话可以同时跑 turn（多开 agent）。模型选择按会话保存：会话里的选择优先于
全局默认，切到另一个会话时它的模型/推理档位独立恢复；新会话仍用全局默认。

## 5.1 提供商与模型目录

`~/.kilux/providers.json` 保存提供商路由：`id/displayName/protocol/baseUrl/apiKey/
apiKeyEnv/baseUrlEnv/models/reasoning/retryPolicy`。首次启动写入 DeepSeek
（Anthropic Messages 协议、`https://api.deepseek.com/anthropic`、
`deepseek-flash`/`deepseek-v4-pro`、Off/Low/High/Max），旧的 `config.toml`
`[provider]` 会自动迁移。模型行额外保存 `contextWindow`、`maxTokens`、`input`
（text/image）：上下文窗口覆盖本轮压缩窗口，`maxTokens` 覆盖请求的输出上限。

支持四种线协议：`openai-completions`（Kimi/Moonshot/OpenRouter/Groq/Z.AI/…）、
`openai-responses`（OpenAI/xAI/Meta）、`anthropic-messages`（DeepSeek/Anthropic/
MiniMax/Vercel AI Gateway）与 `google-generative-ai`（Gemini）。四种协议都会把
内核的 OpenAI 形转录（`assistant.tool_calls` + `tool` 消息）转换成各自的
tool_use/function_call/functionResponse，并把流式帧折回同一个 `StreamResult`；
工具 schema 在 Gemini 上会去掉它不接受的 `additionalProperties` 等键。重试策略三档：
继承默认 / 仅临时错误（可配次数、错误码、退避）/ 所有错误；只在还没有向
UI 输出增量时重试，避免重复半截回答。

工具执行有两道兜底：运行中的工具和取消信号竞争，用户停止时直接丢弃工具 future
（bash 子进程 `kill_on_drop`），不会等工具跑完；单个工具 600s 超时后返回 `ERROR: …`
作为工具结果继续会话；
每轮请求前，若发现 assistant 的 tool_calls 缺少对应 tool 结果（例如内核在工具
执行中被系统杀掉），会补一条 `ERROR: this tool call did not return a result …`，
让模型看到失败而不是让整个会话因为非法转录永久报错。回放也做同样的事：
未返回结果的工具调用补一条错误 `tool_result`，写进日志的 `error` 行会重新
出现在历史里，不会因为重启内核而消失。插话记录为 `steer: true` 的用户消息，
回放发 `steer` 事件（不新开 turn），请求前会去掉这个日志专用字段。已读时间点存在
`sessions/<id>.read` 旁文件里（连同已读时的日志长度），不再往转录追加 `read` 行：
否则这次追加本身就会把 mtime 推到时间戳之后，让刚读过的会话立刻又变未读。

## 6. 验证

`cargo test`：154 个用例（preset 折叠/自定义、compaction 选段/阈值/框架、审批先答后等、
回放含工具与压缩、surface 投影、Markdown 导出的折叠/围栏/转义/附件标签、提供商注册表/协议转换/重试、
中断工具调用的补结果与回放、响应/ Gemini 的转换与流式折帧、插话不走 provider、
已读时间点不会被自己的写入变成未读、停止端点/事件、中断时保留已显示的部分回复）。

设备（Termux，真 bash）上端到端跑通：

- 对话 + 工具：`bash · pwd && ls -1` 返回真实路径与 `demo.txt`；
- 审批：`read-only` 下 `write` 触发审批卡 → 允许 → 设备上真的写出 `demo.txt`；
- 压缩：窗口调到 2400 时连续 4 轮后出现「上下文已压缩 · 3 条历史记录（约 515 tokens）」，
  点开是 DSH 的「上下文摘要」面板；
- 权限：输入卡权限弹层三档切换，`aria-label` 随之变化（`访问模式，当前：…`）。

**真实 DeepSeek API（`deepseek-chat`）**：宿主机上跑通同一个 turn loop ——
流式、`bash`+`read` 两次工具调用、审批、`usage`（1603→1981 prompt tokens）、
`/compact` 由真实模型产出七段式 checkpoint（shadowed 7 条 / 346 tokens）；
`termux_api({"command":"termux-battery-status"})` 由真实模型调用并回报结果。

四种线协议都用 `demo/mock_deepseek.py` 的本地端点做过端到端：
`/v1/responses` 返回 `responses ok`、`/v1beta/models/{model}:streamGenerateContent`
返回 `gemini ok`，两会话的 Markdown 导出分别确认了助手正文；测试后已删除临时提供商。

截图：`docs/reference/kilux-agent-ui/kilux-conversation.png`、`kilux-compaction.png`、`kilux-summary.png`。

接进 Kilux APK 的步骤见 `integration.md`。

新手引导写入密钥走同一组 providers 接口：客户端先 `GET /v1/providers`，已有
`deepseek` 就 `PATCH /v1/providers/deepseek`，没有就 `POST /v1/providers` 带
`id` + `apiKey`。内核不感知“引导”这个概念，也不记录密钥明文；应用侧只在
写入成功前短暂保留待应用值。
