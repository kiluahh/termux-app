# Kilux 文档索引

Kilux 是一个 monorepo：Android 端在 `apps/android/`，本机 Agent 内核在
`crates/kilux-agent/`。

## 使用与构建

- [构建、测试与安装](guides/build.md)
- [Android 权限汇总](guides/permissions.md)

## 架构

- [仓库分层与依赖边界](architecture/repository.md)

## Kilux Agent

- [内核能力：对话 / 工具 / 压缩 / 权限](agent/kilux-agent.md)
- [前端数据流与事件](agent/kilux-agent-frontend.md)
- [原生 UI 与 DSH 数值对照](agent/native-ui-parity.md)
- [App 图标轮换](agent/app-icons.md)
- [自动化任务接口](agent/automation-api.md)
- [插件接口](agent/plugins-api.md)
- [内置插件与 Agent 预设](agent/composition-api.md)
- [设置项与真实行为](agent/settings-alignment.md)
- [终端 ↔ Agent 界面切换测试](agent/navigation-test.md)
- [与 DSH 的刻意差异](agent/cuts-vs-dsh.md)

## 参考

- `reference/kilux-agent-ui/`：原生界面截图、设计 token、渲染画廊
- `reference/DSH-Termux-代码分析报告.md`
- `reference/DSH-Termux-已验证实现记录.md`

## 设计与计划

- `superpowers/specs/`：功能设计规格
- `superpowers/plans/`：实施计划
