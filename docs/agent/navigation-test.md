# 终端 ↔ Agent 界面切换测试

设备：emulator-5554，2026-11-27 23:46。

## 1. Agent → 终端

- Agent 侧栏（汉堡）→「终端」行：`KiluxAgentActivity` 用
  `Intent(TermuxActivity).addFlags(FLAG_ACTIVITY_REORDER_TO_FRONT)` 打开终端。
- 结果：`mCurrentFocus=com.termux/com.termux.app.TermuxActivity`，屏幕显示 Kilux 欢迎语与
  `~ $` 提示符（截图 `kilux-nav-terminal.png`）。

## 2. 终端 → Agent

- 终端抽屉顶部三个图标：齿轮（设置）、文件夹（文件管理器）、**聊天气泡（回 Agent）**。
- 点气泡：`TermuxActivity.setAgentButtonView()` 用
  `Intent(KiluxAgentActivity).addFlags(FLAG_ACTIVITY_REORDER_TO_FRONT)` 返回。
- 结果：`mCurrentFocus=com.termux/com.termux.app.KiluxAgentActivity`，会话内容、深色主题、
  输入框状态都保留（截图 `kilux-nav-back-to-agent.png`）。

## 3. 终端任务栏隐藏 Agent 后台任务

- 终端抽屉的会话列表只显示用户自己的 `[1]`，没有 agent 的后台会话
  （kilux-agent 由 `TermuxService` 以 `EXTRA_BACKGROUND=true` 启动，不进用户会话列表）。
- 截图 `kilux-nav-termux-drawer.png`。

## 结论

两条路径都通，状态保留；后台 agent 任务不出现在终端任务栏。
