#!/usr/bin/env python3
"""Aggregate the copied-UI case audit into a coverage report."""
from __future__ import annotations

import glob
import json
import os
from collections import defaultdict

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..", ".."))
OUT = os.path.join(ROOT, ".build", "legacy", "agent-demo", "out")
SHOTS = os.path.join(ROOT, "docs", "reference", "kilux-agent-ui", "gallery", "full")
RENDERED = 20  # nodes; below this a case mounted nothing worth calling a screen


def load() -> tuple[list[dict], set[str]]:
    rows: list[dict] = []
    seen: set[str] = set()
    for path in sorted(glob.glob(os.path.join(OUT, "cases-*.jsonl"))):
        for line in open(path, encoding="utf-8"):
            line = line.strip()
            if not line:
                continue
            try:
                row = json.loads(line)
            except json.JSONDecodeError:
                continue
            key = f"{row.get('label')}\u0000{row.get('name')}"
            if key in seen:
                continue
            seen.add(key)
            rows.append(row)
    return rows, seen


def main() -> None:
    rows, _ = load()
    per_file: dict[str, dict[str, int]] = defaultdict(lambda: {"cases": 0, "rendered": 0, "empty": 0, "failed": 0})
    per_pkg: dict[str, dict[str, int]] = defaultdict(lambda: {"files": 0, "cases": 0, "rendered": 0})
    for row in rows:
        label = str(row.get("label", "?"))
        pkg = label.split(" · ")[0]
        nodes = int(row.get("nodes", 0))
        bucket = per_file[label]
        bucket["cases"] += 1
        if nodes > RENDERED:
            bucket["rendered"] += 1
            per_pkg[pkg]["rendered"] += 1
        elif nodes < 0:
            bucket["failed"] += 1
        else:
            bucket["empty"] += 1
        per_pkg[pkg]["cases"] += 1
    for label in per_file:
        per_pkg[label.split(" · ")[0]]["files"] += 1

    shots = sorted(os.path.basename(p) for p in glob.glob(os.path.join(SHOTS, "*.png")))
    total = len(rows)
    rendered = sum(1 for row in rows if int(row.get("nodes", 0)) > RENDERED)
    failed = sum(1 for row in rows if int(row.get("nodes", -1)) < 0)
    substantive = rendered
    small = sum(1 for row in rows if 2 < int(row.get("nodes", 0)) <= RENDERED)
    nothing = total - substantive - small - failed

    lines = [
        "# Kilux Agent 前端 UI 覆盖率（基于 DSH 用例）",
        "",
        f"- 用例总数：**{total}**",
        f"- 挂载出界面（>20 节点）：**{substantive}**（{substantive * 100 // max(total, 1)}%）",
        f"- 挂载了小片段（3–20 节点，图标/徽标/单元格）：**{small}**",
        f"- 什么都没挂（纯状态断言用例）：{nothing}",
        f"- 运行失败：{failed}",
        f"- 合计「挂载了东西」：**{substantive + small}**（{(substantive + small) * 100 // max(total, 1)}%）",
        f"- 截图：**{len(shots)}** 张，在 `docs/reference/kilux-agent-ui/gallery/full/`",
        "",
        "## 按包",
        "",
        "| 包 | 文件 | 用例 | 渲染 | 渲染率 |",
        "|---|---|---|---|---|",
    ]
    for pkg, stats in sorted(per_pkg.items(), key=lambda item: -item[1]["cases"]):
        rate = stats["rendered"] * 100 // max(stats["cases"], 1)
        lines.append(f"| {pkg} | {stats['files']} | {stats['cases']} | {stats['rendered']} | {rate}% |")

    lines += ["", "## 渲染最多的文件", "", "| 文件 | 用例 | 渲染 |", "|---|---|---|"]
    for label, stats in sorted(per_file.items(), key=lambda item: -item[1]["rendered"])[:40]:
        if stats["rendered"] == 0:
            continue
        lines.append(f"| {label} | {stats['cases']} | {stats['rendered']} |")

    empty_only = [label for label, stats in per_file.items() if stats["rendered"] == 0 and stats["failed"] == 0]
    lines += ["", f"## 没有渲染出界面的文件（{len(empty_only)}）", "",
              "这些用例只断言数据结构/状态，不挂载 React 树；其中若有应当出画面的，按清单补。", ""]
    lines += [f"- {label}" for label in sorted(empty_only)]

    failed_rows = [row for row in rows if int(row.get("nodes", -1)) < 0]
    lines += ["", f"## 运行失败（{len(failed_rows)}）", ""]
    seen_fail: set[str] = set()
    for row in failed_rows[:60]:
        key = str(row.get("error"))[:80]
        if key in seen_fail:
            continue
        seen_fail.add(key)
        lines.append(f"- `{row.get('label')}` › {row.get('name')} — `{key}`")

    target = os.path.join(ROOT, "docs", "agent", "ui-coverage.md")
    with open(target, "w", encoding="utf-8") as handle:
        handle.write("\n".join(lines) + "\n")
    print(f"{total} cases, {rendered} rendered, {len(shots)} screenshots -> {target}")


if __name__ == "__main__":
    main()
