# 原生 UI 与 DSH 的对照表（数值全部从源码抄，不靠目测）

每一行都写明出处；改原生布局前先看这里。单位：DSH 用 px，原生用 dp，按 1:1 落地。

## 侧栏会话行 `ui-workspace/src/client/rows/Rows.module.css`

| 元素 | DSH 值 | 出处 |
| --- | --- | --- |
| 行高 | `height: 32px` | `.sessionRow` |
| 行内边距 | `padding: 0 8px`，起始 = `--dsh-sidebar-row-padding(12px) - --dsh-sidebar-paint-inset(3px)` = **9px** | `.sessionRow` |
| 圆角 | `--dsw-radius-md` = **12px** | `.sessionRow` |
| 选中底色 | `--dsw-alias-interactive-bg-hover` = `rgba(38,49,72,.06)`（浅色） | `.sessionRow.selected` |
| 状态点槽位 | `16px × 20px` | `.slot` |
| 标题 | **14px / 20px**，`margin: 0 12px 0 6px`（`--dsh-sidebar-label-gap` = 6px） | `.title` |
| 时间 | **10px / 16px**，tertiary | `.time` |
| 右侧静止组 | `gap: 6px`（时间 + 置顶标记） | `.rowResting` |
| 行内动作组 | `gap: 12px`，`margin-left: 1px`，仅 hover / 菜单打开时显示；hover 时静止组隐藏 | `.rowActions`、`.sessionRow:hover` |
| 动作按钮 | **24 × 24**，图标 **14 × 14**，`margin: -4px` | `.iconButton` |

## 状态点 `ui-primitives/src/StateDot.module.css` + `StateDot.tsx`

| 状态 | 表现 |
| --- | --- |
| `done`（有未读/完成） | 6px 实心点，`--dsw-alias-state-success-primary` = `rgb(34,197,94)` |
| `warning`（等待审批/回答） | 6px 实心点，`--dsw-alias-state-warn-primary` = `rgb(245,158,11)` |
| `error` 失败 | 6px 实心点，`--dsw-alias-state-error-primary` = `rgb(242,90,90)` |
| `idle` 空闲 | 6px 实心点，`--dsw-alias-state-idle-primary`，侧栏里 idle 不显示 |
| `ongoing` 运行中 | **圆环 + 旋转弧**（唯一非实心点），`label-tertiary`，1.5s 一圈 |

实心点是 10px 槽位里的 6px 圆（`inset: 20%`）。

## 输入卡 `ui-conversation/src/client/skeleton/InputBar.module.css`

| 元素 | DSH 值 |
| --- | --- |
| 卡片 | `gap: 12px`（输入区与按钮行之间）、`padding-top: 8px`、圆角 `--dsw-radius-panel` = **28px**、底色 `--dsw-specific-input-major` = 白（浅色）、hairline `rgba(0,0,0,.1)` |
| 输入文字 | 14px / 24px |
| 按钮行 `.row` | `padding: 4px 8px 8px`、`gap: 12px`、`justify-content: space-between` |
| 左侧 `.tools` | `gap: 12px`：＋ 按钮，然后权限（PermissionSelect）、Plan |
| ＋ 按钮 `.add` | **32 × 32**，圆形，`--dsw-specific-selector` = `rgb(245,246,247)` |
| 模型槽 `.standardControls` | `gap: 12px`：模型选择器 → 发送 |
| 发送 `.primary` | **32 × 32**，圆形，`--dsw-alias-button-info-fill` = `rgb(122,170,255)`，白色箭头 |
| 窄容器 | 权限 chip 退化为**只有图标**（`@container` 规则） |

## 用户气泡 `ui-primitives/src/UserMessageBubble.module.css`

| 元素 | DSH 值 |
| --- | --- |
| 气泡 | `padding: 10px 16px`、圆角 `--dsw-radius-xl` = 20px、底色 `--dsw-specific-bubble` = `rgb(237,243,254)`、14px / 22px |
| 用户块 | `.userRow` 列方向 `gap: 6px`，气泡与动作行右对齐；`.userStack` `gap: 8px` |

## 代码块与表格

- 代码块：等宽 12px / 19px，卡片底色 `--dsw-alias-markdown-code-block`，顶栏语言 + 复制。
- 表格：13px / 22px，表头 500 字重。

## 文件改动卡 `ui-deliverables/src/client/ChangedFiles.{tsx,module.css}`

| 元素 | DSH 值 | 出处 |
| --- | --- | --- |
| 卡片 | `margin-top: 4px`、0.5px `border-l2`、圆角 `--dsw-radius-lg` = **16px**、底色 `bg-layer-1`、`overflow: hidden` | `.card` |
| 表头 | 高 **60px**、`padding: 8px 10px`、`gap: 10px`、底色 `--dsw-alias-card-fill`（浅色 `#FAFAFA`） | `.header` |
| 图标块 | **40 × 40**、圆角 **10px**、0.5px `border-l1` 描边、底色 `card-tile-fill`（浅色 50% 白） | `.tile` |
| 标题 | **13px / 20px**、字重 500；多文件「已编辑 {count} 个文件」，单文件「已编辑 {basename}」 | `.title`、`locales.ts` |
| 表头计数 | **10px / 16px**、tertiary、等宽；`+A` 绿（state-success `#22C55E`）、`-D` 红（state-error `#F25A5A`） | `.statCounts`、`.added`、`.deleted` |
| 文件行 | `padding: 7px 18px 7px 14px`、最小高 **24px**；路径 12px tertiary 单行省略；计数 11px 等宽 | `.row`、`.path`、`.counts` |
| 折叠 | 超过 **4** 个文件才折叠；折叠行 `padding: 10px 18px 10px 14px`、12px tertiary、折角 14px；文案「全部 N 个文件」/「收起」 | `COLLAPSED_ROWS`、`.toggle` |
| 单文件 | 只有表头，不出现文件列表和折叠行 | `ChangedFiles.tsx` |

数据来源：原生没有 DSH 的 Host 改动摘要接口，改为把一轮里的 `write`/`edit` 工具调用
按文件累计 `+/-` 行数（`KiluxFileChanges`），路径缩成工作区相对路径；同一文件多次编辑
的行数相加，和 DSH 的「整轮基线 diff」是近似关系。失败的编辑不计入。

## 轮次过程头与运行指示 `ui-chat/src/client/chat/TurnProcessNodeView.module.css` + `RunningStatus.tsx`

| 元素 | DSH 值 |
| --- | --- |
| 过程头（只在轮次 closed 后出现） | 高 **33px**、`padding: 0 0 8px`、`border-bottom: 0.5px border-l2`、14px tertiary、折角 14px `margin-left: 4px`；文案「已完成，用时 …」/「已停止」/「处理失败」 |
| 运行指示行（运行中替代过程头，贴在最新内容下面） | footer 槽位 16px 偏移 + 28px 行；= 分隔线 + 文案「深度求索中，用时 N 秒 ···」（`chat.deepDivingFor`），带 shimmer 与鲸尾动画 |
| 原生落地 | `ChatItem.RUNNING` 行（`item_chat_running.xml`）：0.5dp 分隔线 + 13sp tertiary 文案，1 秒时钟；`ChatItem.TURN` 在 `endedAt == 0` 时整行隐藏；运行中工具行右侧加「运行中」标签 |
| verbose（完全展开） | 过程头不折叠、思考行默认展开正文；原生在 Sink 收行时按 `KiluxPrefs.TRANSCRIPT=verbose` 设置 `expanded` |

## 流式输出与卡顿

DSH 的做法是在浏览器端增量渲染 markdown（`MarkdownText streaming`、块级 memo），
并让 session 事件按批发布；原生没有 React 的 memo，对应做法是：

- **正文真流式**：`chunk` 一到就追加到同一条助手行（`pendingAssistant`），不再攒到 step
  边界才落一条；step/turn 边界才把这条行标成非流式并整条重排一次 markdown。
- **节流重绘**：正文/思考的增量只改数据，最多每 **60ms** 通知一次 RecyclerView
  （`STREAM_PAINT_MS`）；逐 token `notifyItemChanged` 会让每帧重新测量加重绘，反而卡。
- **增量 markdown**：流式期间只有最后一块会变，`bindAssistantBlocks()` 按块签名复用
  前面的 View，只重画尾块；落定后整条重排一次。
- **贴底不重启动画**：跟随尾部时按最后一行底边的增量 `scrollBy`，不再每个 token 调
  `smoothScrollToPosition`（反复启动平滑滚动会抖）。
- **SSE 合并**：`chunk` 和 `reasoning` 两种增量都在读线程合并成一批再投 UI 线程，
  两种类型交替时先 flush 前一种，保证转录顺序；单批上限 16KB。
- 工具步骤：调用开始就出现「运行中…」行，输出在内核返回结果后一次性填上。内核目前
  只在工具开始/结束时各发一个事件（`AgentEvent::Tool` / `ToolResult`），bash 输出
  还不是逐行流式的；要做需要内核新增增量事件。

## 待办（还没照抄到位的）

- 侧栏行 hover 才出现的动作组：原生没有 hover，用「选中行」替代，需要在实现里注明。
- `--dsh-content-font-size` 这类随设置变化的量，原生先固定为默认值 14。

## 本轮已按上表改掉的偏差

| 位置 | 之前 | 现在（= DSH） |
| --- | --- | --- |
| 会话行高 | ~40dp（上下各 9dp padding） | **32dp**（`minHeight=32dp`，无竖向 padding） |
| 会话标题 | 15sp | **14sp** |
| 会话时间 | 12sp | **10sp** |
| 动作按钮 | 26dp 图标、2dp 间距 | **24dp 按钮 / 14dp 图标 / 12dp 间距** |
| 选中底色 | #F1F2F4、10dp 圆角 | **#F2F3F4（interactive-bg-hover 叠白）、12dp 圆角** |
| 输入卡 ＋ / ↑ | 36dp、4dp 间距 | **32dp、12dp 间距** |
| 输入卡行内边距 | 4/0/4 | **4 / 8 / 8** |
| 输入区与按钮行 | 无间距 | **12dp** |
| 权限 chip | 始终带文字 | 窄容器（<400dp）只留盾牌图标 |
| 模型标签 | 只有模型名 | **模型 + 推理等级**（`DeepSeek-V4.1-Flash High`） |

## 状态点与运行期设置（后端配套）

- `GET /v1/sessions` 每项新增 `running` / `pendingApproval` / `unread`；
  `POST /v1/sessions/{id}/read` 记录已读时间点（写进会话日志的 `read` 行）。
- `GET/PATCH /v1/config` 支持 `model` / `reasoning` / `subagents`，
  `PATCH` 会写 `~/.kilux/settings.json` 并立即作用到 provider（`reasoning_effort` 随请求发出）。

## Markdown（`ui-primitives/src/markdown/MarkdownText.module.css`）

| 元素 | DSH 值 | 原生实现 |
| --- | --- | --- |
| 正文 | 14/24 | 14sp，行高倍率 24/14 |
| h1 / h2 / h3 | 21/30、19/28、18/26（700），上下 32/16 | 同值，按 level 取字号与行高 |
| h4 | 14/24（600），上下 16 | 同 |
| 段落 | 上下 16px | 块间 16dp（首块 0、末块 0） |
| 列表 | 左缩进 18px，项间 6px，标记色 label-secondary | 悬挂缩进 18dp，项间 6dp |
| 引用 | 左边框 2px + 左内边距 14px | 2dp 竖条 + 14dp 内边距 |
| 分割线 | 0.5px，上下 32 | 1dp 线，上下 32dp |
| 行内代码 | 12/19、底 markdown-inline-code、0.5 边框、radius-sm、左右 5 | 圆角 span，左右 3dp |
| 表格 | **无底色**；th 13/22/500、td 13/22/400；单元格 10/16；首列不留左、末列不留右；仅单元格下边线 | 同（去掉了之前的浅底卡片） |

## 模型触发器（`InputBar` 的 model 槽）

- 按需求触发器**只保留机器人和折角**，不放模型名/等级文字（contentDescription 仍念完整值）。
- 点开是 DSH 的两级菜单：根菜单「模型 / 推理等级 / 启用智能体团队协作」；
  模型页按提供商分组（标题用 `displayName`）列出内核目录；推理页列出该模型的档位
  （DeepSeek 为 Off/Low/High/Max），当前档位打勾。
- 触发器和菜单都从 `/v1/config` 的 `models[]` 与 `/v1/providers` 读取，没有写死的候选。
- 选择写 `POST /v1/sessions/{id}/model`，按会话保存；切会话时用 `GET /v1/config?session=`
  恢复该会话的模型与推理档位，A 换模型不会改到 B。

## 侧栏其余部分（`apps/web/src/kilux-app.css` 的 kw-* 类）

| 元素 | web 值 | 原生实现 |
| --- | --- | --- |
| 导航容器 `.kw-nav` | `padding: 4px 8px 0` | 同 |
| 导航行 `.kw-nav-row` | `padding: 8px`、`gap: 8px`、圆角 8、字号 13、图标 14（secondary 色） | 同（`KiluxNavRow`） |
| 分区标题 `.kw-section` | `padding: 12px 8px 4px`、字号 12/20、tertiary | 同（`KiluxSectionLabel`） |
| 搜索框 `.kw-search` | `margin: 4px 8px 6px`、`padding: 6px 10px`、描边 0.5 `rgba(0,0,0,.16)`、圆角 10、字号 13 | 同（`bg_search`） |
| 分组行 `.kw-project` | `padding: 6px 8px`、`gap: 6px`、圆角 8、字号 13 | 同 |
| 图标按钮 `.kw-icon-button` | 24×24、圆角 6 | 同 |

### 实测量（模拟器 420dpi，1dp = 2.625px）

| 元素 | DSH 目标 | 实测 |
| --- | --- | --- |
| 会话行高 | 32dp | `[45,1033][767,1117]` = 84px = **32dp** |
| 状态点 | 10dp | 26px = **9.9dp** |
| 标题行盒 | 20dp | 51px = **19.4dp** |

导航行 `padding:8` + 13sp 文字 ⇒ 行距实测 88px ≈ 33.5dp，与 web 的 34px 一致。

导航行 `padding:8` + 13sp 文字 ⇒ 行距实测 88px ≈ 33.5dp，与 web 的 34px 一致。

### 工作区分组图标（三态）与终端图标

- 分组行（`item_workspace_group.xml`）的文件夹图标按 DSH `ui-workspace/Rows.tsx` 的
  `folderActive` 逻辑分三态：
  - **展开 + 当前会话所在工作区**：`ic_dsh_folder_open`，染 `kilux_workspace_active`
    （DSH `state-business-primary`：浅色 `#4176E6` = deepseek-500，深色 `#7AAAFF` = deepseek-400）；
  - **展开 + 非当前工作区**：`ic_dsh_folder_open`，染 `kilux_secondary`（灰色）；
  - **收起**：`ic_dsh_folder_close`，灰色。
- 点分组标题行折叠/展开（`collapsed` 集合按工作区名记在 adapter 里，刷新列表不丢；
  搜索时强制展开，避免结果被折叠藏住）；行本身带 ripple 与 `收起/展开工作区 X` 的读屏描述。
- 打开侧栏时会先拉一次 `/v1/sessions`，新建的工作区/会话立即出现在分组里。
- 侧栏「终端」图标换成用户给的 `>_` 提示符 SVG（`drawable/ic_terminal_prompt.xml`，
  1024 viewBox 用 `<group>` 等比缩进 24 视口并居中，填充沿用侧栏 secondary 灰）。

截图：`docs/reference/kilux-agent-ui/kilux-drawer-workspace-open-active.png`（蓝色打开，当前工作区）、
`kilux-drawer-workspace-collapsed.png`（灰色闭合）。

### 侧栏视图选项（`ui-workspace` 的 ViewOptionsMenu）

- 工作区标题右侧的滑杆按钮打开浮层（`KiluxViewOptionsMenu`），三组：
  **分组方式** 按工作区 / 按工作区树 / 单列表、**排序方式** 手动排序 / 最近更新、
  **筛选会话** 隐藏已归档 / 全部对话（显示已归档）/ 仅显示已归档；选中项右侧打勾。
- 行样式照 `ui-primitives/Menu.module.css` 的 dense：卡片内边距 4、行高 30、行内边距 `4px 8px`、
  图标 14、字号 13/20、分组标题 11/16 500、分隔线 0.5 且左右缩进 8。
- 「按工作区树」按相对 `~` 的路径排父目录先、按层级缩进；「单列表」不显示分组行；
  排序/归档筛选写进 `kilux_settings` 偏好，重启保留；手动排序提供长按拖动并持久化顺序。
- 打开侧栏会刷新一次 `/v1/sessions`，新建工作区立即可见。

### 设置四页统一

- 通用设置 / 模型 / Agent 预设 / 内置插件 都是页内 section（不再跳转独立 Activity）；
  预设与内置插件把原页面整页嵌进内容区（`KiluxPresetsPanel` / `KiluxBuiltinPluginsPanel`），
  隐藏原页的返回标题行，宿主仍是同一个设置页。选中项会自动滚进导航可见范围。
- 设置页右上角的关闭「×」改成返回箭头（`ic_dsh_arrow_left_outline`）。

### 设置页布局与模型提供商

- 设置顶栏改为「返回箭头 + 设置标题」在左、「打开配置文件」在右（箭头不再放最右）。
- 模型页照 DSH 的 provider 卡：名称 + 凭据点 + 编辑/删除；编辑体是 API 密钥（「？」帮助、
  `留空使用环境认证（ENV）` 占位、缺失环境变量的琥珀提示、可有「清除」）、自定义设置
  （API 地址 + 协议说明、三档重试策略 + 完整字段、模型目录）、底部取消/保存。
- 模型目录改成 DSH 的 DeepSeekModelsEditor：每行是拖动手柄 + 模型 ID + 显示名 + 展开折角 + 删除；
  展开后是「上下文窗口 / 最大输出 token 数 / 输入类型（文本/图片）」；支持「获取可用模型」勾选更新、
  ＋添加模型、恢复默认目录。数字接受 `256K`/`1M` 后缀。
- 重试策略是 DSH 的三档：默认（仅临时错误）/ 仅临时错误 / 所有错误；选具体档位后显示
  最大重试次数、8 个错误码复选、退避（初始延迟/最大延迟/抖动比例），保存后真的影响请求重试。
- 「添加模型提供商」带两个 tab（`第三方模型提供商` / `自定义模型 API`）：第三方从内核目录选择、
  填密钥/地址/重试/模型；自定义填 Provider ID、显示名、API 地址、API 协议（OpenAI Chat
  Completions / OpenAI Responses / Anthropic Messages / Gemini API）、密钥和至少一个模型。提供商、密钥、模型目录全部通过
  `/v1/providers` 真实创建/编辑，删除自定义提供商也会真的移除配置。
- 提供商目录与模型目录都由内核返回（`~/.kilux/providers.json`），首次启动是 DSH 的 DeepSeek
  两个模型；不再有 Java 侧写死的模型数组。

### 输入卡细节

- 模型触发器的折角移进 clickable 容器，整块（机器人 + 折角）都可点开模型菜单。
- 发送按钮取 DSH `button-info-fill`：浅色 `#4176E6`（deepseek-500）、深色 `#7AAAFF`（deepseek-400）。
- API 密钥字段补「？」帮助、`留空使用环境认证（DEEPSEEK_API_KEY）` 占位与缺失环境变量的琥珀提示；
  主按钮文字改用 `kilux_page`，深色主题下不再白底白字。

### 两个界面的菜单图标

- 聊天页保持**两条横线**（`ic_menu_two_lines`，随主题 tint）；终端顶栏是**三条横线**
  （`ic_hamburger`，`app:navigationIconTint` 固定白色，不随 day/night 变）。

## 聊天区其余部分（本轮从 CSS 抄到的）

消息动作行 `ui-chat/src/client/chat/MessageIconActions.module.css`：

| 元素 | DSH | 原生 |
| --- | --- | --- |
| 动作行高 | 28px | 28dp |
| 按钮间距 | `gap: 8px` | 8dp |
| 动作按钮 | 28×28，图标 15/16 | 28dp，图标 16dp |
| 用户侧时间 | 13px/24，右侧留 12px | 13sp，paddingEnd 12dp |
| 助手尾部时间 | 12px（13−1）/24，`margin-left: 8px` | 12sp |
| 尾部信息组间距 | `gap: 8px` | 8dp |

代码块 `ui-primitives/src/markdown/CodeBlock.module.css`：

| 元素 | DSH | 原生 |
| --- | --- | --- |
| 卡片圆角 | `--dsw-radius-lg` = 16px | 16dp |
| 卡片底色 | `--dsw-alias-markdown-code-block`（浅色 neutral-bluish-50） | `#F9FAFB` |
| 顶栏 | `padding: 9px 14px`，语言 11/18 mono | 同 |
| 正文 | `padding: 6px 22px 20px`，11/19 mono | 同 |
| diff 行 | 加 `+` 行 12% 绿、`-` 行 12% 红，左侧 3px 标记 | 同 |

聊天流间距 `ui-chat/src/client/chat/ChatView.module.css`：

| 规则 | DSH | 原生 |
| --- | --- | --- |
| 轮次头 | 上下各 16px | turn 项 paddingTop/Bottom 16dp |
| 流程行之间 | 4px | tool 项上下 2dp |
| 助手回复之前 | 12px | assistant 项 paddingTop 12dp |

Markdown 本轮新增：嵌套列表（`•` / `◦` / `▪` + 数字编号、每层 16dp 递增缩进）、任务项 `- [ ]` / `- [x]`（☐/☑）、删除线 `~~x~~`、**逐层嵌套引用**（每行独立块、按层级画竖条）、表格对齐（`:---` / `:---:` / `---:`）、链接使用 `--dsw-alias-link` 蓝色且不下划线、反斜杠转义（占位符保护后还原）。

## 输入卡命令菜单与模型触发器（本轮）

- **「＋」命令菜单**：分组与顺序照 `ui-commands/src/client/locales.ts`（`section.add` = 添加、`section.commands` = 指令），
  行样式取自 `PopupSelectView.module.css`（`padding: 5px 7px`、圆角 12、字号 12、图标 14、右侧说明 11sp tertiary）。
  当前条目：添加（文件 / 目标 / 计划）、指令（复制会话为 Markdown / 压缩 / 权限 / 模型 / 下载日志）；
  **反馈已按需求移除**。
  「文件」直接拉起系统文件选择器（DocumentsUI）；「压缩」调 `POST /v1/sessions/{id}/compact`；
  「下载日志」把会话 JSONL 复制到 `storage/downloads/`；「复制会话为 Markdown」调
  `GET /v1/sessions/{id}/markdown`，把内核排好的 Markdown 放进剪贴板（DSH 的
  `session-log-export` 格式：`# 标题` + `Session file:` 围栏 + `>` 引用提问 + `<details>` 折叠中间步骤 + 最终回复），
  文案与 DSH 一致（`Session 已复制为 Markdown`）。侧栏会话行的「⋯」菜单也加了同一条，紧跟「分叉会话」。
  四个浮层菜单（命令 / 会话 / 模型 / 权限）的卡片底色从写死的白改成 `kilux_bg_layer_1`，
  深色主题下不再白底白字；选中条目后浮层立即关闭。
- **模型触发器改为图标**：按需求不放文字，自绘 `ic_robot.xml`（天线 + 头 + 眼睛 + 嘴 + 上半身，
  1dp 线宽，20dp 尺寸），右侧仍保留折角；读屏用 contentDescription 念出「模型 + 推理等级」。
- **权限触发器**：`ui-permission-presets/PermissionSelect.module.css` 的 `height: 28px`、`padding: 0 4px 0 12px`、
  `gap: 4px`、图标 16px —— 已对齐。
- **审批卡**：`ui-approval/ApprovalPanel.module.css` 的 1px 琥珀描边、`radius-xl` 20px、条带 `10px 16px`
  （底色 `state-warn-tertiary`）、正文 `12px 16px 0`、标题 15/24、说明 13/20 mono、按钮行 `14px 16px`、间距 8 —— 已对齐。

> 与其他并行工作的约定：侧栏设置入口（齿轮）由设置界面那条线在改，本轮之后不再动
> `view_drawer.xml`、`SettingsActivity.java` 与任何 `settings_*` 布局。

## 轮次过程行与头部（本轮）

- **轮次过程行**：`ui-chat/src/client/chat/TurnProcessNodeView.module.css` ——
  高 `33px`、`padding: 0 0 8px`、**底部 0.5px 下边线**（border-l2）、字号 14、折角 14×14 且 `margin-left: 4px`
  （紧跟文字，不是靠右）、时长数字用等宽字体（`durationNumber` 的 tabular-nums + 等宽）。已逐项对齐。
- **聊天头部**：按需求去掉了标题下的 0.5dp 细线与 `Kilux` 文字，只保留汉堡按钮。
- **侧栏品牌行**：按需求去掉 fish 图标，只留 `Kilux` 文字 + 右侧折叠按钮
  （此文件与设置那条线共用，改动仅限于删除该 ImageView）。

## 聊天区宽度与留白（本轮，取自 token）

- `--dsh-chat-content-width: min(calc(100% - 32px), 880px)` → 手机端等于左右各 **16dp**
  （transcript 的 `paddingStart/End` 从 20dp 改成 16dp）。
- `--dsh-composer-side-clearance: 16px` → 输入卡外层左右 16dp、上 8dp。
- 侧栏顶部折叠按钮接上了 `drawerLayout.closeDrawers()`（之前点了没反应）。

并行分工写进了 `super-termux/COORDINATION.md`：聊天线的写作用域、设置线的写作用域，
以及 `view_drawer.xml` 这种共享文件只做最小替换的约定。

## 首屏 hero（本轮，`EmptyHero.tsx` + `HeroShell.module.css`）

DSH 的新会话首屏是：fish + 「Kilux」（26/32、500）+ 工作区胶囊（folder + 名称 + 折角，
`min-height: 28px`、`padding: 0 8px`、圆角 sm），整组居中，与输入卡间距 12。
原生已按此重做 `kilux_empty`：去掉原来的「有什么可以帮你的？」标题与两个建议胶囊，
改为 fish + 26sp 标题 + 工作区胶囊；胶囊点开目录选择器换工作区，名称取自
`GET /v1/sessions` 的 `workspace`。
侧栏品牌行仍按你的要求只保留「Kilux」文字（无 fish）。

## 侧栏缩进（本轮按面板内边距 8px 校正）

| 元素 | DSH | 原生 |
| --- | --- | --- |
| 会话行 | 面板 8 + 行内 9 = 17px | `layout_marginStart` 8dp + `paddingStart` 9dp |
| 工作区行（`.kw-project`） | `padding: 6px 8px`、面板内 16px 起 | `paddingStart` 16dp、上下 6dp |
| 「工作区」区块标题（`.kw-section`） | `padding: 12px 8px 4px`、面板内 16px 起 | `paddingStart` 16dp |

## 工具行（本轮，`ui-tool/components/ToolRow.module.css`）

| 元素 | DSH | 原生 |
| --- | --- | --- |
| 收起行 | 单行 24px：业务图标 + 名称 + 2px 分隔点（左右各 8）+ 13sp 摘要 + 折角 | 同（`minHeight 24dp`，名称 14sp、摘要 13sp） |
| 展开卡 | `margin: 4px 0 4px 4px`、描边 0.5px border-l1、圆角 16、底色 markdown-code-block | 同 |
| 卡内分段 | `padding: 12px 16px`、gutter 列 + 14px 列距、中间 0.5px border-l2 | 同 |
| 折角 | 展开时旋转 180° | 同 |

## 头部与品牌（按你的要求）

- 汉堡图标改**两条横线**（1.8dp、圆头）。
- 聊天界面**不再有 DeepSeek fish 图标**：hero 只剩「Kilux」26sp + 工作区胶囊；侧栏品牌行同样只有文字。
- 空会话（0 轮 0 步）不显示底部统计条。

## 命令状态行与行内代码块（本轮）

- **命令/事件行**：按 `ui-chat/src/client/chat/CommandStatusRow.module.css` 改成
  「业务图标 + 标题 + 2px 分隔点（左右 8）+ 13sp/24 摘要（tertiary）」的紧凑一行，
  不再是一整段灰字。压缩事件用上下文图标并可点开查看摘要。
- **行内代码块高度**：`KiluxRoundedBackgroundSpan` 原来按行的 `top/bottom` 画底色，
  行高倍率 1.71 会把小块拉得过高；改用字体度量后中文字体的大 descent 又让底色往基线下面
  多伸一截。最终改为按字号比例贴着字形画（上 `0.80em`、下 `0.24em`），上下对称、不再下坠。

## 消息与输入卡的收尾对齐（本轮）

- **助手动作行**：`AssistantMarkdown.module.css` 规定 IconActions 与正文之间显式 16px → 原生 16dp（原 6dp）。
- **用户气泡宽度**：`.userStack` 是消息列的 70.2%（525/748）→ 手机上约 **276dp**（原 310dp）。
- **复制图标**：用户侧与助手侧统一用 16dp 的 `ic_dsh_copy_outline`（之前用户侧是 24dp 的旧图标）。
- **输入卡阴影**：DSH 用 `--dsw-elevation-soft`（0.5px 描边 + 两层极淡投影）→ 原生给卡片加 `elevation=2dp`，配 `bg_composer` 的 0.5dp 描边。

## 已知未覆盖（内核或渲染能力所限）

| 项 | 原因 |
| --- | --- |
| 思考/推理行（`ReasoningRow`） | kilux-agent 目前不产出 reasoning 流 |
| 图片（`![](url)`） | 原生不加载远端图片，当前按 alt 文本处理 |
| KaTeX 公式 | 无原生渲染器 |
| 脚注 `[^1]` | 未实现引用编号 |

## 思考（推理）行（本轮新增）

- **数据链路**：provider 解析 `delta.reasoning_content`（DeepSeek 的思维链字段）→
  agent 发 `Reasoning` 增量事件并落一行 `{"type":"reasoning","data":{text,time}}` →
  SSE 回放同样事件 → 客户端聚合成一条「思考」行。
- **呈现**：照 DSH 的 `ReasoningRow` —— 收起时 24dp 一行（圆环图标 + 「思考」+ 2px 分隔点 +
  预览摘要 + 折角），展开显示 13sp/1.6 的正文。
- 之前文档里「kilux-agent 不产出推理流」的说法已更正：那是实现漏掉了字段，不是能力限制。

## 插件页（本轮重做，`KiluxPluginsActivity`）

按 DSH `client/ui-plugin-manager/src/client/PluginManagerPage.module.css` 重做：
20sp/500 标题 + 13sp 说明、右上「+ 添加插件」分体按钮、分组「已安装插件」、
DSH 风格的无边框插件行，详情是整屏页（来源信息 / 包含的组件 / 启用 / 卸载）。
截图：`docs/reference/kilux-agent-ui/kilux-plugins-dsh-{list,detail,add-menu}.png`。

### 结构

- 标题行：28dp 返回箭头、20sp/500「插件」、13sp secondary「安装、启用和配置插件」；
  右侧 32dp 分体按钮（`+ 添加插件` 主按钮 + chevron 菜单），点击都打开安装弹层。
- 分组标题「已安装插件」：14sp/500，20dp 页边距，上 16dp / 下 8dp。
- 插件行（DSH `.card`）：无边框、pressed 用 `row_active` + 20dp 圆角；
  40dp 描边圆角图标、14sp/500 名称、12sp tertiary 版本、13sp tertiary 单行描述、
  20dp 能力 chips、行尾 36×20 开关；点击整行进详情。
- 底部「内置插件配置」入口：风车图标 + 14sp 标题 + 12sp 说明 + chevron，跳到设置里的
  `KiluxBuiltinPluginsActivity`（会话插件/全局插件开关）。
- 详情：44dp crumb「插件 / <名称>」、48dp 图标、20sp 名称、13sp 版本与描述；
  「来源信息」三行（代码来源 / 当前版本 / 插件目录）；「包含的组件」逐项列
  label + 支持状态（原生可用 / 部分可用 / 不支持）+ 说明；「启用插件」开关；危险色描边「卸载插件」。

### 实测尺寸（420dpi，px；÷2.625 = dp）

| 元素 | 实测 bounds | 换算 |
| --- | --- | --- |
| 「插件」标题 | `[148,191][254,262]` | 20sp/500 |
| 说明 | `[148,267][488,313]` | 13sp secondary |
| 「+ 添加插件」 | `[720,210][947,294]` | 32dp 高、13sp |
| 「已安装插件」 | 文本起点 53 | 14sp/500 |
| 插件名 | `[190,905][479,956]` | 14sp/500 |
| 能力 chip | `[190,1023][341,1076]` | 20dp 高、11sp |
| 内置插件入口 | `[121,2112][343,2163]` | 14sp，20dp 页边距 |

### 与 DSH 的差异（数据模型决定，不是漏做）

| DSH | Kilux |
| --- | --- |
| npm 包 / Git 仓库 / 本地目录安装、镜像选择、版本更新 | 只支持本地目录（内核复制一份 DSH bundle） |
| 插件市场、官方 bundle 分页、「更多」实验性插件 | 无市场；只列已安装 bundle |
| 行内组件的逐行开关、配置表单、`cordis.patch.yml` 行状态 | 详情只读展示能力与支持状态；开关粒度是整包 |
| 安装后的重启提示、pnpm 输出折叠 | 安装后直接重取列表（内核无 pnpm） |
| 搜索 | 未提供（当前插件量级小；DSH 的搜索在插件市场页） |

## 技能行（`skill` 工具，本轮新增）

插件提供的技能由内核执行，对话里就是一条普通工具行，但做了可读性处理：

- 行名显示「技能」（其它工具保留原始工具名），摘要显示技能名（`工具行` 的 `名称 · 摘要` 规则不变）。
- 展开后不显示 DSH 的 `<skill_content>` XML 包装：标题行给
  「技能已加载 · 资源目录 <插件技能目录>」，正文是去掉 frontmatter 的技能 Markdown。
- 数据链路：`skill` 工具结果 → `ChatItem.toolDisplayOutput()` 去包装 → 工具行展开区。

## 自动化任务页（本轮重做，`KiluxScheduleActivity`）

按 DSH `packages/client/ui-schedule/src/client/TaskManagerPage.tsx` 与
`TaskManagerPage.module.css` 重写了整页，不再是首版的「标题行 + 卡片 + 底部新建按钮」。
截图：`docs/reference/kilux-agent-ui/kilux-schedule-dsh-{list,create,daily,paused,empty}.png`。

### 页面结构

- 宽屏（`screenWidthDp >= 720`）左右两栏 53% / 47%，中间是 DSH 的 `border-l4` 0.5dp 竖线；
  手机（本机 411dp）打开详情时收起列表、详情铺满，对应 DSH 在 `max-width: 760px` 的规则。
- 列表栏：20dp 页边距、20sp/500 标题、「+ 新建」分体按钮（左主按钮 + 右 chevron）、
  28dp 状态 chip（已开启 / 已暂停 / 已结束 / 全部）、36dp 搜索框、2dp 间距的任务行、空态插画。
- 详情栏：44dp 标题栏（手动创建，或「规则 / 任务运行记录」13sp/500 tab + 2dp 品牌色下划线；
  右侧暂停/恢复、⋯、关闭三个 28dp 图标）、滚动内容、底部「放弃 / 创建（保存修改）」。
- 空态插画直接取 `ScheduleEmptyIllustration.tsx` 的 20 条路径（170×170 → 110dp），
  颜色换成 `kilux_illustration_*` 令牌，深浅主题各自换色。

### 实测尺寸（420dpi，px；÷2.625 = dp）

| 元素 | 实测 bounds | 换算 |
| --- | --- | --- |
| 页标题「自动化任务」 | `[53,197][318,268]` | 左 20dp、20sp/500 |
| 「+ 新建」主按钮 | `[794,191][947,275]` | 高 32dp、13sp |
| chevron 分体 | `[948,191][1027,275]` | 宽 30dp |
| 「已开启」chip | `[53,338][216,412]` | 高 28dp、radius 8dp |
| 搜索框 | `[53,449][1011,544]` | 高 36dp、radius 12dp、0.5dp hairline |
| 任务行 | `[53,586][1027,730]` | 上/下 8dp、标题 14sp/500、摘要 13sp |
| 详情 tab「规则」 | `[53,160][211,211]`（含 2dp 下划线） | 13sp/500 |
| 暂停图标 | `[795,149][869,223]` | 28dp |
| ⋯ / 关闭 | `[874,149][948,223]` / `[953,149][1027,223]` | 28dp |
| 名称字段 | `[53,370][1027,454]` | 高 32dp、radius 12dp |
| 内容框 | `[53,579][1027,873]` | 最小 112dp、radius 16dp、12dp 内边距 |
| 规则行（执行位置/重复…） | `[53,963][1027,1180]` 等 | 行高 48dp、左右 12dp、0.5dp 分隔线 |
| 底部「创建」 | `[895,2137][1027,2221]` | 高 32dp、13sp、20dp 页脚内边距 |

### 交互

- 列表：chip 过滤三档状态 + 全部；搜索按标题 / 指令 / 会话 id / 任务 id 子串匹配；
  空结果、加载、连接失败三态共用居中状态区（空态才有插画与「新建自动化任务」按钮）；
  非「已开启」且有已结束任务时，搜索框右侧出现「⋯ → 清除全部已结束任务」。
- 新建：「+ 新建」= 在会话中创建（新建会话并预填「请根据需求创建一个自动化任务。」）；
  chevron 菜单 = 在会话中创建 / 手动创建。手动创建右侧滑出详情页，默认「仅一次」、
  日期=今天、时间=当前 + 1 小时、时区=系统。
- 详情：规则 tab 可改名称、内容、执行位置、关联工作区、重复（含每月）、间隔、每月日期、日期、时间、时区；
  时区是 16dp 圆角的可搜索弹层，输入城市或 IANA id（如 `London`）即可定位，选中后保持墙钟时间不变；
  列表里非系统时区的任务按该时区显示频率时间，并附「（Europe/London）」；
  一次性任务跑过/停掉后的「已结束」状态禁用暂停/恢复；⋯ 里是「立即执行 / 删除任务」；
  任务运行记录 tab 按时间倒序列出最近 20 条投递，可跳回对应会话。
- 保存：有未保存修改时底部出现「有未保存的修改」、放弃可回滚；改动会 PATCH 到内核并重算排期。

### 与 DSH 的差异（刻意保留，不是漏做）

| DSH | Kilux | 原因 |
| --- | --- | --- |
| 重复：每周 / 周一至周五 / 每天 / 每 N 小时 / 每 N 分钟 / 每月 / 仅一次 / 自定义 | 前七项（无「自定义」） | 内核 rrule 子集没有任意 RRULE 解析；界面不展示做不到的选项 |
| 时区选择器（搜索全部 IANA 时区） | 同左：可搜索 IANA 列表、系统时区置顶并标「（系统）」、同名时区别名胜出、按 UTC 偏移排序 | 无（客户端按所选时区换算 `DTSTART`，内核不需要时区库） |
| 关联工作区选择（已注册工作区列表） | 只有「默认工作区」 | Kilux 目前是单工作区会话模型 |
| 日期 / 时间选择器是 DSH 自己画的日历与 00 秒列 | 平台 `DatePickerDialog` / `TimePickerDialog`（仍显示秒为 00） | 手机上系统选择器可用性更好；页面其余尺寸/配色已对齐 |
| 任务运行记录分页、清理、保留规则卡片 | 一次列出最近 20 条 + 打开会话 | 内核只保留 20 条，接口没有分页 |
| Agent 的 `schedule_*` 工具（在会话里让 Agent 直接建任务） | 已提供 `schedule_create` / `schedule_list` / `schedule_delete`；「在会话中创建」新建会话并预填需求，模型可当场落任务 | App 把设备时区写到 `~/.kilux/timezone.json`，本地墙钟换算成 `DTSTART` |
| 到点通知 / 杀进程后唤醒 | 无；依赖 kilux-agent 进程活着 | 需要 AlarmManager/WorkManager 与通知权限，属于后续工作 |

## 设置里的两个组合页面（本轮新增）

设置页导航条现在是「通用设置 / 模型 / **Agent 预设** / **内置插件**」四格，横向可滚动、标签单行
（`HorizontalScrollView` + `wrap_content`，四个 chip 在 411dp 宽度下需要滑动，和 DSH 的窄屏 rail 一致）；
后两格是跳转页
（`jumpCell`，样式与 section 条目一致，但不参与高亮），对应 DSH 设置侧栏里的同名页面。
两页的卡片/分组/配色沿用插件页与设置页 token，实测（420dpi，px / 2.625 = dp）：

### 内置插件页 `KiluxBuiltinPluginsActivity`

| 元素 | 值 |
| --- | --- |
| 页面骨架 | 标题行（返回 28dp + 「内置插件」16sp medium）+ 说明「查看内置部署的插件列表」+ 搜索框（36dp，圆角 12dp）+ 可滚动卡片区 |
| 右上「查看预设」胶囊 | 28dp 高、圆角 12dp、12sp；点开单选预设，只过滤会话插件列表，不改变新会话默认 |
| 分组 | 会话插件（副标题「由 Agent 预设按会话组成」，右侧数量）、全局插件（副标题「系统与所有会话共用」），可折叠 |
| 卡片 | **两列网格**，圆角 12dp + 1dp 描边、padding 14dp、列间距 8dp；标题 15sp medium；描述 12.5sp 两行截断；底部 tag chip（等宽 11sp，高 20dp） |
| 装配 | 卡片没有开关；是否参与会话由 Agent 预设的 `mounts` 决定，详情只说明这一点 |

### Agent 预设页 `KiluxPresetsActivity`

| 元素 | 值 |
| --- | --- |
| 页面骨架 | 标题行 + 说明「对话模式只联网，工作模式带全部工具，定制模式用对话扩展能力」+ 两组卡片 + 底部「＋ 新建自定义预设」（44dp，虚线描边） |
| 分组 | `内置 N 个` / `自定义 N 个`；自定义为空时一行提示 |
| 卡片 | **两列**（≥360dp 宽；更窄单列），圆角 12dp、padding 14dp；标题 15sp medium、右上 tag 等宽 10sp、徽章「新任务默认 / 内置 / 自定义」；描述 3 行；底部「模式说明」「如何使用」和右侧查看配置图标（DSH `View configuration`） |
| 交互 | 点卡片 → 查看配置 / 设为新会话默认 / 编辑 / 删除（自定义才有，删除二次确认）；查看配置用等宽 YAML 展示 `id / name / description / plugins`（DSH View configuration 形状）；新建/编辑表单含标题、描述、角色设定、会话能力多选 |
| 一致性 | 设为默认后，内置插件页右上胶囊立即变成「<标题>（默认）」，新会话记录的 `preset` 跟着变 |

与 DSH 的差异：DSH 预设卡片还有「关联工作区 / 目标会话」等字段，Kilux 只有单一工作区，
所以预设只组合能力与 persona（见 `cuts-vs-dsh.md`）。


## 侧栏工作区行动作（`ui-workspace/rows/Rows.tsx` 的 `rowActions`）

- 每个真实工作区的标题行右侧补两个按钮：`⋯`（工作区操作）与「在此工作区新建会话」，图标 28dp
  触摸区、`ic_dsh_more_horizontal` / `ic_dsh_chat_outline`，颜色 `kilux_secondary`。
- `⋯` 菜单：在此工作区新建会话 / 复制工作区路径 / 重命名工作区（只改侧栏显示名，存在
  `KiluxPrefs.WORKSPACE_ALIASES`，目录和会话不变）。
- 「新建会话」调用 `POST /v1/sessions {workspace}`，在点击的工作区里建会话并打开；
  不再是「在 daemon 默认工作区建一个」。
- 侧栏分组标题为“置顶/无工作区”等伪分组时不显示这两个按钮。

## 聊天里的「思考 + 工具调用」折叠（`TurnProcessNodeView` / `ToolRow`）

- 一轮的「深度求索中… / 已完成，用时 N 秒」是过程头：点一下整轮过程折叠/展开，
  思考行与工具行一起隐藏（compact 模式只留过程头）。
- 工具行默认收起成「图标 + 动作名 · 摘要 + 折角」，点行展开「输入/输出」卡片；
  只有「完全展开」展示模式会默认摊开细节。之前误把 detailed 也摊开，看起来像不可折叠。
- 图标按工具变体取（bash/read/write/search/web/skill/其它），行标题用 DSH 的动作名
  （运行命令 / 读取文件 / 写入文件 / 编辑文件 / 搜索文件 / 获取网页 / 技能 / 子智能体），
  摘要才是命令、路径、URL 或模式。
- write/edit 展开是差异卡：路径头 + `+` 绿 / `-` 红行，折叠行右侧显示 `+N -M`（加绿减红），
  对应 DSH DiffBlock 的统计与行色；write 的内容按新增行展示。
- bash 展开是终端卡：`$ 命令` 的 prompt 行 + hairline + 等宽输出（DSH TerminalBlock 的简化版），
  失败退出码在折叠行上显示 `exit N` 胶囊；read 显示「路径」并对输出按行编号；write/edit 显示
  「参数」；搜索工具显示「模式」；网页工具显示「地址」。输出以 `ERROR:` 或非零 `[exit N]`
  结尾时用错误色。
- 工具结果按事件里的 `id` 回填对应行，多个/并行调用不会把结果贴到最后一行。
- 工具执行中途被系统杀掉（内核进程没了）时，UI 会把仍显示「运行中…」的行补成
  `ERROR: 工具调用未返回结果（轮次已中断）。`；内核下次请求也会给缺失的 tool_call
  补一条 ERROR 工具结果，避免非法转录让会话永久卡住。


## 深色模式与未读点（本轮）

- 设置页与自动化任务页的返回箭头补了 `android:tint="@color/kilux_text"`，深色下是白色。
- 字号 stepper 的箭头片从写死的 `#E6FFFFFF` 改成 `@color/kilux_page`，深色不再是白底白箭头。
- 侧栏未读点：当前会话永远不显示（`row.unread && !active`）；回合结束时前端 `POST /read`，
  服务端已读时间点改存 `sessions/<id>.read` 旁文件（记录日志长度），不会再被「写入已读」
  本身弄成未读，所以停留在会话里不会反复出现绿点。
- 模型目录自定义后出现「恢复默认模型」，恢复后保存走 `resetModels`，回到适配器默认目录。


## 输入框的停止按钮（本轮）

- 照 DSH InputBar：会话在跑且输入框为空时，主按钮从发送箭头变成蓝色圆形停止方块；
  输入框有草稿时保留发送，并在发送按钮左侧单独显示一个停止按钮。
- 点击调用 `POST /v1/sessions/{id}/cancel`；内核置取消位、拒绝等待中的审批、取消流式请求，
  发 `cancelled` 事件并写 `cancelled` 日志行；过程头显示「已停止」而不是「已完成」。
- 按钮在请求期间半透明，收到事件后恢复；回放历史里的 `cancelled` 行同样显示「已停止」。


## 多步工具调用的消息顺序（本轮）

- 每条 assistant 日志行是独立的一步：UI 收到 `node_mark` 或工具事件时清空 `pendingAssistant`，
  后续正文另起一个气泡，而不是在上一段回复上续写。
- 修复前：多轮工具调用时所有助手正文被拼到顶部，工具行在正文之后追加，最后看起来工具步骤
  落在消息底部；修复后顺序是「本步正文 → 工具行 → 下一步正文 → … → 最终回答」。
- 取消或流式失败时，已经显示的部分正文/思考会写入会话日志（`record_partial`），
  重开会话能看到「已停止」和半截回答。


## 历史时间戳与版本号单一来源（本轮）

- 每条 message 行现在带 `time`（毫秒）；回放时内核在正文/思考/工具/用户消息前发
  `time` 事件，UI 用它设置气泡时间和轮次起点，停止/结束时用最后一条事件时间算时长。
  实测重建旧会话显示 `03:07`、`03:08`、`已完成，用时 60秒`，不再全部是当前时间。
- App 版本只由 `version.sh` 写 `app/build.gradle`；设置页通过 `KiluxVersion.label()`
  读取 `BuildConfig.VERSION_NAME`，文案在 `kilux_version_strings.xml` 用 `%1$s` 占位。
- `version.sh` 同时把同一版本写到 `assets/kilux/VERSION`；`build-apk.sh` 在
  `assembleDebug` 前自动 bump 并再次同步，避免 APK 版本和内核版本漂移。


## 工具图标、工作区新会话图标与收起逻辑（本轮）

- 工具行前导图标按 DSH 的 artwork 对齐：思考 `think-outline`、命令 `api-outline`（`>_`）、
  读取/网页 `browse-outline`、搜索 `search-outline`、写入/编辑 `edit-outline`、
  子智能体 `users-outline`、自动化任务 `clock-outline`，其它回退 `sparkle`。
- 工作区行尾的「新会话」改成 DSH 的 `new-chat-outline`（气泡加号），不再是普通气泡；
  工作区标题栏的「添加工作区」仍用 `project-add-outline`。
- 程序化收起轮次统一走 `setTurnExpanded()`：先改 `expanded` 再 `rebuildVisible()`，
  保证工具/思考行真的从 RecyclerView 里消失，而不是只换过程头的箭头。
- 「工作步骤展示=完全展开」时不再显示「收起时机/收起后显示的回复」两行（这两项在
  verbose 下本来就不生效，避免设置看起来没作用）。
- 从设置页把收起时机改回「回答结束后」，返回会话时立即收起已结束的轮次；
  每次拉开侧栏也重新拉会话列表，内核刚启动时的空列表可以自愈。


## 侧栏边缘滑动、顶部新会话、系统目录选择与权限菜单（本轮）

- 侧栏左边缘右滑只在 Agent 页生效：`KiluxDrawerLayout` 在 `onInterceptTouchEvent` 里识别
  DOWN 落在左 28dp、横向位移超过 slop 的滑动，`post(openDrawer)` 打开抽屉；终端仍在
  `TermuxActivity`，不挂这个手势。
- 侧栏标题行新增图标版「新会话」（`new-chat-outline` 气泡加号），点击直接开新会话；
  原来的整宽胶囊保留。
- 侧栏「添加工作区」改成 `ACTION_OPEN_DOCUMENT_TREE` 系统文件管理器：选择 Termux
  的 Kilux 根或共享存储目录后，把 SAF tree URI 转成绝对路径，再在该目录创建会话。
  支持 Termux DocumentsProvider（docId 就是绝对路径）、`primary:`、`raw:`、`home:`。
- 权限菜单选中后先 `popup.dismiss()` 再提交 `setPermission`，不再停留在旧选项上；
  服务端返回后权限行刷新。


## 网络搜索工具与全屏呼出侧栏（本轮）

- `web_search` 工具行标题「网络搜索」、图标 `search-outline`，摘要显示 query；
  展开是富卡片「搜索结果」，正文为 Search / Provider / 标题 / URL / 摘要。
- 侧栏呼出不再要求从左边缘开始：`KiluxDrawerLayout` 识别屏幕任意位置的横向右滑
  （横向位移 > 56dp 且明显大于纵向位移），避免与系统返回手势抢左边缘；
  竖直滚动与点击不受影响，终端页仍不挂这个手势。


## 新会话的已有工作区选择（本轮）

- 新会话 hero 的工作区胶囊改成**已有工作区下拉**：来源是 `GET /v1/sessions` 里
  各会话的 `workspace` 去重（加上 daemon 默认工作区），显示别名 + 完整路径，当前项打勾；
  不再弹文件系统目录浏览器。
- 选中后调 `POST /v1/sessions/{id}/workspace`：内核把会话头部的 workspace 原子重写，
  下一轮 `cfg.workspace` 跟着变；侧栏分组读取的也是这个字段，所以两边一致。
- 侧栏的工作区区域仍是「分组 / 过滤 / 新会话 / 复制路径 / 重命名」，这次没有改；
  新会话 hero 只管当前草稿会话用哪个已有工作区，两个入口不混。


## 内核断线与停止按钮恢复（本轮）

- 停止按钮不再在点击回调里 `portOpen()` 预检：点击发生在主线程，`Socket.connect`
  会抛 `NetworkOnMainThreadException`，旧的 catch 把它当成端口关闭，于是弹出
  「内核未连接，先重启内核」并拉起第二个内核，原来的轮次反而没有被取消。
- 现在直接 `POST /v1/sessions/{id}/cancel`，请求在 `KiluxClient` 的工作线程上执行；
  连接失败仍走现有恢复，`no open turn` 提示「这一轮已经结束」并刷新列表。
- Activity 每 5 秒后台探一次 7878；内核进程被系统杀掉时自动 `startAgentService()`，
  3 秒后 `retryBoot()` 重读 token、会话列表与 running 状态。实测 kill kilux-agent 后新 pid
  自动出现，端口恢复监听。


## 侧栏精简、ZIP 导出与 Agent 存储设置（本轮）

- 侧栏导航行删掉「更多」，只保留插件 / 自动化任务 / 终端。
- 「下载日志」现在真的生成 ZIP：`kilux-<session>/session.jsonl` + README；
  优先写 `~/storage/downloads`，不可写时退到 App 专属 Downloads，并触发 MediaScanner。
- `termux-setup-storage` 从 Agent 的 bash 运行时：新增 `KiluxStorageReceiver`
  接收 `com.termux.app.reload_style`，启动透明权限 Activity 请求存储权限，授权后调用
  `TermuxInstaller.setupStorageSymlinks()` 建 `~/storage`。实测授权后 downloads/dcim/
  documents 等符号链接全部生成。


## 新手引导与系统权限（本轮）

- 首次启动由 `KiluxAgentActivity` 拦到 `KiluxOnboardingActivity`，四步：
  欢迎 → 核心权限 → 高级能力（可跳过）→ DeepSeek 密钥（可跳过）。
- 核心：存储/所有文件访问、通知、电池优化、悬浮窗；存储和通知直接拿到后状态变绿，
  其余特殊权限跳到对应系统设置。
- 高级：相机、麦克风、通讯录、定位、电话、通话记录、短信、身体传感器可逐项或
  “全部允许”；后台定位、使用情况访问、通知监听、修改系统设置、安装未知应用单独跳设置。
- `READ_LOGS`、`DUMP`、`WRITE_SECURE_SETTINGS`、`READ_PRIVILEGED_PHONE_STATE`
  是系统签名/特权权限，只放在“系统限制”说明里，不给假按钮。
- 通知权限：targetSdk 28 的 App 不能直接弹 `POST_NOTIFICATIONS` 运行时对话框，
  因此通知行走 `ACTION_APP_NOTIFICATION_SETTINGS`；低版本视为已允许。
- 完成引导后才启动内核；引导里填的 DeepSeek 密钥先存在应用私有
  `kilux_onboarding` SharedPreferences，主界面拿到 token 后通过
  `PATCH /v1/providers/deepseek`（没有则 `POST`）写入 `providers.json`，成功即删待应用值。
  跳过密钥不会写 providers，之后可在 设置 → 模型 添加。
- 设置 → 通用设置新增“新手引导 / 权限与 API 密钥”入口，可重看；从设置进入完成后返回设置。
- 模拟器实测：所有文件访问授权后 `~/storage/downloads` 可写；通知设置返回后状态刷新；
  运行时权限批量请求、特殊设置往返、密钥掩码/显示、跳过路径均正常。

## 长正文的流式合并与一次性渲染（本轮）

- SSE 的 `chunk` 先由 `KiluxEventCoalescer` 在读线程合并，遇到 `time/tool/turn_end/
  cancelled` 等非 chunk 事件时按顺序 flush，单批上限 16KB。主线程不再为每个 token
  收一个 `main.post`，长回答不会先把消息队列塞满。
- `KiluxAssistantBuffer` 再把正文攒到一条 assistant 日志行结束，才一次性生成
  `ChatItem`；`appendChunk()` 不再调 `adapter.add/notifyItemChanged/scrollToEnd`。
- `node_mark`、工具调用、插话、用户消息、轮次结束、取消、错误都会先 flush，
  保证正文与工具/审批/停止的先后顺序不变。
- 思考行仍按增量更新，避免改变「思考」的可见过程。
- 实测用约 58KB 的流式正文：流式期间侧栏仍能打开；正文在结束后一次性出现。
  一次性排版仍有成本，但不会持续重排整个 RecyclerView。

## 打开会话：尾页分页与直接到底（本轮）

- 之前 `/v1/events?after=0` 从头回放，每收到一条事件都 `scrollToEnd()`（smooth），
  长会话会从第一条消息一路滚到最后一条。
- 现在 `GET /v1/sessions/{id}/history?turns=2` 只返回最后两个完整 turn；每个
  page 以 `before` 作为下一页游标，`has_more` 表示还能向上翻。
- 打开会话不再订阅 `after=0`：先渲染尾页，再用 `/v1/events?after=<live_after>&live=true`
  只接实时事件。历史页由 `KiluxTranscript` 一次性构建 ChatItem，不经过
  RecyclerView 的逐条 add。
- 「加载更早」是转录列表的第一行（`ChatItem.LOAD_MORE`），跟消息一起滚动：
  只有滚到已加载内容最前面时才出现，向下翻会随列表滚走，不再固定在聊天区顶部。
- 拉取上一页后 `adapter.prependAll()` 把历史页插在入口行之后，用首条可见消息 +
  offset 保持阅读位置。加载中/失败/到开头都复用这一行显示状态。
- 只有读者在底部（`followTail`）时才跟随实时输出；向上翻历史时不会被新事件拽回底部。
- active 的尾页（最后一条 turn 还没结束）会回退到批量全量回放，避免半截正文和
  后续 live chunk 拼成两条助手消息。
- `rebuildVisible()` 用 turnKey → 过程头 map，去掉了每个 item 都扫全列表的
  `headerOf()`。

DSH 的参考值：`PAGE_MESSAGES=50`、最多 500 条、至少 2 个 turn；Kilux 先用
“2 个完整 turn/页”实现同样的交互，后续可把 `turns` 调大或按消息数细分。
