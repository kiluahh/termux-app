# Kilux 组合系统：内置插件（能力）+ Agent 预设

对应 DSH 设置里的两个页面：**内置插件**（Builtin plugins）和 **Agent 预设**（Agent presets）。
DSH 的模型是「预设 = 一组插件 + 提示词 + 工具」，所以 Kilux 也用同一个模型：

- **能力（capability）**：内核里的一个内置功能单元。内置能力**没有用户级开关**；
  是否参与会话由 Agent 预设决定，和 DSH 内置插件页「展示与配置插件，而不是给每个
  内建功能再加一个总开关」的定位一致。
- **预设（preset）**：一组能力的集合 + 角色/行为说明（persona）。新会话按默认预设组装，
  会话自己记录用了哪个预设（旋钮 `agent/preset`），所以旧会话不因改默认值而变。
- 实际挂载 = 预设的 `mounts` 里那些会话能力；全局能力不参与预设组成，对所有会话生效。

数据在 `$HOME/.kilux/` 下，所有接口都要 `Authorization: Bearer <token>`：

| 文件 | 内容 |
| --- | --- |
| `presets.json` | `{"default": "standard", "custom": [{…}]}` |

旧版本留下的 `capabilities.json` 会被忽略；它不会再把能力从装配里静默拿掉。

## 一、能力注册表（内置插件页）

### `GET /v1/capabilities`

```json
{
  "defaultPreset": "standard",
  "capabilities": [
    {
      "id": "tool-bash",
      "group": "session",
      "title": "Bash 命令工具",
      "description": "让 AI 执行 Bash 命令，并按配置管理后台运行和权限申请。",
      "tag": "tool-bash",
      "mountedBy": ["standard", "cordis"]
    },
    {
      "id": "agent-instructions",
      "group": "session",
      "title": "工作区指令加载",
      "description": "读取工作区的 AGENTS.md，作为长期指令注入每一轮对话。",
      "tag": "agent-instructions",
      "mountedBy": ["standard", "cordis"]
    }
  ]
}
```

`group` 只有两个值，对应 DSH 内置插件页的两个分组：

| group | 页面分组 | 说明 | 能力 id |
| --- | --- | --- | --- |
| `session` | 会话插件（「由 Agent 预设按会话组成」） | 由预设决定挂载，随会话生效 | `agent-instructions`（读工作区 `AGENTS.md`，截断 8KB 注入）、`persona`（注入当前预设的 persona）、`time-context`（每步注入当前 UTC 时间）、`tool-bash`、`tool-fs`（read/write/edit）、`tool-fs-search`（glob/grep）、`tool-web`（web_search / web_fetch）、`tool-subagent`、`tool-termux-api`、`tool-termux-terminal`（termux_sessions / termux_terminal / termux_input：看终端列表、读内容、注入文本与按键）、`tool-skill`（skill 工具）、`tool-schedule`（schedule_create/list/delete：Agent 直接建定时任务）、`skill-filesystem`（本地/插件技能发现与 `available_skills` 目录） |
| `global` | 全局插件（「系统与所有会话共用」） | 内核级服务，不参与预设组成 | `context-compaction`（自动压缩引擎）、`usage-tracking`（每轮 token/缓存命中统计，底部占比与 `/stats` 用它） |

预设的 `mounts` 只列 `session` 能力；`global` 能力对所有会话生效，不参与预设组成。
`mountedBy` 对 `global` 能力返回空数组，界面显示「全局」。

**只登记真的实现了的能力**：没实现的（例如 PowerShell 工具）不要出现在列表里，宁可少一行也不做假项。
`mountedBy` 是展示用（这个能力被哪些预设挂载）。

内置能力没有 `POST /v1/capabilities/toggle`：使用哪些工具由 Agent 预设决定，
页面不提供逐项开关。

## 二、Agent 预设页

### `GET /v1/presets`

```json
{
  "default": "standard",
  "presets": [
    {
      "id": "standard",
      "title": "工作模式",
      "badge": "builtin",
      "tag": "standard",
      "description": "处理代码、文件和任务，Agent 可以按需要使用全部内置工具。",
      "mounts": ["tool-bash", "tool-fs", "…"],
      "persona": "",
      "isDefault": true
    },
    {
      "id": "custom-3f8a91c2",
      "title": "蓝色大肥鱼",
      "badge": "custom",
      "tag": "custom",
      "description": "陪在主人桌面上的小鲸鱼娘鱼鱼，聊天、夸夸、抱抱。",
      "mounts": ["persona"],
      "persona": "你是一条叫鱼鱼的鲸鱼娘…",
      "isDefault": false
    }
  ]
}
```

每个 preset 还带 `config`：一段 DSH 形状的 YAML 字符串，顶层是
`id / name / description`，下面 `plugins:` 每项是 `id`、`name`（DSH 插件包名；Kilux 独有能力用
`@kilux/...`）以及有真实配置时的 `config`（例如 persona 的 `prefix`、web 的 `fetch`）。
它是「查看配置」直接展示的内容，不是另一套可编辑格式。

内置预设（顺序固定，`badge: "builtin"`）：

| id | 标题 | 描述 | mounts |
| --- | --- | --- | --- |
| `standard` | 工作模式（默认） | 处理代码、文件和任务，Agent 可以按需要使用全部内置工具。 | 全部会话能力 |
| `chat` | 对话模式 | 只保留联网搜索和网页读取，像 AI 聊天应用一样对话、查资料；不读写文件，也不执行命令。 | `tool-web`（web_search + web_fetch） |
| `cordis` | 定制模式 | 用对话定制 Kilux：让 Agent 编写插件、添加新功能或界面；也能组合工具和提示词，创建自己的模式。 | 全部会话能力 + persona 提示「写插件/组合工具」 |

`tag` 是卡片右上角的小字（内置用 id，自定义用 `custom`）。

### 写接口

| 方法 | 路径 | 请求 | 响应 |
| --- | --- | --- | --- |
| POST | `/v1/presets` | `{title, description, mounts[], persona}` | 201 `{"preset": {…}}`，`badge: "custom"` |
| PATCH | `/v1/presets` | `{id, title?, description?, mounts?, persona?}` | `{"preset": {…}}`；改内置 → 400 |
| POST | `/v1/presets/delete` | `{id}` | `{"ok": true}`；删内置 → 400；删掉默认预设时默认回 `standard` |
| POST | `/v1/presets/default` | `{id}` | `{"ok": true}` |

校验：`title` 1..40 字、`description` ≤200 字、`mounts` 里的 id 必须是已知能力（未知 → 400）。

### 会话与预设

- `POST /v1/sessions` 增加可选字段 `preset`：不传就用 `presets.json` 的默认值。
  建会话时把这个 id 记成一行日志 `{"type":"agent/preset","data":{"preset":"cordis"}}`
  （和权限旋钮 `permission/preset` 同一个形状：`type` 就是 kind，`data` 里放值；
  读取端 `Session::knobs()` 遇到不认识的 type 直接忽略，旧版本打开新会话不会坏）。
- `POST /v1/sessions/{id}/preset` `{preset}`：给已有会话换预设（记新旋钮，下一轮生效）。
- `GET /v1/sessions` 的 `items[]` 增加 `preset` 与 `presetTitle` 两个字段。
- 没有 `agent/preset` 旋钮的老会话按默认预设走。

## 三、内核装配（实现要点，给内核侧）

`agent::run` 每步按「会话预设 → 挂载能力」装配：

1. `preset = session.knobs().agent_preset` 或 `presets.json` 默认；
   未知 id（预设被删）→ 回退默认。
2. `mounted = preset.mounts` 里的会话能力（内置能力没有单独开关）。
3. 工具 schema = 只保留 `mounted` 里 `tool-*` 对应工具；自动压缩只看 `compact_auto` 配置。
4. system prompt = 现有内容 + 各 `mounted` 会话能力注入（顺序：工作区指令 → 时间 → persona）、
   其中 `persona` 用预设自己的文本。
5. `skill-filesystem` 不在挂载里时：不发现技能、不注入目录、不广告 `skill` 工具。

## 四、原生界面（给界面侧）

### 设置入口

`KiluxSettingsActivity` 的导航条（`通用设置 / 模型` 那一条）增加两格：`Agent 预设`、`内置插件`，
点击 `startActivity` 打开新页面（不是页内 section，跟 DSH 的独立页面一致）。

### A. 内置插件页 `KiluxBuiltinPluginsActivity`

照 DSH 截图：

- 标题行：返回箭头 + 「内置插件」；下面一行说明「查看内置部署的插件列表」。
- 搜索框：圆角输入框 + 放大镜，按标题/描述/tag 过滤。
- 分组标题：`会话插件`（副标题「由 Agent 预设按会话组成」）与 `全局插件`（副标题「系统与所有会话共用」），
  都带 DSH 那种折叠箭头，可收起。
- 卡片（两列网格，窄屏一列；参考 `KiluxPluginsActivity` 的卡片样式）：标题 + 描述（2 行截断）+
  tag chip（等宽小胶囊）。**没有开关**：能力是否装配由 Agent 预设决定。
- 点卡片 → 详情弹窗：完整描述 + 「参与预设」列表（`mountedBy` 的标题）+ 一句装配说明。
- 顶部右侧一个胶囊显示当前**正在查看**的预设（默认预设带「（默认）」）；点击弹出
  预设选择，只过滤下方「会话插件」列表，不改变新会话默认。全局插件始终显示。
  默认预设仍在 Agent 预设页设置。
- 加载 / 空 / 错误三态、主题跟随，照插件页。

### B. Agent 预设页 `KiluxPresetsActivity`

照 DSH 截图：

- 标题行：返回箭头 + 「Agent 预设」；说明「对话模式只联网，工作模式带全部工具，
  定制模式用对话扩展能力」。
- `内置` 分节：卡片两列（窄屏一列）。卡片 = 标题 + 徽章（`新任务默认` / `内置` / `自定义`）+
  右上小字 `tag` + 描述（3 行）+ 底部「模式说明」「如何使用」和右侧查看配置图标；
  点「模式说明」→ 弹窗展示 preset.description + persona 全文；「查看配置」→ 用等宽 YAML 视图
  展示 `config`（与 DSH 的 View configuration 相同，只有 `id / name / config / plugins` 字段）；「如何使用」→ 说明
  「新建会话时使用默认预设；在设置里把某个预设设为默认即可」。
- `自定义` 分节：同样的卡片（无挂载内容时的极简卡片）+ 底部「＋ 新建自定义预设」按钮。
- 点卡片 → 详情弹窗：`设为新会话默认` / `编辑`（自定义才有）/ `删除`（自定义才有，二次确认）。
- 新建/编辑弹窗：标题、描述、角色设定（多行）、能力多选（按上面的 group 分节，复选框 + 标题），
  保存后刷新列表；校验失败保留输入并 toast。
- 加载 / 空 / 错误三态、主题跟随，照插件页。


## 五、实现偏差与已知限制（实现后回填）

| 契约 | 实现 | 原因 |
| --- | --- | --- |
| 会话旋钮写成 `{"type":"knob","data":{"kind":"agent/preset","value":…}}` | 写成 `{"type":"agent/preset","data":{"preset":…}}` | 和现有三种权限旋钮的行格式统一；`Knobs` 解析按 `type` 分支，未知 type 忽略 |
| `presets.json` 的 `default` 可能为空 | 首次写文件时归一化为 `standard` | 排障时看文件不会以为坏了 |
| 子代理（`subagent` 工具创建的子会话）继承父会话预设 | 子会话没有 `agent/preset` 旋钮，按**当前默认预设**装配 | 子代理工具拿不到父会话对象；功能不受影响，但父会话用自定义预设时子代理不跟随（后续可把 preset id 传进 `tools::execute`） |
| 旧内置 `ptc` / `minimal` 会话 | 装配时回退默认「工作模式」 | 两个模式已下线；旧会话记录的 id 不再对应任何预设 |
| 旧 `capabilities.json` | 忽略 | 内置能力改为由预设决定，不再有用户级开关 |
