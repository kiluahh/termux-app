# Kilux 自动化任务接口（kilux-agent ⇄ 原生界面）

「自动化任务」= 定时把一段指令送进会话的 Agent 回合：到点后 kilux-agent 自己创建/复用会话、
跑一轮，结果留在会话里（不是推送、不是邮件）。对应 DSH 侧栏的 Automation tasks 面板，
数据模型对齐 `@deepseek-ai/dsh-schedule` 的「一条任务 + 重复规则 + 投递记录」，
但**重复规则只做 Kilux 内核能算的子集**（见下）。

- 存储：`$HOME/.kilux/schedules.json`（内核持有，跟 `plugins.json` 同级）
- 所有接口都要 `Authorization: Bearer <token>`
- 一次投递 = 一条普通会话消息；用户打开那个会话就能看到

## 数据模型

```json
{
  "id": "sch-6f1c2a9b",
  "title": "每日站会摘要",
  "prompt": "汇总昨天的提交并写一份站会摘要",
  "rrule": "FREQ=DAILY;INTERVAL=1;DTSTART=1790000000000",
  "timeZone": "Asia/Shanghai",
  "target": "new_once",
  "workspace": "",
  "enabled": true,
  "createdAt": 1789990000000,
  "nextFireAt": 1790000000000,
  "lastFiredAt": 0,
  "lastSessionId": "",
  "lastError": "",
  "records": [{ "time": 1790000000000, "sessionId": "8f2c", "ok": true }]
}
```

`rrule` 是 RFC 5545 的子集，字段用 `;` 分隔：

| 规则 | 含义 |
| --- | --- |
| `FREQ=ONCE;DTSTART=<ms>` | 只在 `DTSTART` 那一刻跑一次（跑完 `nextFireAt` 归 0、页面标「已结束」） |
| `FREQ=MINUTELY;INTERVAL=15;DTSTART=<ms>` | 每 15 分钟（`INTERVAL` 1..1440） |
| `FREQ=HOURLY;INTERVAL=1;DTSTART=<ms>` | 每 1 小时（1..168） |
| `FREQ=DAILY;INTERVAL=1;DTSTART=<ms>` | 每天同一时刻（1..365） |
| `FREQ=WEEKLY;INTERVAL=1;DTSTART=<ms>` | 每周同一时刻（1..52） |
| `FREQ=WEEKDAYS;INTERVAL=1;DTSTART=<ms>` | 周一至周五同一时刻（1..52 周）；`DTSTART` 落在周末时顺延到随后的周一 |
| `FREQ=MONTHLY;INTERVAL=1;BYMONTHDAY=31;DTSTART=<ms>` | 每月 `BYMONTHDAY` 日同一时刻（1..120 个月）；当月没有该日时落在月末，省略 `BYMONTHDAY` 时取 `DTSTART` 的日号 |

`DTSTART` 是**第一次**要跑的时刻（epoch 毫秒）。时区由客户端算：界面用
`java.util.Calendar` 把用户选的「每天 09:00」换算成设备本地时间的 epoch 毫秒，
内核只做「上一次 + INTERVAL」的纯毫秒加法，不再处理夏令时（Android 设备换时区是极少数，
换时区后用户重存一次即可，文档里写明）。

`timeZone` / `target` / `workspace` 是展示与去向字段；`timeZone` 现在是任意 IANA id
（界面里可搜索选择），客户端用该时区的 `Calendar` 把墙钟时间换算成 `DTSTART` 毫秒，
所以内核不需要时区库。跨夏令时的任务仍按「上一次 + INTERVAL」推进，不会自动跟着
DST 平移；换时区后重存一次即可。三个字段本身不参与排期：

| 字段 | 取值 | 用途 |
| --- | --- | --- |
| `timeZone` | IANA 时区，如 `Asia/Shanghai` / `Europe/London`；旧文件缺省为 `""`（按系统时区显示） | 详情页「时区」行（可搜索选择）、列表频率的括号时区与墙钟时间 |
| `target` | `new_once`（默认，首次运行建会话并复用）/ `new`（每次运行新建会话） | 详情页「执行位置」行；`new` 时内核忽略 `lastSessionId` |
| `workspace` | 工作区路径，空串 = 默认工作区 | 详情页「关联工作区」行 |

界面上的三档状态由客户端从 `enabled` / `nextFireAt` 推导，不落盘：
`enabled=false` → 已暂停；`enabled=true && nextFireAt=0` → 已结束；否则已开启。

## GET /v1/schedules

```json
{ "now": 1790001234567, "schedules": [ /* 按 nextFireAt 升序，已结束的排最后 */ ] }
```

`nextFireAt = 0` 表示不会再跑（一次性任务已执行，或被暂停但保留历史）。
文件不存在时返回 `{"now": <ms>, "schedules": []}`。

## POST /v1/schedules

```json
{
  "title": "每日站会摘要",
  "prompt": "汇总昨天的提交…",
  "rrule": "FREQ=DAILY;INTERVAL=1;DTSTART=1790000000000",
  "enabled": true,
  "timeZone": "Asia/Shanghai",
  "target": "new_once",
  "workspace": ""
}
```

201 `{"schedule": {…}}`；`title` 为空或超过 80 字、`prompt` 为空、`rrule` 解析失败 → 400 `{"error": "…"}`。
`DTSTART` 已过去时，`nextFireAt` 直接推进到「下一个还没到的时刻」。

## PATCH /v1/schedules

```json
{ "id": "sch-6f1c2a9b", "title": "…", "prompt": "…", "rrule": "…", "enabled": false, "timeZone": "Asia/Shanghai", "target": "new_once", "workspace": "" }
```

只改给出的字段，返回 `{"schedule": {…}}`；未知 id → 400。改 `rrule` 会重算 `nextFireAt`，
重新 `enabled: true` 时若 `nextFireAt=0` 也重算。

## POST /v1/schedules/run

```json
{ "id": "sch-6f1c2a9b" }
```

立刻投递一次（不动排期），200 `{"ok": true, "sessionId": "…"}`；
目标会话正忙 → 409 `{"error": "target session is busy"}`。

## POST /v1/schedules/delete

```json
{ "id": "sch-6f1c2a9b" }
```

200 `{"ok": true}`；只删任务，已经产生的会话保留。

## 投递行为

- 目标会话：`target=new_once` 时 `lastSessionId` 还存在的就复用，否则用 `Session::create`
  新建一个，写入 `~/.kilux/sessions/<id>.jsonl`，并记下 `lastSessionId`；`target=new`
  时每次投递都新建会话（`lastSessionId` 只用于展示最近一次）。
- 投递即「用户消息 + 一轮 Agent」：和 `POST /v1/sessions/{id}/turns` 完全同一条路径
  （`start_turn` 抽出来的公共函数），事件照常进 SSE；用户点开会话能看到这条消息。
- 定时投递**不弹审批**：`Gate` 用「一律拒绝」，被沙箱挡下的动作直接以
  `ERROR: denied by the user` 结束这一步，不会把任务卡死等人。
- 调度循环：`serve` 启动时跑一个 15s 间隔的 tokio 任务；错过多次只补一次
  （和 DSH 一样只投递最近一次），然后推进到下一个未来时刻。
- 每条任务保留最近 20 条投递记录 `records`（时间、会话 id、是否成功）。
- `lastError` 记录最近一次失败原因（目标忙、会话写不进去等），成功后清空。


## Agent 工具（`schedule_create` / `schedule_list` / `schedule_delete`）

内核把自动化任务也开给模型，挂在会话能力 `tool-schedule` 下（工作模式和定制模式默认挂载，
对话模式不挂；内置插件没有单独开关，是否出现只由 Agent 预设决定）。模型的参数用**设备本地墙钟时间**：

```json
{
  "title": "每日站会摘要",
  "prompt": "汇总昨天的提交，写三行摘要",
  "frequency": "daily",
  "start": "2026-11-29T09:00:00",
  "interval": 1,
  "monthDay": 30,
  "target": "new_once"
}
```

- `frequency`：`once` / `minutely` / `hourly` / `daily` / `weekly` / `weekdays` / `monthly`；
  `monthDay` 只对 `monthly` 有效（1..31，缺省取 `start` 的日号）。
- App 每次进入时把 `{"id":"Asia/Shanghai","offsetMinutes":480}` 写到
  `$HOME/.kilux/timezone.json`；工具用它把 `start` 换成 `DTSTART` 的 epoch 毫秒，
  并把同一个 `id` 存进任务的 `timeZone`。文件缺失时工具返回明确错误，不会猜时区。
- 创建成功返回一句话（id、标题、频率、下次运行时间）；`schedule_list` 列出
  `id · 标题 · 状态 · 下次运行 · rrule`；`schedule_delete` 只删任务，已产生的会话保留。
- 端到端验证：在对话里发 `schedule`（mock 触发的测试分支），模型调用 `schedule_create`
  后任务真的出现在 `/v1/schedules` 和自动化任务页，下次运行显示「明天 09:00」。

截图：`docs/reference/kilux-agent-ui/kilux-schedule-agent-tool.png`（工具回合）、
`kilux-schedule-created-by-agent.png`（任务页）。
