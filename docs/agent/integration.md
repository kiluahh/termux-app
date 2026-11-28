# 接进 Kilux APK（super-termux）：集成方案

目标形态（用户 2026-11-27 的口径）：

1. **Kilux Agent 前端（原生 Android 界面）是 app 的主界面**；
2. 旧项目 `super-termux/`（Termux 0.118 分支 + 已合并 termux-api）承载终端；
3. 主界面侧边栏 `自动化任务` 之下、`更多` 之上，加一条**同规格的「终端」**入口 → 进 Termux 界面；
4. Termux 抽屉里 `设置`、`文件夹` 右边加一个**同规格聊天气泡图标** → 回 agent 界面；
5. Termux 抽屉的会话任务栏**默认隐藏 agent 自己那个终端会话**；
6. termux-api 作为工具暴露给 kilux-agent（已完成，见 `crates/kilux-agent/src/tools/termux_api.rs`）。

现状（本仓库已具备）：

- `refs/deepseek-harness-master/apps/web/kilux-app.html` + `vite.kilux.config.ts` → `kilux-dist/`（DSH 组件原样复用）；
- `kilux-agent`（Rust）：会话、工具、压缩、权限、审批、SSE 全部可用；
- `apps/android/`：5 个 Gradle 模块，`app/` 是主模块。

---

## 一、kilux-agent 托管前端（推荐，避免 file:// 与跨源）

现在前端由 `vite preview` 提供、`/kilux-agent` 反代到 7878。装进 APK 后去掉这层：

- 构建产物放到 `/data/data/com.termux/files/home/.kilux/ui/`（首次启动由 app 从 assets 解压，或随 bootstrap 分发）；
- `kilux-agent serve` 增加静态托管：
  - `GET /` → `ui/index.html`，**服务端注入** `window.__KILUX_TOKEN__="<token>"`；
  - `GET /assets/*` → 其余产物（`ServeDir`，带 `Cache-Control: immutable`）；
  - `/v1/*` 仍是 JSON/SSE 接口，同源后不再需要 CORS。
- 前端改动一处：`readToken()` 优先读 `window.__KILUX_TOKEN__`，没有再回落到调试页解析。
- WebView 打开 `http://127.0.0.1:7878/`，`onPageStarted` 前注入 token。

好处：单端口、单源、无 CORS、无 file:// 限制、离线可用；后续换 UI 只需替换 `ui/` 目录。

## 二、新 Activity：`KiluxAgentActivity`

- 位置：`apps/android/app/src/main/java/com/termux/app/KiluxAgentActivity.java`；
- `WebView`（`setJavaScriptEnabled`、`setDomStorageEnabled`、`setAllowFileAccess(false)`）；
- `addJavascriptInterface(new KiluxBridge(), "KiluxBridge")`，暴露：
  - `openTerminal()` → `startActivity(new Intent(this, TermuxActivity.class))`；
  - `restartAgent()`（可选：kilux-agent 退出后重启）；
- `AndroidManifest.xml` 注册，`android:exported="false"`，主题与 `TermuxActivity` 一致（无 ActionBar）。

**谁启动 kilux-agent**：`KiluxAgentActivity.onCreate` 里通过 `TermuxService` 起一个后台会话执行
`files/kilux-agent serve --port 7878`（`TermuxConstants.TERMUX_APP.TERMUX_SERVICE` 的 `ACTION_SERVICE_EXECUTE`），
或由 app 启动时统一起一个 `KiluxAgentService`。前者改动最小。

## 三、主界面侧边栏加「终端」入口

前端文件：`refs/deepseek-harness-master/apps/web/src/kilux-app.tsx`（`SessionRows`/侧栏顶部三行那段）。

现在的三行是 `插件 / 自动化任务 / 更多`（装饰性）。改成：

```
插件
自动化任务
终端        ← 新增，图标 IconTerminalOutlineRegular（DSH primitives 里已有同类图标）
更多
```

点击 `终端`：

```ts
const bridge = (window as unknown as { KiluxBridge?: { openTerminal(): void } }).KiluxBridge
if (bridge !== undefined) bridge.openTerminal()
```
（浏览器里跑时没有 bridge，保持空操作，方便继续用 Chrome 验证。）

样式复用现有那三行的 DOM 结构与 class，保证「同规格」。

## 四、Termux 抽屉加气泡图标

布局：`apps/android/app/src/main/res/layout/activity_termux.xml`，
`left_drawer` 顶部横向 `LinearLayout` 里已在 `settings_button`、`file_manager_button` 之后追加：

```xml
<ImageButton
    android:id="@+id/agent_button"
    android:layout_width="40dp"
    android:layout_height="40dp"
    android:src="@drawable/ic_chat"
    android:background="@null"
    android:contentDescription="@string/action_open_agent"
    app:tint="?attr/termuxActivityDrawerImageTint" />
```

- 图标：`app/src/main/res/drawable/ic_chat.xml`（24dp vector，聊天气泡轮廓，风格对齐 `ic_settings`/`ic_folder`）；
- 字符串：`app/src/main/res/values/strings.xml` 加 `action_open_agent`（中文「打开 Kilux 对话」）；
- 点击：`TermuxActivity.onCreate` 里 `findViewById(R.id.agent_button).setOnClickListener(...)` →
  `startActivity(new Intent(this, KiluxAgentActivity.class))`（`FLAG_ACTIVITY_REORDER_TO_FRONT`）。

## 五、任务栏默认隐藏 agent 终端

`terminal_sessions_list` 由 `TermuxActivity` 用服务里的 `TermuxSession` 列表填充。
方案（改动最小、可逆）：

1. 启动 kilux-agent 的会话在名称前加不可见标记（如 `TermuxConstants.TERMUX_APP_NAME + "\u200b"`）
   **或** 给 `TermuxSession` 增加一个 `background` 标记（`TermuxService` 里保存在 map 中）；
2. 抽屉适配器填数据时过滤掉带标记的会话；
3. 提供设置项（`termux.properties` 的 `kilux.hide_agent_session=false`）可在需要调试时显示它。

注意：被隐藏的是**抽屉展示**，会话本身仍在 `TermuxService` 里运行（agent 需要它）。

## 六、termux-api 工具（已完成）

`crates/kilux-agent/src/tools/termux_api.rs`：

- 57 个命令（与 `app/src/main/assets/termux-api/scripts/` 一一对应），每个带自己的 usage 摘要；
- 入参：`{command, args[], timeout_ms}`，`command` 是 enum，参数就是命令自己的命令行参数
  （不确定时先 `-h`，脚本自带 usage）；
- 门控：只读类命令（battery-status、wifi-connectioninfo、sensor、sms-list…）直接跑；
  会改设备/阻塞用户的命令（toast、notification、sms-send、camera-photo、dialog…）走审批，
  `danger-full-access` 下自动放行；
- 依赖：Kilux APK 自带 `termux-api` 脚本 + 原生二进制，装好后 `$PREFIX/bin/termux-*` 即可用；
  未安装时报 `is not installed; the Kilux Termux:API package provides it`。

## 七、顺序与验收

| 步 | 内容 | 验收 |
|---|---|---|
| 1 | kilux-agent 静态托管 + token 注入 | 浏览器 `http://127.0.0.1:7878/` 直接出完整 UI |
| 2 | `KiluxAgentActivity` + bridge | APK 启动进对话界面，能收发、跑工具 |
| 3 | 侧栏「终端」入口 | 点进入 Termux；返回键回对话 |
| 4 | Termux 抽屉气泡图标 | 点回对话界面 |
| 5 | 隐藏 agent 会话 | 任务栏看不到 kilux-agent 会话，agent 仍在跑 |
| 6 | termux-api 真机 | 模型调 `termux_api` 能拿到真实电量/剪贴板 |

环境限制（当前）：模拟器 `emulator-5554` 的 Termux 是原版 bootstrap，**没有** termux-api 包，
也**没有外网 DNS**（`ping api.deepseek.com` → unknown host），所以：
真实 DeepSeek 的联调在宿主机做（已完成）；termux-api 真机联调要等第 2 步的 APK 装上。

---

## 八、已落地（2026-11-27，第 1、2 步 + 部分 3、4、5）

### kilux-agent 托管前端（完成，已验证）

- `config.ui_dir`（`KILUX_UI_DIR`，默认 `$HOME/.kilux/ui`）；
- `GET /` → `index.html`，服务端注入
  `<script>window.__KILUX_TOKEN__="…";window.__KILUX_API__="";</script>`；
- `GET /assets/*` → 带 content-type 与 immutable 缓存；`..` 直接 400；
- 调试页挪到 `/debug`；没有 ui 目录时 `/` 返回 404 并提示；
- 前端：`readToken()` 优先读注入值（回落到 `/debug`），`API` 读 `__KILUX_API__`；
- 精简生产构建 `vite.kilux-app.config.ts` → `kilux-app-dist/`（14 MB，`minify`）；
- 实测：`http://127.0.0.1:7883/` 直接出完整 UI，token 注入成功、同源无 CORS、
  发消息走 bash 工具正常。

### APK 侧（已完成，构建通过）

| 文件 | 改动 |
|---|---|
| `app/src/main/java/com/termux/app/KiluxAgentActivity.java` | 新：WebView 主界面 + `KiluxBridge.openTerminal()` + 自动拉起 kilux-agent |
| `app/src/main/java/com/termux/app/KiluxAssets.java` | 新：从 `assets/kilux/` 解压 `kilux-agent`（按 ABI）与 `ui/`，带 VERSION 戳 |
| `app/src/main/res/layout/activity_kilux_agent.xml` | 新：WebView + 进度圈 + 状态文案 |
| `app/src/main/res/drawable/ic_chat.xml` | 新：聊天气泡（24dp vector，和 `ic_folder` 同规格） |
| `app/src/main/res/layout/activity_termux.xml` | 抽屉 `file_manager_button` 右侧加 `agent_button` |
| `app/src/main/java/com/termux/app/TermuxActivity.java` | `setAgentButtonView()`：关抽屉 → `KiluxAgentActivity` |
| `app/src/main/AndroidManifest.xml` | 注册 `KiluxAgentActivity`，LAUNCHER 从 `TermuxActivity` 移到它 |
| `app/src/main/assets/kilux/` | `x86_64/kilux-agent`、`arm64-v8a/kilux-agent`、`ui/`（index.html）、`VERSION` |
| `apps/web/src/kilux-app.tsx` | 侧栏 `自动化任务` 下新增「终端」行 → `KiluxBridge.openTerminal()` |
| `app/src/main/java/.../TermuxService` 复用 | kilux-agent 走 `ACTION_SERVICE_EXECUTE` + `EXTRA_BACKGROUND=true`（APP_SHELL 任务，天然不进终端会话列表 → 满足第 5 条） |

构建：`./gradlew assembleDebug` 通过（`version.sh` 已生成 `2026.11.28.4`），
产物 `termux-app_apt-android-7-debug_x86_64.apk` 49 MB（含 UI 14 MB + 双 ABI kilux-agent）。
安装到 `emulator-5554` 成功，**离线 bootstrap 成功**（`$PREFIX/bin` 418 个命令），
termux-api 脚本与原生桥都在（`termux-battery-status` 等 50 个 `termux-*`）。

### 当前阻塞：模拟器的 WebView 自身崩溃（非本工程问题）

- `KiluxAgentActivity` 一 inflate `<WebView>` 就把进程打死：
  `Fatal signal 5 (SIGTRAP) ... libwebviewchromium.so (offset 0x7b3c000)`；
- 对照组：系统自带的 `org.chromium.webview_shell` 同样崩在同一个地址；
- 结论：这个 AVD（TCG，无 KVM）的系统 WebView 不可用，与我们的代码无关。
- 因此第 2/3/4 条的**画面**还没有在模拟器上出现过；界面本身已在 Chrome
  （同视口、同一份 bundle、打的是设备上的 kilux-agent）验证通过。

下一步任选其一：真机装这个 APK；或换一个 WebView 正常的系统镜像（API 30 AOSP x86_64）；
或把 `android:hardwareAccelerated` 与 WebView provider 在镜像里调好再验。

---

## 九、界面改成原生（2026-11-27 晚）

用户明确要求「不要 WebView，要纯 app 界面」，所以第 1 步的托管方案只保留给浏览器开发用，
APK 里换成原生 Java 视图：

| 文件 | 作用 |
|---|---|
| `KiluxAgentActivity.java` | 主界面：抽屉 + 转录 + 审批卡 + 输入卡；状态栏/导航栏白色 |
| `KiluxClient.java` | 本机 kilux-agent 客户端（JSON + SSE），令牌读 `~/.kilux/token`，401 重试 |
| `KiluxChatAdapter.java` | 行型与 DSH 对齐：用户气泡 / 助手 + action row / 工具行 / 轮次头 / 压缩 / 错误 |
| `KiluxMarkdown.java` | 围栏代码块、行内代码、加粗、标题、列表 |
| `ChatItem.java` | 行模型（含 turnKey，让工具行跟着轮次头收起） |
| `res/layout/{activity_kilux_agent,view_drawer,view_composer,view_approval,item_chat_*,item_session}.xml` | 布局 |
| `res/drawable/ic_dsh_*.xml` | **从 `ui-primitives/src/icons/artwork.ts` 直接生成**的 13 个图标 |
| `res/values/kilux_colors.xml` | 取自 `design-platform.css` 的浅色别名 |

数值来源（不是目测）：

- 气泡：`ui-primitives/UserMessageBubble.module.css` → radius 20dp、10×16、14sp/22dp、`deepseek-50` 底
- 输入卡：`ui-conversation/InputBar.module.css` `.card` → radius 28dp、白底、`elevation-soft`、输入区 4/8/0/14
- 工具/压缩/轮次行：`ui-chat/MessageItem.module.css` → 13sp/24dp、tertiary
- 颜色：`apps/desktop/lib/welcome/design-platform.css` → `#FFFFFF / #0F1115 / #61666B / #81858C / rgba(0,0,0,.16)`

已有交互：轮次头点开/收起这一轮的工具行（结束默认收起）、工具行点开看输入/输出、
气泡下时间 + 复制（助手多一个分支占位）、审批卡允许一次/拒绝、权限胶囊切三档、
侧栏搜索/新会话/终端入口/工作区名、空态建议胶囊。

截图：`docs/reference/kilux-agent-ui/kilux-native-{hero,turn,tool,approval,drawer}.png`。

### 原生 UI 对齐 web 的第二轮（同一晚，继续）

按「和 web 完全一致」的目标，从 DSH 源码继续抠，不靠目测：

- **图标**：`ui-primitives/src/icons/artwork.ts` 抽 path 生成 `ic_dsh_*`；权限三档盾牌取自
  `ui-primitives/src/PermissionIcon.tsx`；fish 标记取自 `FishLogo.tsx`；另加 `ic_plus_circle`
  （新会话）、`ic_arrow_up`（发送）、`ic_panel_left`（侧栏折叠）。
  经不起自动转换的（`copy-outline` 里有 `<rect>`、`branch-outline` 的双路径）改手写等价轮廓。
- **输入卡**：`＋ / 输入 / ↑` 一行 + 权限行（盾牌 + 名称 + 折角）在卡内 + 卡下居中的
  上下文环（`KiluxRingView` 自绘 14dp/2dp 圆环）。
- **工具块**：一张浅底卡片，左栏「输入/输出」+ hairline + 等宽内容。
- **代码块**：`KiuxMarkdown.segments()` 把消息拆成 文本/代码 段，代码段用
  `view_code_block.xml`（语言标签 + 复制 + 等宽正文）渲染。
- **侧栏**：fish + Kilux + 折叠图标、描边胶囊的新会话（⊕）、四行导航、工作区三图标、
  工作区分组、缩进 40dp 的会话行、选中浅灰圆角。
- 轮次头文案对齐 web：`已完成，用时 N秒`。

### 第三轮（goal round 2）

- **上下文占比持久化**：kilux-agent 每次请求把 `usage {used,threshold,window}` 写进会话日志，
  回放时还原成 `usage` 事件 —— 重开会话底部那个 `1%` 不会再消失（新增 `Session::record_usage`
  + 回放映射 + 一条单元测试，cargo test 40 项）。
- **侧栏搜索框**：带放大镜的圆角框（`bg_search`）+ 过滤逻辑；导航行字号 15sp。
- **会话行**：按 web 内缩（start 32dp），选中底色浅灰圆角。
- **审批卡**：加了条带下的 hairline，与 DSH ApprovalCard 的层次一致。
- **Markdown 扩展**：有序列表、引用（▏前缀）、斜体、链接（下划线、不铺 URL）、分隔线；
  代码块仍走独立卡片。

截图：`docs/reference/kilux-agent-ui/kilux-native-{chat,markdown,search,drawer,approval}.png`。

### 第四轮（goal round 3）

对着用户给的 DSH web 截图逐项修：

- **更多图标**：换成 `apps-add-compact-outline`（2×2 圆角方块 + 加号）。之前的图标生成脚本
  只处理 `<path>`，把 `<rect>`/`<circle>` 丢了——现在补上（圆角矩形与圆用弧线路径生成），
  一并修好了「视图选项」（sliders）缺旋钮的问题。生成器见本轮脚本。
- **发送键位置**：从第一行挪到输入卡第二行右端（模型标签右侧），第一行只留「＋ / 输入」。
- **模型标签**：`GET /v1/config` 的 model 显示在发送键左边。
- **输入卡下面**：新增状态条 `N 轮 M 步 · tokens（缓存命中率）` + 右侧 14dp 上下文环 + 百分比，
  数据来自新的 `GET /v1/sessions/{id}/stats`；该接口同时返回模型 `window`，打开已结束的会话
  也能直接恢复占比。kilux-agent 的 usage 行记录 `prompt_cache_hit_tokens`（命中 token），
  界面按 `cacheHit / used` 显示命中率，和 DSH 一样不再把命中 token 数当成率。
- **分支**：`POST /v1/sessions/{id}/fork {through}` 落地，助手气泡的「分支」按钮真的会切一个
  新会话（`node_mark` 事件让客户端知道每条消息的日志下标）。
- **行内代码**：底色 #EFF1F4、字色 #0F1115，两侧加细空格，不再糊在中文里。
- **滚动记忆**：每个会话记住第一个可见行，切回来恢复到原位置。

cargo test 40 项通过；APK 装机验证（截图取自模拟器）。

### 第五轮（goal round 4）

- **会话元信息**：kilux-agent 的会话文件里新增 `title / pin / archive` 三类行，
  `GET /v1/sessions` 返回 `pinned/archived` 并按「置顶优先、再按更新时间」排序；
  新增 `PATCH /v1/sessions/{id}`（重命名/置顶/归档）与 `DELETE /v1/sessions/{id}`。
- **侧栏会话操作**：长按会话行弹出「重命名 / 置顶 / 归档 / 删除」，重命名和删除都有确认框；
  归档的会话从列表隐藏；置顶的行前面显示 DSH 的 `pin-fill` 小图标。
- **打开会话时跳过已归档**（之前会打开归档会话）。
- 验证：置顶后该会话排到第一且服务端 `pinned=true`；归档后列表里消失。

截图：`docs/reference/kilux-agent-ui/kilux-native-{drawer,session-menu,archived}.png`。

### 第六轮（goal round 5）

对照用户给的 DSH 侧栏截图（6 项右键菜单 + 分组 + 行内操作）：

- **会话菜单**换成 DSH 的六项、顺序与图标一致：置顶会话 / 重命名 / 分叉会话 / 复制 Session ID /
  在应用中打开 / 归档会话，浮层是 16dp 圆角白卡 + 阴影、靠右贴着被点的行
  （`KiluxSessionMenu`，图标全部取自 `artwork.ts`：`pin-fill`/`edit-outline`/`branch-outline`/
  `copy-outline`/`right-up-outline`/`archive-outline`）。
- **工作区分组**：侧栏按 `workspace` 分组渲染（`item_workspace_group.xml`），组内置顶优先；
  删掉了原来写死的单行工作区，避免重复。
- **行内操作**：当前会话行左侧显示状态点、右侧显示删除图标（对应 DSH 行内的 trash/pin）。
- **附件**：`＋` → 文件打开系统文件选择器（DocumentsUI）。图片（PNG/JPEG/WebP/GIF，
  单张 ≤4 MB）复制到 `~/.kilux/uploads/<时间>-<名字>`，请求时按 provider 协议转成
  base64 图片块真正发给模型；其他文件原样保存（≤50 MB，只读），模型收到一行只读路径
  句柄，需要时用 `read` 工具读取。输入框上方显示附件胶囊，可逐个移除；消息气泡只显示
  用户文字，不显示路径或文件内容。空文字 + 附件会以「请查看附件。」发送。
- 之前几轮的模型标签 / 轮次状态条 / 上下文环保持不变。

截图：`docs/reference/kilux-agent-ui/kilux-native-{drawer,session-menu}.png`。

### 第七轮（goal round 6）

聊天框的 Markdown 保真：

- **表格**：`| a | b |` 连续行解析成独立段，渲染成浅底卡片——首行加粗、行间 hairline、
  单元格等权分列（`view_table` 在 adapter 里现搭）。修了"表格前的正文跑到表格后面"的顺序 bug。
- **行内代码**：换成自绘的 `KiluxRoundedBackgroundSpan`（4px 圆角 + 内边距），
  不再用只能画直角的 `BackgroundColorSpan`。
- **行高**：助手正文 24/14、气泡 22/14，按 DSH 的 `line-height` 折算成
  `lineSpacingMultiplier`（1.71 / 1.57）。

截图：`docs/reference/kilux-agent-ui/kilux-native-table.png`。cargo test 40 项仍通过。
