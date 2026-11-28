"""Mock DeepSeek chat-completions endpoint for the kilux-agent demo.

Behaviour is driven by the last user message so every agent flow can be
reached without a network key:

    "命令"      → calls `bash` with a harmless command, then answers
    "写文件"    → calls `write`, then `read`, then answers
    "压缩"      → answers with a long body, so context pressure builds up
    "摘要"      → the request IS a compaction call (its last message is the
                  compaction directive) and gets a checkpoint summary back

Every response streams several text deltas, and reports `usage` with
`prompt_tokens` proportional to the request size, so kilux-agent's compaction
threshold can be exercised with a small `KILUX_CONTEXT_WINDOW`.

Run: python3 mock_deepseek.py [port] [host]
"""

MD_SAMPLE = r"""## 一、文字的花样

**粗体**、*斜体*、**粗斜体**、~~删除线~~、行内代码 `x = 1`、链接 [DeepSeek](https://deepseek.com)。

转义演示：\*这不是斜体\*，这不是下划线。

## 二、列表的三种姿势

1. 有序列表第一项
2. 第二项，里面藏着无序子列表：
  - 子项 A
  - 子项 B，再套一层：
    - 孙项 i
3. 第三项，带一段引用：

> 列表里也能引用，而且引用还能嵌套。

- [x] 已完成的任务
- [ ] 待办的任务
- [ ] 带 ~~删除线~~ 的待办

## 三、表格与对齐

| 左对齐 | 居中对齐 | 右对齐 |
| :--- | :---: | ---: |
| 苹果 | 红 | 3.50 |
| 香蕉 | 黄 | 12.00 |

## 四、代码与引用

```python
def greet(name: str) -> str:
    return f"Hello, {name}!"
```

```diff
- 旧版本：只用纯文本
+ 新版本：格式多到眼花
```

> 一级引用
>
> > 二级引用
> >
> > > 三级引用，深不见底

---

1. 这是第一个脚注。
"""

import datetime
import json
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

# The compaction backend sends this directive as the final user message.
COMPACTION_MARK = "compaction engine"
SUMMARY_MARK = "<compacted-summary>"

SUMMARY = """## Primary Request and Intent
- Verify the agent loop end to end on the device.

## Key Technical Concepts
- Rust agent kernel (kilux-agent), SSE transport, DSH chat surface.

## Files and Code
- `crates/kilux-agent/src/agent.rs`: turn loop.

## Errors and Fixes
- (none)

## Pending Jobs
- (none)

## Current Work
- Compaction was exercised by a scripted provider.

## Next Step
- Continue the original task from the messages after this checkpoint.

## Critical Context
- This summary was produced by the mock provider, not by a real model."""


def frame(payload: dict) -> bytes:
    return ("data: " + json.dumps(payload) + "\n\n").encode()


def text_deltas(text: str, size: int = 12) -> list[bytes]:
    """Split text into small deltas so streaming is observable."""
    frames = [frame({"choices": [{"delta": {"role": "assistant"}}]})]
    for start in range(0, len(text), size):
        frames.append(frame({"choices": [{"delta": {"content": text[start:start + size]}}]}))
        time.sleep(0.01)
    return frames


def tool_call(index: int, name: str, arguments: str) -> bytes:
    return frame({"choices": [{"delta": {"tool_calls": [{
        "index": index,
        "id": f"call_{index}_{name}",
        "type": "function",
        "function": {"name": name, "arguments": json.dumps(arguments)},
    }]}}]})


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):  # keep the demo output readable
        sys.stderr.write("[mock] " + (fmt % args) + "\n")

    def do_GET(self):
        """Model listing for the settings screen's 「获取可用模型」 probe."""
        if self.path.split("?")[0] not in ("/v1/models", "/models"):
            self.send_error(404)
            return
        payload = json.dumps({
            "object": "list",
            "data": [
                {"id": "deepseek-flash", "object": "model", "owned_by": "deepseek",
                 "name": "DeepSeek-V4.1-Flash"},
                {"id": "deepseek-v4-pro", "object": "model", "owned_by": "deepseek",
                 "name": "DeepSeek-V4-Pro"},
            ],
        }).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

    def do_POST(self):
        length = int(self.headers.get("content-length", "0"))
        body = json.loads(self.rfile.read(length) or b"{}")
        path = self.path.split("?")[0]

        # OpenAI Responses and Gemini streaming endpoints: enough of the wire
        # shape to exercise kilux-agent's adapters end to end.
        if path == "/v1/responses":
            self.send_response(200)
            self.send_header("Content-Type", "text/event-stream")
            self.send_header("Cache-Control", "no-cache")
            self.send_header("Connection", "close")
            self.end_headers()
            self.close_connection = True
            for data in (
                {"type": "response.output_text.delta", "delta": "responses ok"},
                {"type": "response.completed",
                 "response": {"usage": {"input_tokens": 7, "output_tokens": 2}}},
            ):
                self.wfile.write(("data: " + json.dumps(data) + "\n\n").encode())
            self.wfile.write(b"data: [DONE]\n\n")
            return
        if ":streamGenerateContent" in path:
            self.send_response(200)
            self.send_header("Content-Type", "text/event-stream")
            self.send_header("Cache-Control", "no-cache")
            self.send_header("Connection", "close")
            self.end_headers()
            self.close_connection = True
            payload = {
                "candidates": [{
                    "content": {"parts": [{"text": "gemini ok"}]},
                    "finishReason": "STOP",
                }],
                "usageMetadata": {"promptTokenCount": 9, "candidatesTokenCount": 2},
            }
            self.wfile.write(("data: " + json.dumps(payload) + "\n\n").encode())
            self.wfile.write(b"data: [DONE]\n\n")
            return

        messages = body.get("messages", [])

        def text_of(message):
            content = message.get("content") or ""
            if isinstance(content, list):
                content = "".join(part.get("text", "") for part in content)
            return content

        # 技能目录是追加在末尾的一条 system-reminder user 消息，找「真正的用户输入」
        # 时要跳过它，否则所有按关键词触发的分支都会失灵。
        last_user = ""
        has_catalog = False
        for message in reversed(messages):
            text = text_of(message)
            if "<available_skills>" in text:
                has_catalog = True
            if message.get("role") == "user" and not text.startswith("<system-reminder>"):
                last_user = text
                break
        has_tool_result = any(m.get("role") == "tool" for m in messages)
        tool_rounds = sum(1 for m in messages if m.get("role") == "tool")

        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.send_header("Cache-Control", "no-cache")
        self.send_header("Connection", "close")
        self.end_headers()

        if ("技能" in last_user or "skill" in last_user.lower()) and tool_rounds == 0:
            frames = [
                frame({"choices": [{"delta": {"role": "assistant"}}]}),
                tool_call(0, "skill", {"name": "brainstorming"}),
                frame({"choices": [{"delta": {}, "finish_reason": "tool_calls"}]}),
            ]
        elif ("技能" in last_user or "skill" in last_user.lower()) and tool_rounds >= 1:
            last_tool = next((m for m in reversed(messages) if m.get("role") == "tool"), {})
            loaded = text_of(last_tool)
            headline = next((line for line in loaded.splitlines() if line.strip()), "")
            frames = text_deltas(
                ("技能目录已注入；" if has_catalog else "技能目录缺失；")
                + "加载结果：" + headline[:120])
            frames.append(frame({"choices": [{"delta": {}, "finish_reason": "stop"}]}))
        elif ("schedule" in last_user.lower() or "建任务" in last_user or "自动化任务" in last_user) and tool_rounds == 0:
            tomorrow = (datetime.datetime.now() + datetime.timedelta(days=1)).strftime("%Y-%m-%dT09:00:00")
            frames = [
                frame({"choices": [{"delta": {"role": "assistant"}}]}),
                tool_call(0, "schedule_create", {
                    "title": "Mock 定时任务",
                    "prompt": "汇总今天的提交并写三行摘要",
                    "frequency": "daily",
                    "start": tomorrow,
                }),
                frame({"choices": [{"delta": {}, "finish_reason": "tool_calls"}]}),
            ]
        elif ("schedule" in last_user.lower() or "建任务" in last_user or "自动化任务" in last_user) and tool_rounds >= 1:
            last_tool = next((m for m in reversed(messages) if m.get("role") == "tool"), {})
            frames = text_deltas("建任务结果：" + text_of(last_tool)[:240])
            frames.append(frame({"choices": [{"delta": {}, "finish_reason": "stop"}]}))
        elif COMPACTION_MARK in last_user:
            frames = text_deltas(SUMMARY, 40)
            frames.append(frame({"choices": [{"delta": {}, "finish_reason": "stop"}]}))
        elif "写文件" in last_user and tool_rounds == 0:
            frames = [
                frame({"choices": [{"delta": {"role": "assistant"}}]}),
                tool_call(0, "write", {"path": "demo.txt", "content": "hello from kilux-agent\n"}),
                frame({"choices": [{"delta": {}, "finish_reason": "tool_calls"}]}),
            ]
        elif "写文件" in last_user and tool_rounds == 1:
            frames = [
                frame({"choices": [{"delta": {"role": "assistant"}}]}),
                tool_call(0, "read", {"path": "demo.txt"}),
                frame({"choices": [{"delta": {}, "finish_reason": "tool_calls"}]}),
            ]
        elif "写文件" in last_user and not has_tool_result:
            frames = text_deltas("先写一个文件看看权限是否放行。")
            frames.append(frame({"choices": [{"delta": {}, "finish_reason": "stop"}]}))
        elif not has_tool_result and "网络搜索" in last_user:
            frames = [
                frame({"choices": [{"delta": {"role": "assistant"}}]}),
                tool_call(0, "web_search", {"query": "Rust programming language official site", "max_results": 3}),
                frame({"choices": [{"delta": {}, "finish_reason": "tool_calls"}]}),
            ]
        elif has_tool_result and "网络搜索" in last_user:
            frames = text_deltas("搜索完成，上面的结果是真实网络搜索结果。")
            frames.append(frame({"choices": [{"delta": {}, "finish_reason": "stop"}]}))
        elif not has_tool_result and ("命令" in last_user or "目录" in last_user
                                      or "ls" in last_user.lower() or "pwd" in last_user.lower()):
            frames = [
                frame({"choices": [{"delta": {"role": "assistant"}}]}),
                tool_call(0, "bash", {"command": "pwd && ls -1 | head -5"}),
                frame({"choices": [{"delta": {}, "finish_reason": "tool_calls"}]}),
            ]
        elif "思考" in last_user or "reason" in last_user.lower():
            frames = []
            for piece in ["先看目录结构，", "再确认当前分支，", "最后给出结论。"]:
                frames.append(frame({"choices": [{"delta": {"reasoning_content": piece}}]}))
            frames.extend(text_deltas("我看完了：当前目录就是工作区本身。"))
            frames.append(frame({"choices": [{"delta": {}, "finish_reason": "stop"}]}))
        elif "mdtest" in last_user.lower() or "各种md" in last_user:
            frames = text_deltas("一封把 Markdown 玩坏的信\n\n" + MD_SAMPLE)
            frames.append(frame({"choices": [{"delta": {}, "finish_reason": "stop"}]}))
        elif "表格" in last_user or "table" in last_user.lower():
            frames = text_deltas(
                "设备概况：\n\n"
                "| 项目 | 数值 |\n"
                "| --- | --- |\n"
                "| 电量 | 87% |\n"
                "| 温度 | 31.2 C |\n"
                "| 存储 | 12 GB 可用 |\n\n"
                "以上来自 `termux-api`。")
            frames.append(frame({"choices": [{"delta": {}, "finish_reason": "stop"}]}))
        elif "列表" in last_user or "list" in last_user.lower():
            frames = text_deltas(
                "## 设备体检\n\n"
                "先看 **三件事**：\n\n"
                "1. 电池健康\n"
                "2. 网络连通性\n"
                "3. 磁盘余量\n\n"
                "- 电池：`87%`\n"
                "- 存储：还剩 *12 GB*\n\n"
                "> 这些都来自 termux-api。\n\n"
                "参考：[Termux API](https://termux.dev/docs)\n\n"
                "---\n\n"
                "需要我继续吗？")
            frames.append(frame({"choices": [{"delta": {}, "finish_reason": "stop"}]}))
        elif "代码" in last_user or "code" in last_user.lower():
            frames = text_deltas(
                "给你一个最小的 HTTP 服务：\n\n```python\n"
                "from http.server import BaseHTTPRequestHandler, HTTPServer\n\n"
                "class Handler(BaseHTTPRequestHandler):\n"
                "    def do_GET(self):\n"
                "        self.send_response(200)\n"
                "        self.end_headers()\n"
                "        self.wfile.write(b\"ok\")\n\n"
                "HTTPServer((\"127.0.0.1\", 8000), Handler).serve_forever()\n```\n\n"
                "跑起来后 `curl 127.0.0.1:8000` 就能拿到 `ok`。")
            frames.append(frame({"choices": [{"delta": {}, "finish_reason": "stop"}]}))
        elif "压缩" in last_user:
            body_text = "这是一段用来堆积上下文的长回答。" * 40
            frames = text_deltas(body_text)
            frames.append(frame({"choices": [{"delta": {}, "finish_reason": "stop"}]}))
        else:
            text = "演示完成：我已经在工作区里执行了 `pwd && ls`，上面的工具结果就是真实输出。"
            frames = text_deltas(text)
            frames.append(frame({"choices": [{"delta": {}, "finish_reason": "stop"}]}))

        # Usage is proportional to the prompt so pressure is predictable.
        prompt_tokens = max(1, len(json.dumps(messages)) // 2)
        frames.append(frame({
            "choices": [],
            "usage": {
                "prompt_tokens": prompt_tokens,
                "completion_tokens": 8,
                "total_tokens": prompt_tokens + 8,
            },
        }))

        self.wfile.write(b"".join(frames) + b"data: [DONE]\n\n")
        self.wfile.flush()
        self.close_connection = True


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8787
    host = sys.argv[2] if len(sys.argv) > 2 else "127.0.0.1"
    print(f"mock listening on http://{host}:{port}", flush=True)
    ThreadingHTTPServer((host, port), Handler).serve_forever()
