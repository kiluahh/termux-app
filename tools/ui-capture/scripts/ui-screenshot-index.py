#!/usr/bin/env python3
"""Build an HTML index of the best-case screenshot per copied UI file."""
from __future__ import annotations

import glob
import html
import os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SHOTS = os.path.join(ROOT, "web", "ref", "gallery", "full")
OUT = os.path.join(ROOT, "web", "ref", "gallery", "index.html")

HEAD = """<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8"><title>DSH UI 截图目录</title>
<style>
body{font:14px/1.5 system-ui,sans-serif;margin:0;padding:24px;background:#fff;color:#0f1115}
h1{font-size:18px;margin:0 0 4px}
p.meta{color:#61666b;margin:0 0 24px}
.grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(260px,1fr));gap:20px}
figure{margin:0;border:0.5px solid rgba(0,0,0,.12);border-radius:12px;overflow:hidden}
figure img{display:block;width:100%;height:220px;object-fit:cover;object-position:top;background:#f9fafb}
figcaption{padding:8px 10px;font-size:12px;color:#61666b;word-break:break-all}
</style></head><body>
<h1>DSH UI 截图目录</h1>
<p class="meta">每个拷贝进来的 spec 文件一张：跑该文件里挂载节点最多的那个用例。</p>
<div class="grid">
"""

TAIL = """</div></body></html>
"""


def main() -> None:
    shots = sorted(glob.glob(os.path.join(SHOTS, "*.png")))
    parts = [HEAD]
    for path in shots:
        name = os.path.basename(path)[:-4]
        label = name.replace("_", " ", 1).replace("_", " · ", 1) if "_" in name else name
        parts.append(
            f'<figure><a href="full/{html.escape(os.path.basename(path))}">'
            f'<img src="full/{html.escape(os.path.basename(path))}" loading="lazy" alt="{html.escape(label)}"></a>'
            f"<figcaption>{html.escape(label)}</figcaption></figure>\n",
        )
    parts.append(TAIL)
    with open(OUT, "w", encoding="utf-8") as handle:
        handle.write("".join(parts))
    print(f"{len(shots)} screenshots -> {OUT}")


if __name__ == "__main__":
    main()
