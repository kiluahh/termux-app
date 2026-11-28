# Kilux 插件接口（kilux-agent ⇄ 原生界面）

Kilux 的插件目录直接采用 DSH bundle 的包格式（`package.json` +
`cordis.patch.yml` + `skills/`），因此同一个插件目录既能装进 DSH 的 profile，
也能装进 Kilux。内核只执行**不需要 JS 运行时**的能力（目前是技能），
其余能力照实报告为不可用，不假装支持。

- 插件根目录：`$HOME/.kilux/plugins/<目录名>/`
- 开关状态：`$HOME/.kilux/plugins.json`（`{"disabled": ["id", …]}`）
- 所有接口都需要 `Authorization: Bearer <token>`，token 在 `$HOME/.kilux/token`

## GET /v1/plugins

```json
{
  "root": "/data/data/com.termux/files/home/.kilux/plugins",
  "skills": 14,
  "plugins": [
    {
      "id": "dsh-superpowers",
      "name": "@local/dsh-superpowers",
      "title": "Superpowers",
      "description": "Superpowers for DeepSeek Harness: 14 composable development-methodology skills",
      "version": "5.1.0",
      "dir": "/data/data/com.termux/files/home/.kilux/plugins/dsh-superpowers",
      "enabled": true,
      "compat": "partial",
      "capabilities": [
        {
          "kind": "skill",
          "label": "技能",
          "support": "native",
          "detail": "14 个技能可被 Agent 使用"
        },
        {
          "kind": "client",
          "label": "Web 界面",
          "support": "none",
          "detail": "dsh.client 声明了浏览器侧插件，原生界面不渲染"
        },
        {
          "kind": "tool",
          "label": "工具",
          "support": "none",
          "detail": "Host 插件用 JS 注册工具，Kilux 内核不执行插件 JS"
        }
      ],
      "skills": [
        { "name": "brainstorming", "description": "You MUST use this before any creative work…" }
      ],
      "rows": ["superpowers"]
    }
  ]
}
```

- `compat`：`native`（全部能力原生可用）/ `partial`（部分）/ `none`（只是被识别，没有可用能力）。
- `capabilities[].support`：`native` 或 `none`。
- `skills` 只列本插件提供、且未被更高优先级技能覆盖的条目（就是 Agent 真正能用的那些）。
- `rows` 是 `cordis.patch.yml` 里 `insert` 的行 id，方便用户对照 DSH 的挂载点。
- 目录不存在时返回 `{"root": "...", "skills": 0, "plugins": []}`，不是错误。

## POST /v1/plugins/toggle

```json
{ "id": "dsh-superpowers", "enabled": false }
```

200 `{"ok": true}`；未知 id → 400 `{"error": "unknown plugin: …"}`。
关掉插件后它的技能立刻从 Agent 的技能目录里消失（下一轮请求生效）。

## POST /v1/plugins/install

```json
{ "dir": "/sdcard/Download/dsh-superpowers" }
```

把该目录（跳过 `node_modules`、`.git`）复制进插件根目录，目录名取
`package.json` 的 `name`（`@local/dsh-superpowers` → `dsh-superpowers`）。
200 `{"ok": true, "id": "dsh-superpowers"}`；不是 DSH bundle 目录（没有
`package.json`）→ 400 `{"error": "not a DSH plugin directory: missing package.json"}`。

## POST /v1/plugins/uninstall

```json
{ "id": "dsh-superpowers" }
```

200 `{"ok": true}`。只删除插件根目录里的那份拷贝。

## Agent 侧：技能

内核按 DSH 的 `skill-filesystem` 规则发现技能，命中顺序（同名先到先得）：

| 来源 | 路径 | rank |
| --- | --- | --- |
| 项目 | `<workspace>/.dsh/skills` | 100 |
| 项目 | `<workspace>/.agents/skills` | 200 |
| 插件 | `~/.kilux/plugins/*/skills` | 300 |
| 用户 | `~/.dsh/skills` 与 `~/.kilux/skills` | 400 |
| 用户 | `~/.agents/skills` | 500 |

- 目录式技能：`<root>/<name>/SKILL.md`；单文件技能：`<root>/<name>.md`。
- Frontmatter（`---` 包围）：`name`、`description` 必填，`when-to-use` 可选，
  `disable-model-invocation` / `user-invocable` 可选。
- 每次请求在消息尾部注入一份 DSH 同款的
  `<system-reminder><available_skills>- \`name\`: 描述</available_skills>` 目录；
  模型用 `skill` 工具按名字取回 `<skill_content>` 全文。

## 为什么只做到这里（兼容边界）

kilux-agent 是 Rust 内核，不执行插件的 JavaScript。DSH 插件里由 JS 注册的东西
（`ctx.tools.register()` 的工具、`ctx.systemPrompt.section()` 的提示词段、
`ctx.commands` 的命令、`ctx.slots` 的界面）在原生界面里都没有对应的执行入口，
硬做只能做成假兼容。所以：

- **技能**：按文件发现，完全原生可用，插件开关立刻生效；
- **工具 / 提示词 / 命令**：插件页显示「不支持 · 需要 JS 运行时」；
- **`dsh.client` 浏览器侧插件**：插件页显示「不支持 · 原生界面不渲染」；
- **MCP bundle**：尚未实现（要在内核里做 stdio/HTTP MCP 客户端），插件页不谎报。

要真跑插件 JS，只有把 Node 运行时和 `@deepseek-ai/dsh-*` 一起装进 Termux 一条路，
那是另一个量级的工程（体积、启动时间、崩溃面都不是手机 app 该承担的）。
现在的取舍是：**插件能被识别、能被管理、技能能真的用起来，其余照实说明。**

## 在设备上放一个插件（adb 版本）

界面上的「安装插件」吃的是设备上已有目录（比如 `/sdcard/Download/dsh-superpowers`）。
从开发机直接推也可以，走 Termux 的 app 数据目录：

```bash
ADB="adb -s emulator-5554"
$ADB push /path/to/dsh-superpowers /data/local/tmp/plug-dsh-superpowers
$ADB shell "chmod -R a+rX /data/local/tmp/plug-dsh-superpowers"
$ADB shell "run-as com.termux mkdir -p files/home/.kilux/plugins"
$ADB shell "run-as com.termux cp -r /data/local/tmp/plug-dsh-superpowers files/home/.kilux/plugins/"
```

（Termux 的 `$HOME` 是 `files/home`，所以 `$HOME/.kilux` 落在
`/data/data/com.termux/files/home/.kilux`。）放好以后插件页刷新就能看到；
`dsh-superpowers` 这类技能插件会立刻让 Agent 多出 14 个技能。
