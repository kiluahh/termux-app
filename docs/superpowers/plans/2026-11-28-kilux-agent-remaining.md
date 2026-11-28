# Kilux Agent 对齐剩余工作 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 收掉 Kilux 与 DSH 在「多会话状态、失败重试、工具卡片、历史步骤元数据、模型设置」上的剩余差距，并做一轮真机验收。

**Architecture:** 原生 Java/AppCompat 前端 + Rust axum `kilux-agent` 内核。会话状态以 JSONL 为唯一持久化，前端经 SSE 消费实时事件、经 HTTP 读回放；工具/模型/预设/工作区都按会话记录。新增能力优先补内核事件与测试，再补前端。

**Tech Stack:** Java 8 / AppCompat / RecyclerView / XML；Rust 2021 / axum / tokio / reqwest / serde；Android emulator API 35；构建 `scripts/build-android.sh`。

---

## 当前完成度基线

已完成、无需重做：

- 模型 UI：提供商注册表、自定义提供商、四种协议、抓取模型、模型元数据、恢复默认目录、重试策略、按会话模型选择。
- Agent 预设：内置/自定义、默认值、新会话选择、按会话记录。
- 工作区：新会话 hero 从已有工作区选择、SAF 添加、侧栏分组。
- 工具：bash/read/write/edit/glob/grep/web_search/web_fetch/subagent/termux_api/schedule；失败结果、600s 超时、取消时中断工具；web_search 走 Exa keyless MCP。
- 多会话：per-session 模型/预设/工作区/running/queue/steer、删除/归档/置顶/分叉/未读。
- 历史：时间戳、turn 时长、错误/取消/steer 回放、半截回复持久化、ZIP 导出。
- 外观/系统：深色、返回箭头、未读点、侧栏全屏右滑、内核断线自动重启、Agent 存储设置、提示词只按真实工具生成。

剩余差距按优先级：

| 优先级 | 事项 | 现状 |
|---|---|---|
| P0 | 侧栏后台 turn 状态不及时、排队消息不可见 | 只在操作后刷新 running；queue 只 toast |
| P0 | API 失败没有可操作的重试/继续入口 | 只有一行红字 |
| P1 | 工具卡片还不是 DSH 的 ReadBlock/DiffBlock/SearchBlock/WebBlock | 已有简化版，缺行号/折叠/分组/高度上限 |
| P1 | 工作步骤没有每步状态、耗时、token 元数据 | 只有 turn 总时长 |
| P2 | 提供商设置缺密钥显示/复制、连接测试 | 编辑器只有输入框 |
| P0 | 全量回归与目标收尾 | 需要跨 provider/预设/深色/失败路径验收 |

---

## Task 0: 建立基线

**Files:**
- Test: `crates/kilux-agent/src/**`
- Verify: `super-termux/apps/android/app/build/outputs/apk/debug/termux-app_apt-android-7-debug_x86_64.apk`

- [ ] **Step 1: 跑内核测试**

Run: `cd kilux-agent && cargo test`
Expected: `test result: ok. 157 passed; 0 failed; 1 ignored`

- [ ] **Step 2: 构建并安装**

Run: `cd super-termux && scripts/build-android.sh assembleDebug --offline`
Run: `adb install -r apps/android/app/build/outputs/apk/debug/termux-app_apt-android-7-debug_x86_64.apk`
Record the new version from `adb shell dumpsys package com.termux | grep versionName`.

- [ ] **Step 3: 真机冒烟**

打开 App → 新建会话 → 发一条 mock 消息，确认模型选区、发送、SSE、侧栏都正常。

---

## Task 1: 侧栏实时状态 + 排队 Dock

**Files:**
- Modify: `super-termux/apps/android/app/src/main/java/com/termux/app/KiluxAgentActivity.java`
- Modify: `super-termux/apps/android/app/src/main/res/layout/view_composer.xml`
- Test: 设备手工验证（无 JVM 测试框架）

**目标行为：** 其他会话在后台跑 turn 时，侧栏的 running/未读最多 5 秒内更新；当前会话排队的消息显示「已排队 N 条」，并能看到队首内容。

- [ ] **Step 1: 加排队提示 View**

在 `view_composer.xml` 根 `LinearLayout` 内、输入卡之前加：

```xml
<TextView
    android:id="@+id/kilux_queue_hint"
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    android:layout_marginStart="8dp"
    android:layout_marginEnd="8dp"
    android:layout_marginBottom="4dp"
    android:textColor="@color/kilux_tertiary"
    android:textSize="12sp"
    android:visibility="gone" />
```

- [ ] **Step 2: 维护 queue hint**

在 `KiluxAgentActivity` 增加字段和刷新方法：

```java
private TextView queueHint;

private void updateQueueHint() {
    if (queueHint == null) return;
    java.util.ArrayDeque<String> queue = queuedBySession.get(session);
    int count = queue == null ? 0 : queue.size();
    if (count == 0) {
        queueHint.setVisibility(View.GONE);
        return;
    }
    String first = queue.peek();
    queueHint.setText("已排队 " + count + " 条 · " + first);
    queueHint.setVisibility(View.VISIBLE);
}
```

在 `onCreate` 里 `queueHint = findViewById(R.id.kilux_queue_hint);`，在 `submit()` 入队、`finishTurn()` 出队、`openSession()`、`onResume()` 后调用 `updateQueueHint()`。

- [ ] **Step 3: 会话列表轮询**

增加：

```java
private final android.os.Handler sessionWatch =
    new android.os.Handler(android.os.Looper.getMainLooper());
private boolean sessionPollScheduled;

private void scheduleSessionPoll() {
    if (sessionPollScheduled || isFinishing() || isDestroyed()) return;
    sessionPollScheduled = true;
    sessionWatch.postDelayed(() -> {
        sessionPollScheduled = false;
        if (!runningSessions.isEmpty()) refreshSessions();
    }, 4_000);
}
```

在 `refreshSessions()` 的 `onResult` 末尾调用 `scheduleSessionPoll()`；`onPause()` 里 `sessionWatch.removeCallbacksAndMessages(null)`。

- [ ] **Step 4: 验证**

1. 会话 A 在跑慢流；切到会话 B。
2. 观察侧栏 A 的 running 点/状态 5 秒内出现，结束后 5 秒内消失。
3. 在 A 运行中排队两条消息，确认 composer 上方显示「已排队 2 条 · 第一条」。

Expected: 不需要手动刷新，队列可见。

---

## Task 2: API 失败的可操作错误卡

**Files:**
- Modify: `super-termux/apps/android/app/src/main/java/com/termux/app/ChatItem.java`
- Modify: `super-termux/apps/android/app/src/main/java/com/termux/app/KiluxChatAdapter.java`
- Modify: `super-termux/apps/android/app/src/main/res/layout/item_chat_error.xml`
- Modify: `super-termux/apps/android/app/src/main/java/com/termux/app/KiluxAgentActivity.java`
- Test: mock provider 返回 401/500/连接失败

**目标行为：** 失败行不是纯文本，而是「错误摘要 + 重试 + 复制」；重试用最近一次用户输入重新发 turn，复制把完整错误放剪贴板。

- [ ] **Step 1: 扩展 ChatItem**

```java
static ChatItem error(String text, String retryText) {
    ChatItem item = new ChatItem(ERROR);
    item.text = text;
    item.retryText = retryText == null ? "" : retryText;
    return item;
}
```

`ChatItem` 增加 `String retryText = "";`。

- [ ] **Step 2: 错误卡布局**

`item_chat_error.xml` 改为纵向：`TextView`（错误正文，`kilux_error`）+ 两个无边框小按钮「重试」「复制错误」，按钮 tertiary 13sp，重试按钮只有 `retryText` 非空才显示。

- [ ] **Step 3: 事件与重试**

在 `case "error"` 中先 `finishTurn()`，然后用最近一次用户输入创建：

```java
String last = lastUserTextBySession.get(session);
adapter.add(ChatItem.error(event.optString("message"), last));
```

新增 `Map<String, String> lastUserTextBySession`，在 `submit()`/`submitText()`/插话成功后写入。

Adapter 的 ERROR 分支把 `retry` 的点击回调给 Activity：

```java
public interface ErrorAction {
    void onRetry(ChatItem item);
    void onCopy(ChatItem item);
}
```

Activity 的 `onRetry` 调 `client.sendTurn(session, item.retryText, ...)`，并用 `adapter.remove(item)` 移除旧错误行；`onCopy` 用 ClipboardManager。

- [ ] **Step 4: 测试**

Mock 一个 `/v1/chat/completions` 返回 500 的 provider；发消息后确认错误卡出现，点重试再次请求，点复制能粘贴完整错误。

Expected: 不再只有一行不可操作的红色文字。

---

## Task 3: DSH 工具卡片补齐

**Files:**
- Modify: `super-termux/apps/android/app/src/main/res/layout/item_chat_tool.xml`
- Modify: `super-termux/apps/android/app/src/main/java/com/termux/app/KiluxChatAdapter.java`
- Modify: `super-termux/apps/android/app/src/main/java/com/termux/app/ChatItem.java`
- Docs: `docs/agent/native-ui-parity.md`

**目标行为：** read/write/edit/search/web 卡片接近 DSH：路径头、行号、`+N -M`、文件分组、折叠/展开、高度上限。

- [ ] **Step 1: ReadBlock 行号与头**

`read` 展开时头部显示路径 + 行数；正文按内核 `1| ` 行号原样显示，不再叠加 UI 行号。没有行号时生成 `1  内容`。

验收：打开 `read` 一个 5 行文件，行号 1..5，不出现 `1  1|` 双编号。

- [ ] **Step 2: DiffBlock 行号**

`write`/`edit` 差异正文每行前缀：

```text
+  12 新增内容
-  8  删除内容
   3  上下文
```

`toolDiffLines()` 同时返回行号；折叠行保留 `+N -M`。write 的 content 末尾空行不再算新增行。

- [ ] **Step 3: SearchBlock 分组折叠**

`grep` 按文件分组，文件头可点击收起/展开该文件；卡片顶部显示「N 处匹配 · K 个文件」，超出 16 行显示「展开全部」。

- [ ] **Step 4: WebBlock**

`web_fetch` 头显示最终 URL/域名；正文截断 12 行，卡片高度上限约 280dp，可滚动；`web_search` 显示结果数 + 每条的标题/URL/摘要。

- [ ] **Step 5: 验证**

分别用 mock 触发 read/write/edit/grep/web_fetch/web_search，逐项截图；确认默认折叠一行、展开不遮住 composer、滚动正常。

---

## Task 4: 工作步骤元数据

**Files:**
- Modify: `crates/kilux-agent/src/agent.rs`
- Modify: `crates/kilux-agent/src/server.rs`
- Modify: `crates/kilux-agent/src/session.rs`
- Modify: `super-termux/apps/android/app/src/main/java/com/termux/app/ChatItem.java`
- Modify: `super-termux/apps/android/app/src/main/java/com/termux/app/KiluxChatAdapter.java`
- Test: `crates/kilux-agent/src/server.rs` 的 replay 测试

**目标行为：** 每个工具行记录开始/结束时间与状态（ok/error/stopped）；过程头显示本 turn 步数、工具数、总耗时；回放后仍显示真实耗时。

- [ ] **Step 1: 内核记录工具时间**

`AgentEvent::Tool` 增加 `started: u64`；`AgentEvent::ToolResult` 增加 `finished: u64`。在 agent loop 调工具前 `now_ms()`，工具返回后再次 `now_ms()`；事件转换与 SSE 序列化带上。

- [ ] **Step 2: 回放时间**

`recorded_events` 处理 `type:"message"` 的 tool 结果时把外层的 `time` 作为 finished；assistant tool_calls 行的 `time` 作为 started。无 time 的旧日志保持 0，前端按 0 处理。

- [ ] **Step 3: UI**

`ChatItem.toolStartedAt/toolFinishedAt`，折叠行右侧显示耗时（`1.2s`）；过程头统计：

```java
"已完成 · 3 步 · 2 个工具 · 42秒"
```

取消时状态显示「已停止」。

- [ ] **Step 4: 测试**

新增 replay 测试：tool 行带 started/finished 时，事件顺序和值正确；设备打开历史会话，工具耗时不是 0。

---

## Task 5: 提供商设置收尾

**Files:**
- Modify: `super-termux/apps/android/app/src/main/java/com/termux/app/KiluxProviderDialog.java`
- Modify: `super-termux/apps/android/app/src/main/java/com/termux/app/KiluxModelsPanel.java`
- Modify: `super-termux/apps/android/app/src/main/java/com/termux/app/KiluxClient.java`
- Docs: `docs/agent/native-ui-parity.md`

**目标行为：** API key 可显示/隐藏/复制；提供商编辑器有「测试连接」按钮，用 `/v1/providers/{id}/fetch-models` 验证 baseUrl+key，并把结果/错误显示在行内。

- [ ] **Step 1: 密钥行加眼睛按钮**

`KiluxProviderDialog` 的 API key 输入右侧 `ImageButton`，切换 `InputType.TYPE_TEXT_VARIATION_PASSWORD` 与可见文本，`contentDescription` 分别「显示密钥」「隐藏密钥」。

- [ ] **Step 2: 测试连接**

```java
private void testProvider() {
    String providerId = declaredId();
    client.fetchModels(providerId, new KiluxClient.Callback<List<ProviderModel>>() {
        @Override public void onResult(List<ProviderModel> models) {
            status.setText("连接成功，发现 " + models.size() + " 个模型");
        }
        @Override public void onError(String message) {
            status.setText("连接失败：" + message);
        }
    });
}
```

按钮只在编辑已保存 provider 时可用；新建 provider 先保存再测试。

- [ ] **Step 3: 验证**

配置无 key 的 DeepSeek，点测试连接应显示 401/缺 key；填有效 mock key 后显示模型数。

---

## Task 6: 全量验收与收尾

**Files:**
- Docs: `docs/agent/kilux-agent.md`, `docs/agent/native-ui-parity.md`
- Verify: 设备 + `cargo test`

- [ ] **Step 1: 回归矩阵**

至少覆盖：

1. DeepSeek `anthropic-messages` + mock `openai-completions` + Gemini/Responses mock。
2. 标准 / PTC / 极简 / 创建 + 一个自定义预设。
3. 空 key、401、500、连接拒绝、慢流停止、工具运行中停止。
4. 两个会话同时跑、切换、排队、未读、per-session 模型。
5. 深色/浅色：侧栏标题、设置返回、自动化返回、工具卡、Diff +/-。
6. 新会话：已有工作区下拉、Agent 预设下拉、SAF 添加工作区。
7. 历史：时间戳、耗时、错误卡重试、ZIP 导出。

- [ ] **Step 2: 更新文档**

把每个任务的最终行为写进两份 docs；记录测试数、版本、已知限制。

- [ ] **Step 3: 版本与安装**

Run: `cd super-termux && scripts/build-android.sh assembleDebug --offline`
Install and verify version.
Only after the matrix passes, mark the goal complete.

---

## 不在这轮计划内

- DSH 的插件系统 / MCP / workflow / 多智能体团队（Kilux 没有 JS 插件宿主）。
- 完整 DSH 的 conversation projection / checkpoint 二进制格式。
- 图片多模态附件（需要 provider 图片消息与内核上传协议一起设计，单独开计划）。

---

## 建议执行顺序

1. Task 0 基线
2. Task 1 状态同步
3. Task 2 错误重试
4. Task 3 工具卡片
5. Task 4 步骤元数据
6. Task 5 提供商设置
7. Task 6 验收
