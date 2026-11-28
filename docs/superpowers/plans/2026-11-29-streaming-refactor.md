# 流式输出重构实现计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 按主流 Android 流式方案补齐“尾部 Markdown 修复、结构增量通知、基于内容身份的滚动跟随”，消除轮次结束跳顶与上划被抢滚动。

**Architecture:** 保留现有 SSE/合帧链路，新增 `KiluxMarkdownTail`（流式尾部修复）、`KiluxVisibleDiff`（结构变化 DiffUtil）、`KiluxScrollController`（跟随状态机 + 尾部数学 + 身份锚点）；`KiluxChatAdapter` 的结构变更统一走 `applyVisible`，`Activity.finishTurn` 改为“记录锚点 → 停运行行 → Diff 折叠 → 布局后恢复”。

**Tech Stack:** Java、AndroidX RecyclerView、DiffUtil、Robolectric 4.10、JUnit4、Gradle。

**设计文档:** [2026-11-29-streaming-refactor-design.md](../specs/2026-11-29-streaming-refactor-design.md)

**通用约定**

- 分支：`refactor/streaming-mainstream`（从 `refactor/streaming-dsh` 拉出）。
- 不升版本：构建时带 `KILUX_NO_VERSION_BUMP=1`。
- 提交身份：`git -c user.name=Kiluahh -c user.email=ink.reaf@outlook.com commit -m "..."`。
- 单测命令（在 `super-termux/apps/android/` 下）：
  `./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx1g :app:testDebugUnitTest --offline`
- 构建 debug（在 `super-termux/` 下）：
  `KILUX_NO_VERSION_BUMP=1 ./scripts/build-android.sh assembleDebug --no-daemon -Dorg.gradle.jvmargs=-Xmx2g`
- 不新增第三方依赖；不修改 kernel 协议；不推送远端。

---

### Task 1: 分支与基线

**Files:**
- 无代码改动。

- [ ] **Step 1: 切分支**

```bash
cd /home/kilua/Programming/agent-termux/super-termux
git switch -c refactor/streaming-mainstream
```

- [ ] **Step 2: 跑基线测试**

```bash
cd apps/android
./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx1g :app:testDebugUnitTest --offline
```

Expected: `BUILD SUCCESSFUL`，181 个测试，0 failures（记录实际数字；若基线已变，先停下来说明）。

- [ ] **Step 3: 确认工作树干净**

```bash
git status --short
```

Expected: 无输出（设计/计划文档可单独提交）。

- [ ] **Step 4: 提交文档**

```bash
cd /home/kilua/Programming/agent-termux/super-termux
git add docs/superpowers/specs/2026-11-29-streaming-refactor-design.md \
        docs/superpowers/plans/2026-11-29-streaming-refactor.md
git -c user.name=Kiluahh -c user.email=ink.reaf@outlook.com \
    commit -m "docs: 流式输出重构设计与实施计划"
```

---

### Task 2: 滚动诊断（先钉死跳顶原因）

**Files:**
- Create: `apps/android/app/src/main/java/com/termux/app/KiluxScrollTrace.java`
- Modify: `apps/android/app/src/main/java/com/termux/app/KiluxAgentActivity.java`
- Test: 无（日志，手工验证）

- [ ] **Step 1: 新增 debug 日志工具**

```java
package com.termux.app;

import android.util.Log;

/** 仅在 debug 包输出滚动诊断；tag 固定为 KiluxScroll，便于 adb 过滤。 */
final class KiluxScrollTrace {

    private static final String TAG = "KiluxScroll";

    private KiluxScrollTrace() {
    }

    static void log(String event, Object... pairs) {
        if (!BuildConfig.DEBUG) return;
        StringBuilder out = new StringBuilder(event);
        for (int index = 0; index + 1 < pairs.length; index += 2) {
            out.append(' ').append(pairs[index]).append('=').append(pairs[index + 1]);
        }
        Log.d(TAG, out.toString());
    }
}
```

- [ ] **Step 2: 在关键路径打点**

`KiluxAgentActivity` 增加 `scrollSnapshot()`：

```java
private String scrollSnapshot() {
    RecyclerView.LayoutManager manager = transcript.getLayoutManager();
    if (!(manager instanceof LinearLayoutManager)) return "no-lm";
    LinearLayoutManager linear = (LinearLayoutManager) manager;
    int first = linear.findFirstVisibleItemPosition();
    int last = linear.findLastVisibleItemPosition();
    View firstView = first == RecyclerView.NO_POSITION ? null : linear.findViewByPosition(first);
    View lastView = last == RecyclerView.NO_POSITION ? null : linear.findViewByPosition(last);
    return "follow=" + followTail
        + " state=" + transcript.getScrollState()
        + " size=" + adapter.size()
        + " first=" + first + "@" + (firstView == null ? "-" : firstView.getTop())
        + " last=" + last + "@" + (lastView == null ? "-" : lastView.getBottom())
        + " viewport=" + transcript.getHeight()
        + " padBottom=" + transcript.getPaddingBottom();
}
```

调用点：

```java
// startTurn() 末尾
KiluxScrollTrace.log("startTurn", scrollSnapshot());

// finishTurn() 开头、setTurnExpanded 之后、restoreScrollAnchor 之后
KiluxScrollTrace.log("finishTurn:begin", scrollSnapshot());
KiluxScrollTrace.log("finishTurn:collapsed", scrollSnapshot());
KiluxScrollTrace.log("finishTurn:restored", scrollSnapshot());

// scrollToEnd() / tailScroll.run() / onScrollStateChanged()
KiluxScrollTrace.log("scrollToEnd", "force=" + force, scrollSnapshot());
```

`tailScroll` 的 `run()` 里先打 `KiluxScrollTrace.log("tailScroll", scrollSnapshot());` 再 `scrollBy`。

- [ ] **Step 3: 编译**

```bash
cd apps/android
./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx1g :app:assembleDebug --offline
```

Expected: `BUILD SUCCESSFUL`。

- [ ] **Step 4: 模拟器复现并抓日志**

```bash
# 终端 A：mock provider（默认 8787）
cd /home/kilua/Programming/agent-termux/super-termux
python3 tools/demo/mock_deepseek.py 8787

# 终端 B：安装 x86_64 debug 包
adb -s emulator-5554 install -r apps/android/app/build/outputs/apk/debug/termux-app_apt-android-7-debug_x86_64.apk
```

App 内：设置 → 模型 → 新增 provider，Base URL 填 `http://10.0.2.2:8787/v1`，API Key 任意；发一条会触发工具调用的消息，流式中段上划 3 屏，等结束。然后：

```bash
adb -s emulator-5554 logcat -d -s KiluxScroll > /tmp/kilux-scroll.log
grep -n "finishTurn\|tailScroll\|onScrollState" /tmp/kilux-scroll.log | tail -40
```

- [ ] **Step 5: 记录结论并提交**

在计划文档末尾追加“诊断结论”小节（复现/未复现、跳变发生在哪两个打点之间）。若复现，后续 Task 7/8 直接按日志验证；若未复现，保留打点，等用户提供真机 `adb logcat -s KiluxScroll`。

```bash
git add apps/android/app/src/main/java/com/termux/app/KiluxScrollTrace.java \
        apps/android/app/src/main/java/com/termux/app/KiluxAgentActivity.java \
        docs/superpowers/plans/2026-11-29-streaming-refactor.md
git -c user.name=Kiluahh -c user.email=ink.reaf@outlook.com \
    commit -m "chore(stream): 滚动路径诊断日志"
```

---

### Task 3: 流式尾部 Markdown 修复

**Files:**
- Create: `apps/android/app/src/main/java/com/termux/app/KiluxMarkdownTail.java`
- Test: `apps/android/app/src/test/java/com/termux/app/KiluxMarkdownTailTest.java`

- [ ] **Step 1: 写失败测试**

```java
package com.termux.app;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class KiluxMarkdownTailTest {

    @Test
    public void closes_unclosed_bold() {
        assertEquals("**bold**", KiluxMarkdownTail.repair("**bold"));
    }

    @Test
    public void closes_unclosed_inline_code() {
        assertEquals("`code`", KiluxMarkdownTail.repair("`code"));
    }

    @Test
    public void closes_unclosed_strike() {
        assertEquals("~~gone~~", KiluxMarkdownTail.repair("~~gone"));
    }

    @Test
    public void drops_incomplete_link_label() {
        assertEquals("see ", KiluxMarkdownTail.repair("see [label"));
    }

    @Test
    public void closes_link_when_url_missing_closing_paren() {
        assertEquals("see [label](https://x)", KiluxMarkdownTail.repair("see [label](https://x"));
    }

    @Test
    public void leaves_open_fence_untouched() {
        String text = "```java\nint a = 1;";
        assertEquals(text, KiluxMarkdownTail.repair(text));
    }

    @Test
    public void leaves_complete_markdown_untouched() {
        String text = "a **bold** and `code` and [link](https://x)";
        assertEquals(text, KiluxMarkdownTail.repair(text));
    }

    @Test
    public void ignores_markers_inside_inline_code() {
        assertEquals("use `a**b` ok", KiluxMarkdownTail.repair("use `a**b` ok"));
    }

    @Test
    public void repair_is_idempotent() {
        String once = KiluxMarkdownTail.repair("**half `code");
        assertEquals(once, KiluxMarkdownTail.repair(once));
    }

    @Test
    public void every_prefix_is_safe() {
        String full = "start **bold** mid `code` and [link](https://x) end\n"
            + "- item **one**\n- item two\n";
        for (int end = 0; end <= full.length(); end += 1) {
            String repaired = KiluxMarkdownTail.repair(full.substring(0, end));
            assertEquals(repaired, KiluxMarkdownTail.repair(repaired));
        }
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

```bash
cd apps/android
./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx1g :app:testDebugUnitTest --offline \
  --tests "com.termux.app.KiluxMarkdownTailTest"
```

Expected: 编译失败，`KiluxMarkdownTail` 不存在。

- [ ] **Step 3: 实现**

```java
package com.termux.app;

/**
 * 流式正文的尾部修复：只处理“还没收到闭合符”的行内标记。
 *
 * <p>规则（只作用于 streaming 文本，结束后必须传原文）：
 * 奇数个 ** / ~~ / 单反引号 → 末尾补一个闭合符；
 * 末尾未成链接的 [label → 从 [ 起截断；
 * 末尾 [label](url 缺右括号 → 补 )；
 * 未闭合 ``` 围栏原样保留（代码块渐进显示）；
 * 修复只发生在最后一个已闭合围栏之后，绝不改写代码块内容。
 * 不处理单星号斜体与三重强调（渲染器本就不支持，避免误判）。
 */
final class KiluxMarkdownTail {

    private KiluxMarkdownTail() {
    }

    static String repair(String text) {
        if (text == null || text.isEmpty()) return "";
        int safeStart = lastClosedFenceEnd(text);
        String head = safeStart <= 0 ? "" : text.substring(0, safeStart);
        String tail = text.substring(Math.max(0, safeStart));
        if (hasOpenFence(tail)) return text;
        return head + repairInline(tail);
    }

    private static String repairInline(String text) {
        int bold = 0;
        int strike = 0;
        boolean inCode = false;
        for (int index = 0; index < text.length(); index += 1) {
            char current = text.charAt(index);
            if (current == '`') {
                inCode = !inCode;
                continue;
            }
            if (inCode) continue;
            if (current == '*' && index + 1 < text.length() && text.charAt(index + 1) == '*') {
                bold ^= 1;
                index += 1;
            } else if (current == '~' && index + 1 < text.length()
                && text.charAt(index + 1) == '~') {
                strike ^= 1;
                index += 1;
            }
        }

        StringBuilder out = new StringBuilder(text);
        int lastOpen = text.lastIndexOf('[');
        int lastLink = text.lastIndexOf("](");
        int lastClose = text.lastIndexOf(')');
        if (lastOpen >= 0 && lastOpen > lastClose && lastLink <= lastOpen) {
            out.setLength(lastOpen);
        } else if (lastLink > lastClose) {
            out.append(')');
        }
        if (inCode) out.append('`');
        if (bold == 1) out.append("**");
        if (strike == 1) out.append("~~");
        return out.toString();
    }

    /** 最后一个已闭合围栏的结束位置（闭合行含换行）；没有闭合围栏返回 0。 */
    private static int lastClosedFenceEnd(String text) {
        boolean open = false;
        int end = 0;
        int start = 0;
        while (start <= text.length()) {
            int lineEnd = text.indexOf('\n', start);
            if (lineEnd < 0) lineEnd = text.length();
            if (text.substring(start, lineEnd).trim().startsWith("```")) {
                open = !open;
                if (!open) end = Math.min(text.length(), lineEnd + 1);
            }
            if (lineEnd == text.length()) break;
            start = lineEnd + 1;
        }
        return end;
    }

    /** 末尾是否存在未闭合的 ``` 围栏（行首起算）。 */
    static boolean hasOpenFence(String text) {
        boolean open = false;
        int start = 0;
        while (start <= text.length()) {
            int end = text.indexOf('\n', start);
            if (end < 0) end = text.length();
            if (text.substring(start, end).trim().startsWith("```")) open = !open;
            if (end == text.length()) break;
            start = end + 1;
        }
        return open;
    }
}
```

- [ ] **Step 4: 运行测试确认通过**

```bash
./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx1g :app:testDebugUnitTest --offline \
  --tests "com.termux.app.KiluxMarkdownTailTest"
```

Expected: 10 tests, 0 failures。

- [ ] **Step 5: 提交**

```bash
git add apps/android/app/src/main/java/com/termux/app/KiluxMarkdownTail.java \
        apps/android/app/src/test/java/com/termux/app/KiluxMarkdownTailTest.java
git -c user.name=Kiluahh -c user.email=ink.reaf@outlook.com \
    commit -m "feat(stream): 流式 Markdown 尾部修复"
```

---

### Task 4: 未闭合代码围栏的块标记

**Files:**
- Modify: `apps/android/app/src/main/java/com/termux/app/KiluxMarkdown.java`
- Modify: `apps/android/app/src/main/java/com/termux/app/KiluxChatAdapter.java:989`
- Test: `apps/android/app/src/test/java/com/termux/app/KiluxMarkdownTest.java`（新建）

- [ ] **Step 1: 写失败测试**

```java
package com.termux.app;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

public class KiluxMarkdownTest {

    @Test
    public void marks_unclosed_fence_open() {
        List<KiluxMarkdown.Block> blocks = KiluxMarkdown.blocks("```java\nint a = 1;");
        assertTrue(blocks.get(blocks.size() - 1).open);
    }

    @Test
    public void closed_fence_is_not_open() {
        List<KiluxMarkdown.Block> blocks = KiluxMarkdown.blocks("```java\nint a = 1;\n```");
        assertFalse(blocks.get(0).open);
    }
}
```

- [ ] **Step 2: 运行确认失败**

```bash
./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx1g :app:testDebugUnitTest --offline \
  --tests "com.termux.app.KiluxMarkdownTest"
```

Expected: 编译失败（`open` 不存在）。

- [ ] **Step 3: 加字段并赋值**

`Block` 增加 `boolean open;`。`blocks()` 里闭合分支用 `codeBlock(code.toString(), language, false)`，结尾未闭合分支用 `codeBlock(code.toString(), language, true)`；`codeBlock` 增加第三参数。

`blockSignature` 追加 `+ "|" + block.open`。

`KiluxChatAdapter.codeBlock(String text, String language)` 改为 `codeBlock(String text, String language, boolean open)`，当 `open` 时隐藏 `R.id.kilux_code_copy`：

```java
case CODE: {
    View card = codeBlock(block.text, block.language, block.open);
    ...
}
```

```java
private View codeBlock(String text, String language, boolean open) {
    // ...原有 inflate 逻辑不变
    ImageButton copy = card.findViewById(R.id.kilux_code_copy);
    copy.setVisibility(open ? View.GONE : View.VISIBLE);
    if (!open) bindCopy(copy, text);
    return card;
}
```

- [ ] **Step 4: 运行测试**

```bash
./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx1g :app:testDebugUnitTest --offline \
  --tests "com.termux.app.KiluxMarkdownTest"
```

Expected: PASS。

- [ ] **Step 5: 提交**

```bash
git add apps/android/app/src/main/java/com/termux/app/KiluxMarkdown.java \
        apps/android/app/src/main/java/com/termux/app/KiluxChatAdapter.java \
        apps/android/app/src/test/java/com/termux/app/KiluxMarkdownTest.java
git -c user.name=Kiluahh -c user.email=ink.reaf@outlook.com \
    commit -m "feat(stream): 未闭合代码块标记并隐藏复制"
```

---

### Task 5: 渲染时只对 streaming 文本做修复

**Files:**
- Modify: `apps/android/app/src/main/java/com/termux/app/KiluxChatAdapter.java:768`
- Test: `apps/android/app/src/test/java/com/termux/app/KiluxChatAdapterStreamingTest.java`

- [ ] **Step 1: 写失败测试**

```java
package com.termux.app;

import static org.junit.Assert.assertEquals;

import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.recyclerview.widget.RecyclerView;

import com.termux.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class KiluxChatAdapterStreamingTest {

    private KiluxChatAdapter adapter() {
        ContextThemeWrapper context = new ContextThemeWrapper(
            RuntimeEnvironment.getApplication(), R.style.Theme_TermuxApp_DayNight_NoActionBar);
        return new KiluxChatAdapter(context, null);
    }

    private static View bind(KiluxChatAdapter adapter, int position) {
        FrameLayout parent = new FrameLayout(adapterContext(adapter));
        RecyclerView.ViewHolder holder = adapter.onCreateViewHolder(
            parent, adapter.getItemViewType(position));
        adapter.onBindViewHolder(holder, position);
        return holder.itemView;
    }

    private static android.content.Context adapterContext(KiluxChatAdapter adapter) {
        return new ContextThemeWrapper(RuntimeEnvironment.getApplication(),
            R.style.Theme_TermuxApp_DayNight_NoActionBar);
    }

    @Test
    public void streaming_tail_hides_raw_bold_marker() {
        KiluxChatAdapter adapter = adapter();
        ChatItem item = ChatItem.assistant("**bo");
        item.streaming = true;
        adapter.add(item);

        LinearLayout blocks = bind(adapter, 0).findViewById(R.id.kilux_blocks);
        TextView tail = (TextView) blocks.getChildAt(blocks.getChildCount() - 1);
        assertEquals("bo", tail.getText().toString());
    }

    @Test
    public void finished_text_keeps_raw_source() {
        KiluxChatAdapter adapter = adapter();
        ChatItem item = ChatItem.assistant("**bo");
        adapter.add(item);

        LinearLayout blocks = bind(adapter, 0).findViewById(R.id.kilux_blocks);
        TextView tail = (TextView) blocks.getChildAt(blocks.getChildCount() - 1);
        assertEquals("**bo", tail.getText().toString());
    }
}
```

若 `item_chat_assistant.xml` 的块容器 id 不是 `kilux_blocks`，先在 Step 1 用实际 id 替换（`grep -n "kilux_blocks" res/layout/item_chat_assistant.xml`）。

- [ ] **Step 2: 运行确认失败**

Expected: 第一个测试得到 `"**bo"`（或 `"**bo"` 渲染后的原文），不是 `"bo"`。

- [ ] **Step 3: 接入修复**

```java
private void bindAssistantBlocks(LinearLayout blocks, ChatItem item) {
    String source = item.streaming ? KiluxMarkdownTail.repair(item.text) : item.text;
    java.util.List<KiluxMarkdown.Block> list = KiluxMarkdown.blocks(source);
    ...
}
```

其余逻辑不变（非流式整条重排；流式只换最后一块）。

- [ ] **Step 4: 运行测试**

```bash
./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx1g :app:testDebugUnitTest --offline \
  --tests "com.termux.app.KiluxChatAdapterStreamingTest"
```

Expected: 2 tests PASS。

- [ ] **Step 5: 提交**

```bash
git add apps/android/app/src/main/java/com/termux/app/KiluxChatAdapter.java \
        apps/android/app/src/test/java/com/termux/app/KiluxChatAdapterStreamingTest.java
git -c user.name=Kiluahh -c user.email=ink.reaf@outlook.com \
    commit -m "feat(stream): streaming 正文使用尾部修复文本"
```

---

### Task 6: 结构变化改用 DiffUtil

**Files:**
- Create: `apps/android/app/src/main/java/com/termux/app/KiluxVisibleDiff.java`
- Modify: `apps/android/app/src/main/java/com/termux/app/KiluxChatAdapter.java`
- Modify: `apps/android/app/src/main/java/com/termux/app/KiluxAgentActivity.java:2090`
- Test: `apps/android/app/src/test/java/com/termux/app/KiluxVisibleDiffTest.java`
- Test: `apps/android/app/src/test/java/com/termux/app/KiluxChatAdapterStructuralTest.java`

- [ ] **Step 1: 写 Diff 失败测试**

```java
package com.termux.app;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.Test;

public class KiluxVisibleDiffTest {

    @Test
    public void same_instance_is_same_item() {
        ChatItem item = ChatItem.assistant("x");
        assertTrue(KiluxVisibleDiff.sameItem(item, item));
    }

    @Test
    public void different_turn_headers_are_different_items() {
        ChatItem a = ChatItem.turnHeader(1);
        ChatItem b = ChatItem.turnHeader(2);
        assertFalse(KiluxVisibleDiff.sameItem(a, b));
    }

    @Test
    public void tool_rows_match_by_call_id() {
        ChatItem a = ChatItem.tool("bash", "{}", "call-1");
        ChatItem b = ChatItem.tool("bash", "{}", "call-1");
        assertTrue(KiluxVisibleDiff.sameItem(a, b));
    }

    @Test
    public void expanded_toggle_changes_content() {
        ChatItem a = ChatItem.assistant("x");
        ChatItem b = ChatItem.assistant("x");
        a.expanded = true;
        b.expanded = true;
        assertTrue(KiluxVisibleDiff.sameContent(a, b));
        a.expanded = false;
        assertFalse(KiluxVisibleDiff.sameContent(a, b));
    }
}
```

- [ ] **Step 2: 运行确认失败**

Expected: 编译失败。

- [ ] **Step 3: 实现 Diff 回调**

```java
package com.termux.app;

import android.text.TextUtils;

import androidx.recyclerview.widget.DiffUtil;

import java.util.List;

/** 可见行的 Diff：只在结构变化时使用，流式热路径不经过这里。 */
final class KiluxVisibleDiff extends DiffUtil.Callback {

    private final List<ChatItem> before;
    private final List<ChatItem> after;

    KiluxVisibleDiff(List<ChatItem> before, List<ChatItem> after) {
        this.before = before;
        this.after = after;
    }

    @Override
    public int getOldListSize() {
        return before.size();
    }

    @Override
    public int getNewListSize() {
        return after.size();
    }

    @Override
    public boolean areItemsTheSame(int oldPos, int newPos) {
        return sameItem(before.get(oldPos), after.get(newPos));
    }

    @Override
    public boolean areContentsTheSame(int oldPos, int newPos) {
        return sameContent(before.get(oldPos), after.get(newPos));
    }

    static boolean sameItem(ChatItem a, ChatItem b) {
        if (a == b) return true;
        if (a == null || b == null || a.kind != b.kind) return false;
        switch (a.kind) {
            case ChatItem.TURN:
                return a.turnKey == b.turnKey;
            case ChatItem.TOOL:
                return !TextUtils.isEmpty(a.toolCallId) && a.toolCallId.equals(b.toolCallId);
            case ChatItem.LOAD_MORE:
                return true;
            default:
                return false;
        }
    }

    static boolean sameContent(ChatItem a, ChatItem b) {
        return a.kind == b.kind
            && TextUtils.equals(a.text, b.text)
            && a.expanded == b.expanded
            && a.turn == b.turn
            && a.startedAt == b.startedAt
            && a.endedAt == b.endedAt
            && a.cancelled == b.cancelled
            && a.toolRunning == b.toolRunning
            && a.toolError == b.toolError
            && TextUtils.equals(a.toolOutput, b.toolOutput)
            && a.toolExit == b.toolExit
            && a.showActions == b.showActions
            && TextUtils.equals(a.copyText, b.copyText)
            && a.compactionSeq == b.compactionSeq
            && sameChanges(a.changes, b.changes);
    }

    private static boolean sameChanges(List<ChatItem.FileChange> a, List<ChatItem.FileChange> b) {
        if (a == b) return true;
        if (a == null || b == null || a.size() != b.size()) return false;
        for (int index = 0; index < a.size(); index += 1) {
            ChatItem.FileChange left = a.get(index);
            ChatItem.FileChange right = b.get(index);
            if (!TextUtils.equals(left.path, right.path)
                || left.added != right.added
                || left.deleted != right.deleted) return false;
        }
        return true;
    }
}
```

- [ ] **Step 4: 跑 Diff 测试**

```bash
./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx1g :app:testDebugUnitTest --offline \
  --tests "com.termux.app.KiluxVisibleDiffTest"
```

Expected: 4 PASS。

- [ ] **Step 5: Adapter 增加统一入口并替换结构通知**

```java
void applyVisible(Runnable mutation) {
    List<ChatItem> before = new ArrayList<>(visible);
    mutation.run();
    DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new KiluxVisibleDiff(before, visible), true);
    diff.dispatchUpdatesTo(this);
}
```

替换：

```java
void setTurnExpanded(ChatItem turn, boolean expanded) {
    if (turn == null || turn.expanded == expanded || batching) return;
    turn.expanded = expanded;
    applyVisible(this::rebuildVisible);
}

void collapseTurns() {
    boolean changed = false;
    for (ChatItem item : items) {
        if (item.kind == ChatItem.TURN && item.endedAt > 0 && item.expanded) {
            item.expanded = false;
            changed = true;
        }
    }
    if (!changed) return;
    applyVisible(this::rebuildVisible);
}

void failRunningTools() {
    boolean changed = false;
    for (ChatItem item : items) { /* 原逻辑，只改 changed 标记 */ }
    if (!changed) return;
    applyVisible(this::rebuildVisible);
}

void remove(ChatItem item) {
    if (!items.contains(item)) return;
    applyVisible(() -> {
        items.remove(item);
        rebuildVisible();
    });
}
```

```java
private List<ChatItem> batchBefore;

void beginBatch() {
    batching = true;
    batchBefore = new ArrayList<>(visible);
}

void endBatch() {
    if (!batching) return;
    batching = false;
    List<ChatItem> before = batchBefore == null
        ? java.util.Collections.<ChatItem>emptyList() : batchBefore;
    batchBefore = null;
    rebuildVisible();
    DiffUtil.calculateDiff(new KiluxVisibleDiff(before, visible), true)
        .dispatchUpdatesTo(this);
}
```

`replace(List<ChatItem> next)`：

```java
void replace(List<ChatItem> next) {
    int old = visible.size();
    items.clear();
    items.addAll(next);
    batching = false;
    rebuildVisible();
    if (old > 0) notifyItemRangeRemoved(0, old);
    if (!visible.isEmpty()) notifyItemRangeInserted(0, visible.size());
}
```

过程头行内的点击展开（`onBindViewHolder` 的 `TURN` 分支）也改走同一入口：

```java
root.setOnClickListener(view -> setTurnExpanded(item, !item.expanded));
```

`prependAll` 的 `else notifyDataSetChanged();` 删除（没有新增行时不需要通知）。

`Activity.onResume` 的 `adapter.notifyDataSetChanged()` 改为：

```java
if (adapter != null && adapter.reloadPreferences()) {
    adapter.notifyItemRangeChanged(0, adapter.getItemCount());
}
```

- [ ] **Step 6: 写 adapter 通知测试**

```java
package com.termux.app;

import static org.junit.Assert.assertEquals;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.recyclerview.widget.RecyclerView;

import com.termux.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class KiluxChatAdapterStructuralTest {

    private KiluxChatAdapter adapter() {
        ContextThemeWrapper context = new ContextThemeWrapper(
            RuntimeEnvironment.getApplication(), R.style.Theme_TermuxApp_DayNight_NoActionBar);
        return new KiluxChatAdapter(context, null);
    }

    private static final class Recorder extends RecyclerView.AdapterDataObserver {
        int changed;
        int removed;
        int inserted;
        @Override public void onChanged() { changed += 1; }
        @Override public void onItemRangeRemoved(int start, int count) { removed += count; }
        @Override public void onItemRangeInserted(int start, int count) { inserted += count; }
    }

    @Test
    public void collapse_does_not_use_full_invalidate() {
        KiluxChatAdapter adapter = adapter();
        ChatItem header = ChatItem.turnHeader(1);
        header.startedAt = 1;
        header.endedAt = 2;
        ChatItem tool = ChatItem.tool("bash", "{}", "call-1");
        tool.turnKey = header.turnKey;
        adapter.add(header);
        adapter.add(tool);

        Recorder recorder = new Recorder();
        adapter.registerAdapterDataObserver(recorder);
        adapter.setTurnExpanded(header, false);

        assertEquals(0, recorder.changed);
        assertEquals(1, recorder.removed);
    }
}
```

- [ ] **Step 7: 运行结构测试与全量测试**

```bash
./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx1g :app:testDebugUnitTest --offline \
  --tests "com.termux.app.KiluxChatAdapterStructuralTest"
./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx1g :app:testDebugUnitTest --offline
```

Expected: 新增测试通过；全量 0 failures。若历史测试依赖 `notifyDataSetChanged`，按“行为不变、通知方式变”调整断言，不改产品逻辑。

- [ ] **Step 8: 提交**

```bash
git add apps/android/app/src/main/java/com/termux/app/KiluxVisibleDiff.java \
        apps/android/app/src/main/java/com/termux/app/KiluxChatAdapter.java \
        apps/android/app/src/main/java/com/termux/app/KiluxAgentActivity.java \
        apps/android/app/src/test/java/com/termux/app/KiluxVisibleDiffTest.java \
        apps/android/app/src/test/java/com/termux/app/KiluxChatAdapterStructuralTest.java
git -c user.name=Kiluahh -c user.email=ink.reaf@outlook.com \
    commit -m "refactor(stream): 结构变化改用 DiffUtil 增量通知"
```

---

### Task 7: 滚动控制器（跟随状态机 + 身份锚点）

**Files:**
- Create: `apps/android/app/src/main/java/com/termux/app/KiluxScrollController.java`
- Test: `apps/android/app/src/test/java/com/termux/app/KiluxScrollMathTest.java`
- Test: `apps/android/app/src/test/java/com/termux/app/KiluxScrollControllerTest.java`

- [ ] **Step 1: 写纯数学失败测试**

```java
package com.termux.app;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class KiluxScrollMathTest {

    @Test
    public void delta_is_zero_when_last_bottom_matches_viewport() {
        assertEquals(0, KiluxScrollController.tailDelta(800, 800, 0));
    }

    @Test
    public void delta_accounts_for_bottom_padding() {
        assertEquals(280, KiluxScrollController.tailDelta(1000, 800, 80));
    }

    @Test
    public void already_below_viewport_returns_negative() {
        assertEquals(-40, KiluxScrollController.tailDelta(700, 800, 60));
    }
}
```

- [ ] **Step 2: 运行确认失败**

Expected: 编译失败。

- [ ] **Step 3: 实现控制器**

```java
package com.termux.app;

import android.view.View;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/**
 * 跟随状态机 + 尾部滚动 + 内容身份锚点。
 *
 * <p>约定：following=true 时贴底；false 时内容增长不得移动视口。
 * 只有 onUserTouch() 退出跟随；程序化滚动不改变意图。
 */
final class KiluxScrollController {

    static final class Anchor {
        final ChatItem item;
        final int offset;

        Anchor(ChatItem item, int offset) {
            this.item = item;
            this.offset = offset;
        }
    }

    private final RecyclerView list;
    private final KiluxChatAdapter adapter;
    private boolean following = true;

    KiluxScrollController(RecyclerView list, KiluxChatAdapter adapter) {
        this.list = list;
        this.adapter = adapter;
    }

    boolean isFollowing() {
        return following;
    }

    void follow() {
        following = true;
        scrollToTail();
    }

    void onUserTouch() {
        following = false;
    }

    /** 手指离开后，如果已经回到底部，恢复跟随（DSH 的 reading intent 回正）。 */
    void onScrollIdle() {
        if (following) return;
        LinearLayoutManager manager = manager();
        if (manager == null || adapter.size() == 0) return;
        int last = manager.findLastVisibleItemPosition();
        View view = manager.findViewByPosition(last);
        if (last == adapter.size() - 1 && view != null
            && view.getBottom() <= list.getHeight() - list.getPaddingBottom() + 2) {
            following = true;
        }
    }

    Anchor record() {
        LinearLayoutManager manager = manager();
        if (manager == null) return null;
        int first = manager.findFirstVisibleItemPosition();
        if (first == RecyclerView.NO_POSITION) return null;
        View view = manager.findViewByPosition(first);
        ChatItem item = adapter.itemAt(first);
        if (view == null || item == null) return null;
        return new Anchor(item, view.getTop() - list.getPaddingTop());
    }

    void restore(Anchor anchor) {
        if (following) {
            scrollToTail();
            return;
        }
        if (anchor == null) return;
        afterNextLayout(() -> {
            if (following) {
                scrollToTail();
                return;
            }
            LinearLayoutManager manager = manager();
            int position = adapter.visibleIndexOf(anchor.item);
            if (manager != null && position >= 0) {
                manager.scrollToPositionWithOffset(position, anchor.offset);
            }
        });
    }

    void scrollToTail() {
        if (adapter.size() == 0) return;
        afterNextLayout(() -> {
            LinearLayoutManager manager = manager();
            if (manager == null) return;
            int last = adapter.size() - 1;
            View view = manager.findViewByPosition(last);
            if (view == null) {
                manager.scrollToPositionWithOffset(last, list.getHeight());
                return;
            }
            int delta = tailDelta(view.getBottom(), list.getHeight(), list.getPaddingBottom());
            if (delta > 0) list.scrollBy(0, delta);
        });
    }

    static int tailDelta(int lastBottom, int viewportHeight, int paddingBottom) {
        return lastBottom - (viewportHeight - paddingBottom);
    }

    private LinearLayoutManager manager() {
        RecyclerView.LayoutManager manager = list.getLayoutManager();
        return manager instanceof LinearLayoutManager ? (LinearLayoutManager) manager : null;
    }

    /** 等下一次布局完成再执行；action 幂等，布局回调和 32ms 兜底都调用一次。 */
    private void afterNextLayout(Runnable action) {
        final boolean[] done = {false};
        Runnable once = () -> {
            if (done[0]) return;
            done[0] = true;
            action.run();
        };
        list.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View view, int left, int top, int right, int bottom,
                                       int oldLeft, int oldTop, int oldRight, int oldBottom) {
                list.removeOnLayoutChangeListener(this);
                once.run();
            }
        });
        list.requestLayout();
        list.postDelayed(once, 32);
    }
}
```

- [ ] **Step 4: 跑数学测试**

```bash
./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx1g :app:testDebugUnitTest --offline \
  --tests "com.termux.app.KiluxScrollMathTest"
```

Expected: 3 PASS。

- [ ] **Step 5: 写 Robolectric 集成测试**

```java
package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.termux.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class KiluxScrollControllerTest {

    private static final class RowsAdapter extends RecyclerView.Adapter<RowsAdapter.Holder> {
        final int count;
        RowsAdapter(int count) { this.count = count; }
        static final class Holder extends RecyclerView.ViewHolder {
            Holder(View itemView) { super(itemView); }
        }
        @Override public Holder onCreateViewHolder(ViewGroup parent, int viewType) {
            TextView view = new TextView(parent.getContext());
            view.setLayoutParams(new RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 100));
            return new Holder(view);
        }
        @Override public void onBindViewHolder(Holder holder, int position) {
            ((TextView) holder.itemView).setText("row " + position);
        }
        @Override public int getItemCount() { return count; }
    }

    @Test
    public void tail_delta_moves_last_row_bottom_to_viewport_bottom() {
        ContextThemeWrapper context = new ContextThemeWrapper(
            RuntimeEnvironment.getApplication(), R.style.Theme_TermuxApp_DayNight_NoActionBar);
        RecyclerView list = new RecyclerView(context);
        list.setLayoutManager(new LinearLayoutManager(context));
        list.setAdapter(new RowsAdapter(8));
        list.setPadding(0, 0, 0, 40);
        list.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
        list.layout(0, 0, 1080, 800);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        LinearLayoutManager manager = (LinearLayoutManager) list.getLayoutManager();
        View last = manager.findViewByPosition(7);
        assertNotNull(last);
        int delta = KiluxScrollController.tailDelta(last.getBottom(), 800, 40);
        list.scrollBy(0, delta);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(760, last.getBottom(), 2);
        assertTrue(last.getBottom() <= 800 - 40 + 2);
    }
}
```

- [ ] **Step 6: 跑集成测试**

```bash
./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx1g :app:testDebugUnitTest --offline \
  --tests "com.termux.app.KiluxScrollControllerTest"
```

Expected: PASS（若 Robolectric 布局高度与预期不同，把断言改为 `Math.min` 语义或改为纯数学断言；集成测试只验证 `tailDelta` 与 `scrollBy` 组合）。

- [ ] **Step 7: 提交**

```bash
git add apps/android/app/src/main/java/com/termux/app/KiluxScrollController.java \
        apps/android/app/src/test/java/com/termux/app/KiluxScrollMathTest.java \
        apps/android/app/src/test/java/com/termux/app/KiluxScrollControllerTest.java
git -c user.name=Kiluahh -c user.email=ink.reaf@outlook.com \
    commit -m "feat(stream): 滚动跟随控制器与内容身份锚点"
```

---

### Task 8: Activity 接入控制器并重写 finishTurn

**Files:**
- Modify: `apps/android/app/src/main/java/com/termux/app/KiluxAgentActivity.java`
- Test: `apps/android/app/src/test/java/com/termux/app/KiluxStopTest.java`（回归）

- [ ] **Step 1: 替换字段与初始化**

删除 `private final Runnable tailScroll = ...`、`scrollAnchor()`、`restoreScrollAnchor()`。新增：

```java
private KiluxScrollController scroll;

// onCreate 里 setAdapter 之后
scroll = new KiluxScrollController(transcript, adapter);
```

全局替换 `followTail`（`grep -n followTail` 应只剩 0 处）：

| 原位置 | 改成 |
|---|---|
| `followTail = true`（startTurn / scrollToEnd / restoreSessionScroll） | `scroll.follow()` |
| `followTail = false`（触摸、拖拽） | `scroll.onUserTouch()` |
| `if (replayingSession \|\| !followTail) return;` | `if (replayingSession) return;` |
| `followTail ? -1 : first`（scrollMemory） | `scroll.isFollowing() ? -1 : first` |
| `followTail = last >= adapter.size() - 1`（onScrollStateChanged） | 删除；交给 `scroll.onScrollIdle()` |
| `scrollSnapshot()` 里的 `follow=` | `scroll.isFollowing()` |

初始化顺序：`scroll` 必须在 `transcript.setAdapter(adapter)` 之后、任何 `scrollToEnd()` 调用之前创建。

- [ ] **Step 2: 重写 scrollToEnd / 触摸 / 滚动状态**

```java
private void scrollToEnd(boolean force) {
    if (replayingSession) return;
    if (force || scroll.isFollowing()) scroll.follow();
}

private void scrollToEnd() {
    scrollToEnd(false);
}
```

`transcript.setOnTouchListener` 的 `ACTION_DOWN` 分支改为：

```java
if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
    scroll.onUserTouch();
}
```

`onScrollStateChanged`：

```java
if (state == RecyclerView.SCROLL_STATE_DRAGGING) {
    scroll.onUserTouch();
} else if (state == RecyclerView.SCROLL_STATE_IDLE) {
    scroll.onScrollIdle();
}
```

`onScrolled`：不再据此改跟随意图（按钮可见性在 Task 9 接线）。

- [ ] **Step 3: 重写 finishTurn**

```java
private void finishTurn(ChatItem endedTurn) {
    KiluxScrollController.Anchor anchor = scroll.record();
    KiluxScrollTrace.log("finishTurn:begin", scrollSnapshot());
    stopRunningRow();
    boolean replay = replayingSession;
    runningSessions.remove(session);
    turnRunning = false;
    java.util.ArrayDeque<String> queued = queuedBySession.get(session);
    if (queued != null && !queued.isEmpty()) {
        String next = queued.poll();
        if (next != null) submitText(next);
    }
    if (endedTurn != null) {
        boolean verbose = "verbose".equals(KiluxPrefs.get(this, KiluxPrefs.TRANSCRIPT, "detailed"));
        if (!verbose && !"next-input".equals(KiluxPrefs.get(this, KiluxPrefs.COLLAPSE, "completion"))) {
            adapter.setTurnExpanded(endedTurn, false);
        } else {
            adapter.notifyItemChanged(endedTurn);
        }
    }
    KiluxScrollTrace.log("finishTurn:collapsed", scrollSnapshot());
    scroll.restore(anchor);
    transcript.postDelayed(
        () -> KiluxScrollTrace.log("finishTurn:restored", scrollSnapshot()), 32);
    stopRequested = false;
    eventTime = 0;
    updateStopButton();
    hideApproval();
    if (!replay) {
        client.markRead(session);
        refreshPermission();
        refreshStats();
        refreshSessions();
    }
}
```

- [ ] **Step 4: 内边距变化后补一次贴底**

`bottomStack` 的 `addOnLayoutChangeListener` 里，`setPadding` 之后追加：

```java
if (scroll != null && scroll.isFollowing()) scroll.scrollToTail();
```

- [ ] **Step 5: 回归测试**

```bash
./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx1g :app:testDebugUnitTest --offline
```

Expected: 全量通过（重点看 `KiluxStopTest`、`KiluxChatAdapterBatchTest`、`KiluxChatAdapterHistoryTest`）。

- [ ] **Step 6: 模拟器验证四个场景**

按 Task 2 的环境，逐个走：

1. 贴底看完一轮 → 结束时仍在底部，过程头没有被挤走。
2. 流式中上划 3 屏 → 文字继续增长，视口不动；结束时仍在原阅读位置。
3. 流式中停在过程头附近 → 结束时过程头原位出现“已完成”，上方内容不动。
4. 回到底部 → 恢复跟随；再上划 → 再次退出。

抓 `adb -s emulator-5554 logcat -d -s KiluxScroll` 对照 `finishTurn:begin/collapsed/restored` 三行。

- [ ] **Step 7: 提交**

```bash
git add apps/android/app/src/main/java/com/termux/app/KiluxAgentActivity.java
git -c user.name=Kiluahh -c user.email=ink.reaf@outlook.com \
    commit -m "refactor(stream): 轮次结束用身份锚点恢复，接入滚动控制器"
```

---

### Task 9: “回到底部”按钮（可选，默认做）

**Files:**
- Modify: `apps/android/app/src/main/res/layout/activity_kilux_agent.xml`
- Modify: `apps/android/app/src/main/java/com/termux/app/KiluxAgentActivity.java`
- Test: `apps/android/app/src/test/java/com/termux/app/KiluxAgentLayoutTest.java`

- [ ] **Step 1: 布局加按钮**

在 `kilux_transcript` 之后、`kilux_empty` 之前插入：

```xml
<ImageButton
    android:id="@+id/kilux_jump_bottom"
    android:layout_width="36dp"
    android:layout_height="36dp"
    android:layout_gravity="bottom|end"
    android:layout_marginEnd="16dp"
    android:layout_marginBottom="12dp"
    android:background="@drawable/bg_chip"
    android:contentDescription="回到底部"
    android:src="@drawable/ic_dsh_chevron_down_outline"
    android:visibility="gone" />
```

- [ ] **Step 2: 写布局测试**

在 `KiluxAgentLayoutTest` 增加：

```java
@Test
public void jump_to_bottom_button_exists() {
    View root = LayoutInflater.from(new ContextThemeWrapper(
        RuntimeEnvironment.getApplication(), R.style.Theme_TermuxApp_DayNight_NoActionBar))
        .inflate(R.layout.activity_kilux_agent, null);
    assertNotNull(root.findViewById(R.id.kilux_jump_bottom));
}
```

- [ ] **Step 3: Activity 接线**

```java
private void updateJumpBottom() {
    View button = findViewById(R.id.kilux_jump_bottom);
    if (button == null) return;
    boolean show = !scroll.isFollowing() && adapter.size() > 0 && !replayingSession;
    button.setVisibility(show ? View.VISIBLE : View.GONE);
}

// onCreate
View jump = findViewById(R.id.kilux_jump_bottom);
if (jump != null) jump.setOnClickListener(view -> {
    scroll.follow();
    updateJumpBottom();
});
```

再把 Task 8 的四个位置补上 `updateJumpBottom()`：`ACTION_DOWN`、`onScrollStateChanged` 两个分支、`onScrolled`、`finishTurn` 末尾。

- [ ] **Step 4: 跑布局测试与全量**

```bash
./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx1g :app:testDebugUnitTest --offline
```

Expected: 全量通过。

- [ ] **Step 5: 提交**

```bash
git add apps/android/app/src/main/res/layout/activity_kilux_agent.xml \
        apps/android/app/src/main/java/com/termux/app/KiluxAgentActivity.java \
        apps/android/app/src/test/java/com/termux/app/KiluxAgentLayoutTest.java
git -c user.name=Kiluahh -c user.email=ink.reaf@outlook.com \
    commit -m "feat(stream): 阅读中提供回到底部入口"
```

---

### Task 10: 长文 mock、端到端验证、构建与文档

**Files:**
- Modify: `tools/demo/mock_deepseek.py`
- Modify: `docs/architecture/streaming.md`
- Modify: `docs/agent/native-ui-parity.md`
- Modify: `changelogs/2026.11.29.2.md`
- Output: debug APK

- [ ] **Step 1: mock 支持长文流式**

在 `mock_deepseek.py` 的请求处理里，当用户文本包含 `长文` 时，返回约 120 行 Markdown（标题、列表、表格、代码块、粗体、链接），按 16–40 字符一段、`time.sleep(0.03)` 逐段写入 SSE。保留现有默认短回复分支。

- [ ] **Step 2: 手工跑四场景 + 记录**

```bash
python3 tools/demo/mock_deepseek.py 8787
adb -s emulator-5554 logcat -c
# App 内发送：长文测试
# 场景 1：不动，看完
# 场景 2：中段上划 3 屏，等结束
# 场景 3：停在过程头，等结束
# 场景 4：点回到底部，再上划
adb -s emulator-5554 logcat -d -s KiluxScroll > /tmp/kilux-scroll-final.log
```

Expected: 场景 2/3 的 `finishTurn:begin` 与 `finishTurn:restored` 的 `first@top` 相同（±2px）；场景 1/4 的 `last@bottom` 等于 `viewport - padBottom`。

- [ ] **Step 3: 全量测试**

```bash
cd apps/android
./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx1g :app:testDebugUnitTest --offline
```

Expected: 0 failures，测试数 ≥ 193。

- [ ] **Step 4: 构建 debug APK**

```bash
cd /home/kilua/Programming/agent-termux/super-termux
KILUX_NO_VERSION_BUMP=1 ./scripts/build-android.sh assembleDebug --no-daemon -Dorg.gradle.jvmargs=-Xmx2g
sha256sum apps/android/app/build/outputs/apk/debug/termux-app_apt-android-7-debug_universal.apk
```

Expected: `BUILD SUCCESSFUL`；输出 APK 路径与 sha256。

- [ ] **Step 5: 更新文档**

- `docs/architecture/streaming.md`：新增“分层与不变量”“尾部修复规则”“结构变更通知”“滚动跟随模型”四节，删掉已解决的 known gaps。
- `docs/agent/native-ui-parity.md`：补充未闭合标记处理、回到底部按钮的 DSH 对照。
- `changelogs/2026.11.29.2.md`：追加“轮次结束不再跳顶；流式正文不再闪现未闭合标记；结构更新改为增量通知；新增回到底部入口”。

- [ ] **Step 6: 提交并汇报**

```bash
git add tools/demo/mock_deepseek.py docs/architecture/streaming.md \
        docs/agent/native-ui-parity.md changelogs/2026.11.29.2.md
git -c user.name=Kiluahh -c user.email=ink.reaf@outlook.com \
    commit -m "docs(stream): 流式重构说明与验证记录"
git log --oneline -6
```

最终汇报：APK 路径、sha256、测试数、四场景结果、未复现/待真机确认项。

---

### Task 11（可选，测量后再决定）: 增量解析

**前置条件：** Task 10 完成后，在 50KB 回复上测 `KiluxMarkdown.blocks()` 耗时（JVM 循环 100 次取 p95）。仅当 p95 > 4ms 才执行。

**Files:**
- Modify: `apps/android/app/src/main/java/com/termux/app/KiluxMarkdown.java`
- Test: `KiluxMarkdownIncrementalTest.java`

- [ ] **Step 1: 写等价性测试**：对同一文档的每个前缀，`new Parser().append(prefix).blocks()` 与 `KiluxMarkdown.blocks(prefix)` 的块内容逐项相等。
- [ ] **Step 2: 实现稳定前缀缓存**：以最后一个围栏外空行为界，缓存之前的块；只重解析后缀。
- [ ] **Step 3: 跑测试 + 对比耗时**；无收益则回滚，保留测量记录。

---

## 验收清单

- [ ] 181 + 新增测试全绿。
- [ ] `grep -n "notifyDataSetChanged" KiluxChatAdapter.java` 为 0（`replace`/`endBatch` 用 range 通知）。
- [ ] 四场景日志满足 I5/I6/I7。
- [ ] 流式中无 `**`/`` ` ``/`~~`/`[label` 原始标记。
- [ ] debug APK 构建成功并记录 sha256。
- [ ] 文档与 changelog 已更新。
