# 流式输出重构设计（对齐主流 Android 方案）

- 日期：2026-11-29
- 状态：待评审
- 分支：`refactor/streaming-mainstream`（从 `refactor/streaming-dsh` 拉出）
- 关联：[streaming.md](../../architecture/streaming.md)、[native-ui-parity.md](../../agent/native-ui-parity.md)

## 1. 背景

当前实现已经具备流式主链路（SSE 增量 → 合并 → 60ms 发布 → 按块增量渲染），但最近三个用户可见问题都出在“结构变化 + 滚动”这一层：

1. 轮次结束时视图跳到会话顶部（或跳到第一条消息顶部）。
2. 流式中上划后仍被贴底逻辑抢走滚动；或反过来无法退出跟随。
3. 流式正文出现未闭合 Markdown 标记的原始字符（`**`、`` ` ``、`[label`），闭合时才突然变样式。

代码层面的直接原因：

- `scrollAnchor()` 只记录“位置索引”，`restoreScrollAnchor()` 用旧索引在重建后的新列表上取项；折叠工具行后索引错位。
- 折叠/展开、加载、失败清理等结构变化普遍使用 `notifyDataSetChanged()`；`LinearLayoutManager` 在整表失效后可能丢失锚点，随后 `scrollBy` 也救不回来。
- 解码后的 markdown 直接交给渲染器，未闭合语法按普通文本显示。
- 跟随/退出跟随依赖触摸 + `onScrollStateChanged` 的组合，程序化滚动与布局变化会参与判定。

## 2. 调研结论

Android 上的流式输出本质是四层流水线，社区实现（Markwon/Compose 渲染器、DevoxxGenie、KMP Markdown、Enriched Markdown）在以下做法上一致：

| 层 | 主流做法 | 我们现状 |
|---|---|---|
| 传输 | OkHttp/SSE 逐行读，`readTimeout(0)`；增量回调 | 已做（SSE + coalescer） |
| 合帧 | 50–100ms 批量刷新；首 token 立即；结束/中断无条件 flush | 已做（SSE 50ms + publish 60ms） |
| 解析 | 按块解析；只解析/重绘尾部；未闭合语法临时补齐或隐藏；代码块闭合前不启用复制/高亮 | 按块渲染已做；未闭合修复缺失；解析仍是全量 `split("\n")` |
| 渲染+滚动 | 尾部只重绘；结构变化用 DiffUtil/range 通知；底部锚点跟随；用户上划立即退出；流式期间禁用动画 | 尾部重绘已做；结构变化用 `notifyDataSetChanged`；锚点用索引；无“回到底部”入口 |

结论：不需要换渲染框架（WebView/Compose）。需要补齐的是**解析尾部修复、结构更新的增量通知、基于内容身份的滚动锚点**三件事。

## 3. 目标 / 非目标

**目标**

1. 轮次结束时，视口不因折叠、过程头出现、运行行消失而跳变；正在阅读时内容不上移，正在跟随时始终贴底。
2. 流式中用户上划立即退出跟随且不被抢回；回到底部后可恢复跟随。
3. 流式正文不出现未闭合的 `**`、`` ` ``、`~~`、`[label` 原始标记；结束后与完整 Markdown 渲染一致。
4. 结构变化全部走 DiffUtil/range 通知，流式热路径仍是单行 `notifyItemChanged`。
5. 新增逻辑可用 JVM/Robolectric 单测覆盖；现有 181 个测试保持绿色；输出 debug APK 供真机验证。

**非目标**

- 不换 Compose/WebView，不引入第三方 Markdown 库。
- 不做逐字打字机动画、渐显动画、shimmer。
- 不改 SSE 协议、不改 kernel 事件模型、不做工具输出逐行流式。
- 不做真正的增量解析（先测量；超过帧预算再单独立项）。
- 不改版本号（`KILUX_NO_VERSION_BUMP=1`）。

## 4. 目标架构

```
SSE bytes
  └─ KiluxClient (reader thread) ── KiluxEventCoalescer ── 50ms flush
        └─ KiluxTurnStream (state machine, 60ms publish)
              ├─ partial assistant text ──► KiluxChatAdapter.updateAssistant
              │        └─ KiluxMarkdownTail.repair (only while streaming)
              │              └─ KiluxMarkdown.blocks ──► block views (tail only)
              ├─ tool/reasoning rows ──► adapter structural ops ──► KiluxVisibleDiff
              └─ endTurn ──► Activity.finishTurn
                       ├─ KiluxScrollController.record()
                       ├─ stopRunningRow()
                       ├─ adapter.setTurnExpanded() (DiffUtil, no notifyDataSetChanged)
                       └─ KiluxScrollController.restore(anchor)  // after next layout
```

新增/修改单元：

| 单元 | 职责 | 依赖 |
|---|---|---|
| `KiluxMarkdownTail`（新） | 只对流式文本做尾部修复：补齐/截断未闭合行内标记；检测未闭合代码围栏 | 无 |
| `KiluxMarkdown.Block.open`（改） | 标记未闭合代码块，渲染层据此隐藏复制按钮 | 无 |
| `KiluxVisibleDiff`（新） | 可见行的 DiffUtil Callback，按内容身份比较 | `ChatItem` |
| `KiluxChatAdapter.applyVisible(Runnable)`（改） | 结构变更统一入口：快照 → 变更 → Diff 派发 | DiffUtil |
| `KiluxScrollController`（新） | 跟随状态机、尾部滚动数学、内容身份锚点、布局后恢复 | RecyclerView/Adapter |
| `KiluxAgentActivity`（改） | 用 controller 替换 `tailScroll`/`scrollAnchor`/`restoreScrollAnchor`；`finishTurn` 顺序 | controller |
| `KiluxScrollTrace`（新，debug） | 滚动诊断日志（tag `KiluxScroll`） | BuildConfig |

## 5. 行为不变量

- **I1** 流式文本只追加；同一轮内 `item.text` 单调增长。
- **I2** 每次发布最多重绑最后一块；前面块的视图不重建。
- **I3** `item.streaming == true` 时，渲染输入必须是修复后的文本；`false` 时使用原文。
- **I4** 结构变化（折叠、加载、删除、失败清理、批量回放）不得调用 `notifyDataSetChanged`；统一走 DiffUtil/range 通知。
- **I5** `following == true` 时，任何内容/内边距变化后，下一帧内最后一行底边贴住视口底边（允许 1px 误差）。
- **I6** `following == false` 时，内容增长或结构变化不得移动当前阅读位置（以首个可见 `ChatItem` + 顶部偏移为准）。
- **I7** 轮次结束时：过程头在原位出现，正在阅读的轮次上方内容不动；运行指示行（列表外）消失只影响底部留白。
- **I8** 程序化滚动不得改变跟随意图；只有用户触摸/拖拽/惯性上划才退出跟随。

## 6. 关键决策

**D1 未闭合标记用“临时补齐”，不用“隐藏尾部”。** 补齐后文字立即以最终样式出现（`**bold te` → 粗体），符合 DSH/主流聊天应用观感；隐藏尾部会让文字延迟出现，且难以处理代码块。代码围栏保持渐进显示（`open` 标记），因为隐藏整段代码的体验更差。单星号斜体、三重强调不做修复（渲染器本身不支持，避免误判）。

**D2 尾部滚动用“最后一行底边数学”，不引入 sentinel 行。** `scrollBy(0, last.getBottom() - (height - paddingBottom))` 在布局完成后执行，结果确定；不改变 adapter 行数，测试与现有历史加载逻辑不受影响。若真机仍出现 1px 级漂移，再评估 sentinel（记录在风险中）。

**D3 DiffUtil 只用于结构变化。** 流式热路径继续 `notifyItemChanged(position)`；DiffUtil 仅在 `setTurnExpanded`、`collapseTurns`、`remove`、`failRunningTools`、`replace`、`endBatch`、偏好重排时使用。避免每 60ms 计算 diff。

**D4 保留现有两级合帧（50ms/60ms）。** 传输层已经解决“只在边界事件刷新”的问题，不属于本次重构范围；合并定时器收益低、回归风险高。

**D5 新增“回到底部”按钮作为可选 UI。** 默认实现：`following == false` 且列表非空时显示，点击恢复跟随。若评审认为不需要，删除该任务即可，不影响其他任务。

**D6 增量解析延后。** `KiluxMarkdown.blocks()` 每次全量 `split("\n")`，在典型回复长度（<50KB）下成本可接受。先加测量任务；只有 p95 超过 4ms/帧才做“稳定前缀缓存”优化。

## 7. 数据流与顺序

**流式 chunk**

1. `KiluxClient` 读到 delta，`KiluxEventCoalescer` 合并（现有）。
2. `KiluxTurnStream.chunk()` 累积；60ms poster 触发 `publishPending()`。
3. `Sink.updateRow(assistantItem)` → `adapter.notifyItemChanged(assistant)`。
4. `onBindViewHolder` → `bindAssistantBlocks()`：`repair`（streaming）→ `blocks()` → 只重建最后一块。
5. 若 `following`，`KiluxTurnStream` 的 `scrollToTail` 回调 → controller 在下一帧贴底。

**轮次结束**

1. `finishTurn(endedTurn)` 先 `anchor = controller.record()`（存 `ChatItem` 引用 + 顶部偏移）。
2. `stopRunningRow()`（列表外视图，不动 adapter）。
3. `adapter.setTurnExpanded(...)` 或 `notifyItemChanged(header)`：DiffUtil 派发。
4. `controller.restore(anchor)`：`following` → 布局后贴底；否则 → 布局后按身份找回 `ChatItem` 并 `scrollToPositionWithOffset`。
5. 之后才做 `markRead/refreshPermission/refreshStats`，避免二次布局打断。

## 8. 错误与边界

- 任意前缀输入不得让 `repair` 抛异常；扫描 O(n)，不递归。
- 未闭合围栏：保留原文，`Block.open=true`，隐藏复制按钮；闭合后下一次发布恢复。
- DiffUtil 计算或派发异常：捕获后降级为 `notifyItemRangeChanged(0, count)`（仅一次，记日志），不吞掉崩溃日志。
- Activity 已销毁：controller 的延迟任务检查 `isFinishing()/isDestroyed()`。
- 列表为空、仅历史行、仅有过程头：`record()` 返回 null，`restore` 退化为贴底。
- 内边距变化（运行行出现/消失、输入卡长高）：`bottomStack` 布局回调里若 `following`，安排一次贴底。

## 9. 测试策略

- JVM：`KiluxMarkdownTailTest`（修复表 + 任意前缀性质）、`KiluxMarkdownTest`（`open` 标记）、`KiluxVisibleDiffTest`（身份/内容比较）、`KiluxScrollMathTest`（尾部位移、锚点解析）。
- Robolectric：adapter 结构变更的通知序列（`AdapterDataObserver` 记录，不出现 `onChanged`）、块视图复用（同一 `TextView` 实例）、布局包含新按钮。
- 手工：模拟器 + `tools/demo/mock_deepseek.py`（扩展长文流式响应），四个场景：贴底流式、上划后结束、折叠时阅读、工具审批；`adb logcat -s KiluxScroll` 留证。
- 回归：`./gradlew :app:testDebugUnitTest` 全绿；debug APK 构建成功。

## 10. 验收标准

1. 四个手工场景中，I5–I8 全部成立；无“跳顶部”。
2. 流式过程中肉眼看不到未闭合的 `**`、`` ` ``、`~~`、`[label`。
3. `grep notifyDataSetChanged KiluxChatAdapter.java` 只允许出现在明确的整表替换场景（目标：0 处；字体变更改用 range change）。
4. 新增测试 ≥ 12 个，全部通过；原 181 个测试不回归。
5. `docs/architecture/streaming.md`、`docs/agent/native-ui-parity.md`、changelog 更新。

## 11. 风险

- Robolectric 对 RecyclerView 布局/滚动模拟不完整：滚动数学用纯函数测试，集成行为靠模拟器验证。
- `afterNextLayout` 在无布局请求时可能不触发：helper 先 `requestLayout()`，并带 32ms 兜底 post。
- DiffUtil 的 `areItemsTheSame` 依赖 `ChatItem` 身份：若会话重放创建新对象，需要 `turnKey/id` 兜底；测试覆盖重放场景。
- 修复规则可能误伤合法文本（如单个 `*` 乘法）：只修 `**`/`` ` ``/`~~`/链接；剩余边界写进文档。
- 用户当前 APK 与重构后 APK 行为差异需要重新验证，不能把“未复现”当成已修复。
