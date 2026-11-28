# 设置项与真实行为的对应表

设置页（`KiluxSettingsActivity`）的每一行都必须落到真实行为；做不到的就不放。

| 行 | 存储 | 落到哪里 |
| --- | --- | --- |
| 权限（仅可查看 / 工作区内修改 / 完全权限） | kilux-agent `settings.json` 的 `preset` | `PATCH /v1/config` → 新会话按该预设初始化沙箱与审批策略 |
| 外观（浅色 / 深色 / 跟随系统） | `kilux_settings.xml` 的 `appearance` | `KiluxTheme.apply` → `AppCompatDelegate.setDefaultNightMode`；`values-night/kilux_colors.xml` 提供深色令牌；系统栏颜色随页面亮度切换 |
| 字号大小（10–22） | `font_size` | `KiluxChatAdapter.fontSize`：正文、列表标记、标题（按 14 基准缩放）、代码块；返回会话时 `onResume` 重读 |
| 工作步骤展示（简洁 / 标准 / 详细 / 完全展开） | `transcript` | 简洁：隐藏所有工具行，只留过程头；标准：工具行折叠；详细/完全展开：展开。完全展开时轮次从不自动收起 |
| 工作步骤收起时机（回答结束后 / 下次有新消息时） | `collapse` | `finishTurn()` / `collapseTurns()` |
| 收起后显示的回复（全部 / 仅最终回答） | `folded` | `rebuildVisible()`：折叠轮次里只保留最后一条助手回复；「完全展开」模式下该行不显示（与 DSH 一致） |
| 繁忙时的发送行为（排队 / 插话） | `busy_send` | 排队：本轮结束后按顺序发出；插话：`POST /v1/sessions/{id}/interject`，把消息写进运行中的轮次（轮次每一步都重新读日志，所以下一步就能看到） |
| 性能与用量（简洁 / 详细） | `perf` | 底部统计条：简洁只显示「N 轮 M 步」，详细加 tokens 与缓存命中率 |
| 当前版本 | — | `BuildConfig.VERSION_NAME` |
| 模型页：模型 / 推理等级 / API 地址 / API 密钥 | kilux-agent `settings.json` | `PATCH /v1/config`，provider 即时生效（`reasoning_effort` 随请求发出） |

## 已移除（不放进设置）

- 在使用官方模型 API 时上传 Session Log（DSH 专属遥测）
- 显示代码工作视图（依赖 DSH 的右侧边栏，本项目不做）

## 已知差异

- 深色主题的系统栏图标颜色依赖 `SYSTEM_UI_FLAG_LIGHT_*`，在 Android 10 以下可能不跟随。
