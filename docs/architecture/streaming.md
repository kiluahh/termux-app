# 流式渲染：按 DSH 的重构

对应 DSH 的实现：

| DSH | 原生（Kilux） | 说明 |
| --- | --- | --- |
| `dsh-client-ui-chat/src/client/conversation-nodes/event-projection.ts` | `KiluxTurnStream` | 会话事件 → 一轮里的视图状态 |
| `chat-snapshot-builder.ts` 的 `partial: PartialAssistant` | `KiluxTurnStream.partialAssistant` / `partialReasoning` | 流式中的助手正文/思考只保留一条行，增量追加 |
| `RunningToolCall`（`assistant-step` 里的 running tool） | `KiluxTurnStream.runningTools` | 工具调用开始时落「运行中」行，按 callId 回填结果 |
| `dsh-session` 的 batch publication | `KiluxTurnStream` 的 `Poster` + `PUBLISH_MS = 60` | 数据先改，UI 最多每 60ms 收一次通知 |
| `AssistantMarkdown` 的块级 memo / `MarkdownText streaming` | `KiluxChatAdapter.bindAssistantBlocks()` | 流式期间按块签名复用已完成块，只重画尾块 |
| `use-chat-scroll` / `use-scroll-follow` 的跟随尾部 | `KiluxAgentActivity.scrollToEnd()` | 跟随尾部时按最后一行底边增量 `scrollBy`，不重启动画 |
| SSE 增量 | `KiluxEventCoalescer` | `chunk` 与 `reasoning` 在读线程各自合并成批，类型切换先 flush 保序 |

## 职责边界

- `KiluxEventCoalescer`：传输层合并（读线程）。
- `KiluxTurnStream`：一轮的流式状态机（正文/思考/工具/轮末改动卡），不含任何 Android View 依赖；
  重绘通过 `Sink` 回到 UI 线程，调度通过 `Poster` 注入，单测可用手动时钟驱动。
- `KiluxChatAdapter`：纯粹的渲染 + 折叠/动作行标记；流式行按 `ChatItem.streaming` 走增量 markdown。
- `KiluxAgentActivity`：把会话事件交给 `stream`，自己只处理会话/审批/用量/回滚/滚动等 UI 事务。

## 与 DSH 的已知差异

- DSH 的工具调用输出（bash 的 job 输出）有独立的 jobs 面板可实时看；原生内核只在工具开始/结束
  各发一个事件，所以工具卡片仍是「运行中 → 结果」两段。要做逐行流式需要在 `AgentEvent` 里新增
  增量事件并让 `bash` 用管道边读边发。
- 原生没有 DSH 的 Host 改动摘要接口，改动卡的行数来自 `write`/`edit` 工具参数的累计，是近似值。
