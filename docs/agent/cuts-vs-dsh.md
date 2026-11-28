# 与 DSH 的刻意差异（砍掉的功能）

DSH 是桌面产品，Kilux 是手机上的 Agent。下面这些是**有意不做**的，不是漏做；
新需求不要照着 DSH 再加回来，除非本文件被改写。

## 1. 右侧边栏：全部砍掉

DSH 主界面右侧有一整条面板（轨迹 / 文件 / 浏览器 / 草稿预览等），Kilux 不需要：

- 不实现右侧边栏容器、它的宽度拖拽条、面板切换标签；
- 依赖右侧边栏的入口一起砍：**代码工作视图**（轨迹与本轮代码差异）在设置里已移除；
- 聊天区维持单列，宽度只由 `--dsh-chat-content-width`（`min(100% - 32px, 880px)`）决定。

## 2. 只对 DSH 云端/桌面成立的行

| 设置行 | 处理 | 原因 |
| --- | --- | --- |
| 在使用官方模型 API 时上传 Session Log | 已移除 | DSH 专属遥测，Kilux 不上传任何会话 |
| 显示代码工作视图 | 已移除 | 依赖右侧边栏 |
| 繁忙时的发送行为（排队 / 插话） | 已恢复 | 用户明确要求保留；kilux-agent 的 `/v1/sessions/{id}/interject` 是真插话（写进会话日志，运行中的轮次下一步读到），不是假开关 |

## 3. 渲染能力所限（不是产品决策，是没实现）

> 2026-11-27 更新：**思考/推理行已经实现**。之前这一行写「kilux-agent 不产出 reasoning 流」
> 是我的实现漏了——DeepSeek 在 `deepseek-reasoner` 上会把思维链放在 `delta.reasoning_content`
> 里流式返回（见 <https://api-docs.deepseek.com/guides/thinking_mode_api_example_streaming/>），
> 而 kilux-agent 的 provider 只累加 `delta.content`、把这个字段丢了。现在 provider 解析该字段、
> agent 落一行 `reasoning`、客户端渲染成可展开的「思考」行。

| 项 | 现状 |
| --- | --- |
| 图片 `![](url)` | 不加载远端图片，按 alt 文本显示 |
| KaTeX 公式 | 无原生渲染器 |
| 脚注 `[^1]` | 未实现引用编号 |

## 4. 侧栏入口的差异

- DSH 侧栏有「插件 / 自动化任务 / 更多」三行对应面板；Kilux 保留同样的三行（外加「终端」）。
  **「插件」已接入**原生插件页（DSH 同款 20sp 标题 + 添加插件分体按钮 + 分组列表 +
  无边框插件行 + 详情页；列表 / 开关 / 从目录安装 / 卸载，见
  [plugins-api.md](plugins-api.md)）；**「自动化任务」已接入**原生定时任务页
  （已开启/已暂停/已结束/全部过滤 + 搜索、手动创建表单、规则/运行记录两个视图、
  暂停恢复 / 立即执行 / 删除 / 清空已结束，到点自动在会话里跑一轮，见
  [automation-api.md](automation-api.md)）；「更多」仍是空操作。
  任务页与 DSH 的剩余差异（自定义 RRULE、单工作区、到点通知与杀进程唤醒）记在 [native-ui-parity.md](native-ui-parity.md#自动化任务页本轮重做kiluxscheduleactivity)。
- 品牌区只显示「Kilux」文字，不带 fish 图标（按需求）。

## 5. 设置里的组合页面（对齐，不是差异）

设置导航条已加上「Agent 预设」「内置插件」两页（内核 `capability.rs` + `preset.rs`）。
和 DSH 的差异只在字段粒度：DSH 的预设还能绑工作区/目标会话、能做 RRULE 式的能力组合，
Kilux 只有单一工作区，所以预设 = 会话能力集合 + persona。详见
[composition-api.md](composition-api.md) 与 [native-ui-parity.md](native-ui-parity.md)。

## 6. 插件系统：只执行不需要 JS 的能力

插件目录直接读 DSH bundle 的包格式（`package.json` + `cordis.patch.yml` + `skills/`），
所以**同一个插件目录既能装 DSH 也能装 Kilux**。但内核是 Rust，没有 JS 运行时，
只有下面这些能力真正生效：

| 插件能力 | Kilux | 说明 |
| --- | --- | --- |
| `skills/` 目录提供的技能 | ✅ 原生 | 走 DSH 同款发现规则 + `<available_skills>` 目录 + `skill` 工具 |
| `dsh.client`（浏览器侧插件） | ❌ | 原生界面不渲染 Web 插件 |
| Host 插件的工具 / 提示词段 / 命令（JS 注册） | ❌ | 内核不执行插件 JS，插件页照实标「不支持」 |
| MCP bundle（纯配置声明 MCP server） | ❌ 未实现 | 需要 stdio/HTTP MCP 客户端，属于后续工作 |

插件的开关与安装状态在 `~/.kilux/plugins.json`；插件本身放在 `~/.kilux/plugins/<id>/`。
插件页会逐个列出能力与原因，不做「看起来支持、其实没跑」的假兼容。
