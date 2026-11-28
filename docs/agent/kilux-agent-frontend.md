# Kilux Agent 前端：浏览器调试版

`refs/deepseek-harness-master/apps/web/kilux-app.html` 是接入页：**界面全部是 DSH 自己的组件**，
数据来自模拟器（或手机）里运行的 `kilux-agent`。

## 数据流

```
输入卡（DSH InputBar） --POST /v1/sessions/{id}/turns--> kilux-agent（Rust）
对话流（DSH ChatView） <--SSE /v1/events-----------------  kilux-agent
```

页面通过 `vite preview` 的 `/kilux-agent` 代理访问 `127.0.0.1:7878`（Android WebView 里是同源，不需要代理）。

## 事件 → 转录节点

| kilux-agent 事件 | 页面里的处理 |
|---|---|
| `user {text}` | 新 turn，追加 `user` 节点（`content: [{type:'text'}]`） |
| `turn_start` | `running = true` |
| `chunk {text}` | 累加到 `partial`，流式渲染 |
| `tool {name,args}` | 追加 `runningCalls`（`phase:'start'`） |
| `tool_result {name,content}` | 落成 `tool-result` 节点（带 `turn`、`callTime`） |
| `turn_end` | 收尾：`turnEnds`/`turnTimings` 落库，`partial` 转成 `assistant` 节点 |
| `error {message}` | 追加 `turn-error` 节点 |
| `usage {used,threshold,window}` | DSH `ContextMeter` 的 `contextPressure`（底部占比环） |
| `compacted {seq,summary_event_seq,shadowed_item_count,shadowed_token_count,time}` | DSH `CompactionNodeView` 的 `compaction` 节点；点击标记 → `GET /v1/sessions/{id}/compaction?seq=` → DSH `SummaryPreview` 面板 |
| `command {name,text,ok}` | DSH `CommandNodeView` 的 `command` 节点（`/permission`、`/compact` 的结算行） |
| `approval {request}` | DSH `ApprovalCard`（等待审批 / 拒绝 / 允许一次） |
| `approval_settled {id,approved}` | 关闭对应审批卡 |

节点结构直接复用 DSH 的 `chatSnapshotFixture` 约定，所以 `ChatView` 不需要任何改动。

## 复用方式（不是仿写）

- `apps/web/src/copies/ui-chat/tests/chat-view.client.spec.tsx`：`makeHarness()` 原本是测试装配，
  现在 `export` 出来直接给页面用；额外加了 `setToolCard()` 钩子，只替换工具卡渲染。
- `apps/web/src/copies/ui-conversation/tests/input-bar.client.spec.tsx`：`bench()` 构造的输入卡，
  `BenchOptions.sink` 让提交打到 kilux-agent。
- 工具卡：`@deepseek-ai/dsh-client-ui-tool` 的 `ToolRow` 原件，文案走
  `ui-conversation` 的 `zh` 词典（输入/输出/…）。
- 权限：`@deepseek-ai/dsh-client-ui-permission-presets` 的 `PermissionSelect` 原件放进输入卡的
  `conversation.input.permission` 槽；选中后提交的就是 DSH 自己的命令行 `/permission <preset>`。
- 审批：`@deepseek-ai/dsh-client-ui-approval` 的 `ApprovalCard` 原件，答案走 `POST /v1/approvals`。
- 上下文占比：`@deepseek-ai/dsh-client-ui-conversation` 的 `ContextMeter` 原件，单独一个 React 根，
  这样 `usage` 事件能直接触发重绘。
- 压缩摘要：`@deepseek-ai/dsh-client-ui-sidebar-documentpreview` 的 `SummaryPreview` 原件
  （DSH 的「上下文摘要」面板），喂 `summaryMarkdown` 参数即可。
- `setCompactionOpener()` 是给 `makeHarness()` 加的第二处钩子：标记点击时向 kilux-agent 取摘要。

## 跑起来

```sh
# 1. kilux-agent（模拟器里）
adb -s emulator-5554 shell "run-as com.termux env HOME=/data/data/com.termux/files/home \
  KILUX_WORKSPACE=/data/data/com.termux/files/home/kilux-workspace \
  KILUX_BASE_URL=http://10.0.2.2:8787/v1 DEEPSEEK_API_KEY=mock \
  files/kilux-agent serve --port 7878 --auto-approve"
adb -s emulator-5554 forward tcp:7878 tcp:7878

# 2. 前端
cd refs/deepseek-harness-master/apps/web
npx vite build --config vite.kilux.config.ts
npx vite preview --config vite.kilux.config.ts --port 8092 --host 127.0.0.1
# http://127.0.0.1:8092/kilux-app.html
```

## 已验证

一次真实对话（模拟器内执行 `pwd && ls -1 | head -5`）：

- 用户气泡「看看当前目录」+ 时间 + 复制按钮
- `已完成，用时 1秒` 折叠组
- 工具行 `bash · pwd && ls -1 | head -5`，展开后「输入 / 输出」两块，输出是设备上的真实路径
- 助手 markdown 正文 + 时间 + 分支按钮
- 底部输入卡（DSH 原版，28px 圆角 + 描边环 + 阴影）

## 新会话

抽屉里 DSH 侧栏的「新会话」胶囊点击后：

1. `POST /v1/sessions` 建一个新会话；
2. 中断旧的 SSE 流（`AbortController`），清空转录节点、turn 计时、序号；
3. 用新会话 id 重开 `/v1/events`。

之后发的消息就落在新会话里。已验证：会话一有内容 → 点胶囊 → 对话区清空、抽屉关闭 →
再发一条 → 走的是新会话。

## 侧栏（分组菜单 / 搜索 / 顶部入口）

- 顶部三行 `插件 / 自动化任务 / 更多`：图标 + 文案，样式对齐侧栏。`插件` 已接原生插件页（`KiluxPluginsActivity`），
  `自动化任务 / 更多` 仍是空操作（对应面板还没接）。
- `工作区` 标题右侧两个图标：搜索、分组菜单。
- 搜索：胶囊输入框（放大镜 + 清除 ×），按会话标题子串过滤，实测 30 → 20。
- 分组菜单：直接抄 `ui-workspace` 的 `ViewOptionsMenu`（同一个 `Menu` 组件、同一批图标和文案）：
  - 分组方式：按工作区 / 按工作区树 / 单列表 —— 三种都生效（单列表隐藏项目行）
  - 排序方式：手动排序 / 最近更新（默认按 `updatedAt` 降序）
  - 筛选会话：隐藏已归档 / 全部对话 / 仅显示已归档（kilux-agent 还没有归档字段，三者行为相同）

## 侧栏（项目分组）

结构对齐 DSH：`工作区` 小节标签 → 项目行（折叠箭头 + 文件夹图标 + 项目名）→ 缩进的会话行。

- 项目名来自 kilux-agent：`GET /v1/sessions` 现在带 `workspace`，前端取路径最后一段（`kilux-workspace`）。
- 折叠：点项目行切换 `aria-expanded`，收起时隐藏全部会话行（实测 30 → 0）。
- 目前只有一个项目，因为 kilux-agent 的所有会话都跑在同一个 workspace 里；要真分组得让会话记录自己的 cwd。

## 侧栏（真实会话列表）

抽屉内容 = DSH 侧栏外壳（wordmark + 「新会话」胶囊）+ DSH 的会话行组件。

- 后端：`GET /v1/sessions` 现在除了 `sessions`（id 数组）还返回 `items: [{id, title, updatedAt}]`，
  `title` 取该会话第一条 user 消息（40 字截断），`updatedAt` 取文件 mtime。
- 打开旧会话：`GET /v1/events?session=<id>&after=0` 在没有内存日志时，把 JSONL 里记录的消息
  投影成 `user → turn_start → chunk → turn_end` 事件回放；有内存日志时只回放日志（避免重复）。
- 前端：行用 `@deepseek-ai/dsh-client-ui-workspace/src/client/rows/Rows.tsx` 的 `SessionNodeItem`
  渲染，挂进侧栏自己的 `[data-slot="sidebar.workspaces"]` 出口；点行 → 中断旧流、清空转录、
  订阅新会话；「新会话」→ `POST /v1/sessions` 并插入一行。
- 空会话（没有 user 消息、标题仍是「新会话」）不列出；最多 30 条。
- wordmark 文案：在 bench 注册字典前改 `commonZh['brand.localBuild'] = 'Kilux'`。

## 侧栏（旧说明）

`#menu` 打开抽屉，里面的列是 DSH 原版 `sidebar`：
`copies/ui-sidebar/tests/sidebar-snapshot.client.spec.tsx` 的 `bench()` 给出
`SlotTestRuntime`，`renderSlot('sidebar', { collapsed:false, width:300, drawer:true })`
直接挂进 `#drawer`。目前内容仍是 fixture（`DSH 本地构建` / `新会话`），接入真实会话列表是下一步。

## 构建 DSH 编译产物（可选）

整客户端装配（`apps/web/tests/assembled-boot.ts`）需要 `lib/client.js`：

```sh
cd refs/deepseek-harness-master
export HOME=$PWD/../.toolchain/home
export PATH=$PWD/../.toolchain/pnpm/node_modules/.bin:$PATH
export npm_config_store_dir=$PWD/../.toolchain/pnpm-store
export npm_config_verify_deps_before_run=false
export DSH_CLIENT_COMMIT_HASH=0000000   # 本目录不是 git 仓库，跳过 rev-parse
pnpm run build:artifacts
```

`apps/web/tsconfig.json` 的 `exclude` 里加了 `src/copies` 和 `src/kilux-*`，
否则拷贝进来的测试代码会让 `client compiler` 这道门失败（TS2883）。

## 运行中状态

`turn_start` / `tool` 事件会挂一个空的 running step（`partial: { turn, step: 1, blocks: [] }`），
DSH 就自己画出「深度求索中 ···」那一行；`turn_end` 收尾后变成「已完成，用时 N 秒」。
实测一条消息的状态序列：

```
空 → 「看看当前目录 / bash · pwd && ls -1 | head -5 / 深度求索中 …」
   → 「已完成，用时 1秒 / 助手正文」
```

## 模拟器重启后

`10.0.2.2` 在模拟器重启后经常 `Network is unreachable`，改用 `adb reverse` 更稳：

```sh
adb -s emulator-5554 reverse tcp:8787 tcp:8787
# kilux-agent 里 KILUX_BASE_URL=http://127.0.0.1:8787/v1
```

`adb forward tcp:7878 tcp:7878` 也要重建（重启会清掉端口映射）。
