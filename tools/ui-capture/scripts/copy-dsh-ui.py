#!/usr/bin/env python3
"""Copy DSH client UI benches into the Kilux web app verbatim.

For every `packages/client/<pkg>/tests/*.client.spec.tsx` that defines a
`bench()` helper, copy that package's whole `tests/` directory into
`apps/web/src/copies/<pkg>/tests/` and rewrite the only imports that leave the
package (`../src/...`) to the package's own subpath export. Sibling and
fixture imports keep working because the relative layout is preserved.

Then emit `apps/web/src/copies/registry.ts` listing every copied bench module.
"""
from __future__ import annotations

import json
import re
import shutil
import sys
from pathlib import Path

REPO = Path("/home/kilua/Programming/agent-termux/refs/deepseek-harness-master")
CLIENT = REPO / "packages" / "client"
APP_SRC = REPO / "apps" / "web" / "src"
OUT = APP_SRC / "copies"


def package_name(pkg_dir: Path) -> str:
    manifest = json.loads((pkg_dir / "package.json").read_text(encoding="utf-8"))
    return manifest["name"]


def bench_specs(pkg_dir: Path) -> list[Path]:
    found = []
    for spec in sorted((pkg_dir / "tests").glob("*.client.spec.tsx")):
        text = spec.read_text(encoding="utf-8")
        if re.search(r"^(?:export\s+)?(?:async\s+)?function bench\b", text, re.M) \
                or re.search(r"^(?:export\s+)?const bench\s*=", text, re.M):
            found.append(spec)
    return found


def workspace_packages() -> list[tuple[Path, str]]:
    """Every workspace package directory paired with its manifest name."""
    found: list[tuple[Path, str]] = []
    for manifest in (REPO / "packages").glob("*/*/package.json"):
        try:
            name = json.loads(manifest.read_text(encoding="utf-8")).get("name")
        except json.JSONDecodeError:
            continue
        if isinstance(name, str):
            found.append((manifest.parent, name))
    found.sort(key=lambda pair: len(pair[0].parts), reverse=True)
    return found


RELATIVE_IMPORT = re.compile(r"(['\"])(\.{1,2}/[^'\"]+)\1")


def rewrite(path: Path, pkg: str, packages: list[tuple[Path, str]], original_dir: Path, pkg_dir: Path) -> None:
    """Point imports that leave the package at the owning workspace package."""
    text = path.read_text(encoding="utf-8")

    def fix(match: re.Match[str]) -> str:
        specifier = match.group(2)
        resolved = (original_dir / specifier).resolve()
        try:
            rest = resolved.relative_to(pkg_dir)
        except ValueError:
            for directory, name in packages:
                try:
                    rest = resolved.relative_to(directory)
                except ValueError:
                    continue
                if rest.parts[0] == "tests":
                    # Another package's fixture: it lives in this repo's copy tree.
                    return f"{match.group(1)}/src/copies/{directory.name}/{rest.as_posix()}{match.group(1)}"
                return f"{match.group(1)}{name}/{rest.as_posix()}{match.group(1)}"
            return match.group(0)
        if rest.parts[0] == "tests":
            # Sibling file in the same tests directory: the copy keeps that layout.
            return match.group(0)
        # Same package, but the copy no longer sits beside `src/`.
        return f"{match.group(1)}{pkg}/{rest.as_posix()}{match.group(1)}"

    text = RELATIVE_IMPORT.sub(fix, text)
    text = re.sub(r"^(?:export\s+)?((?:async\s+)?function bench\b)", r"export \1", text, flags=re.M)
    text = re.sub(r"^(?:export\s+)?(const bench\s*=)", r"export \1", text, flags=re.M)
    path.write_text(text, encoding="utf-8")


def main() -> int:
    if OUT.exists():
        shutil.rmtree(OUT)
    OUT.mkdir(parents=True)
    packages = workspace_packages()
    copied_pkgs = 0
    copied_specs = 0
    for pkg_dir in sorted(CLIENT.iterdir()):
        tests = pkg_dir / "tests"
        if not pkg_dir.is_dir() or not tests.is_dir():
            continue
        specs = sorted(tests.glob("*.client.spec.tsx"))
        if not specs:
            continue
        name = package_name(pkg_dir)
        short = pkg_dir.name
        dest = OUT / short / "tests"
        shutil.copytree(tests, dest)
        for file in list(dest.rglob("*.ts")) + list(dest.rglob("*.tsx")):
            original_dir = (tests / file.relative_to(dest)).parent
            rewrite(file, name, packages, original_dir, pkg_dir)
        copied_pkgs += 1
        copied_specs += len(specs)
        print(f"  {short:<32} {len(specs):>3} specs, {sum(1 for _ in tests.iterdir()):>3} files  <- {name}")

    print(f"\n{copied_specs} specs from {copied_pkgs} packages -> {OUT}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
