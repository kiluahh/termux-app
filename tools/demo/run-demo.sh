#!/usr/bin/env bash
# End-to-end demo without an API key: kilux-agent talks to a mock DeepSeek endpoint,
# calls the bash tool, and answers from the tool result.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
BIN="${KILUX_BIN:-$ROOT/crates/kilux-agent/target/debug/kilux-agent}"
PORT="${MOCK_PORT:-8787}"
WORK="$(mktemp -d)"

[ -x "$BIN" ] || { echo "build first: (cd $ROOT/crates/kilux-agent && cargo build)"; exit 1; }

mkdir -p "$WORK/demo-workspace"
printf 'hello from kilux\n' > "$WORK/demo-workspace/readme.txt"
printf 'print("hi")\n' > "$WORK/demo-workspace/hello.py"

python3 "$HERE/mock_deepseek.py" "$PORT" &
MOCK_PID=$!
trap 'kill $MOCK_PID 2>/dev/null || true' EXIT
sleep 0.6

echo "== kilux-agent run (mock provider) =="
HOME="$WORK" \
KILUX_BASE_URL="http://127.0.0.1:$PORT/v1" \
KILUX_WORKSPACE="$WORK/demo-workspace" \
DEEPSEEK_API_KEY="mock-key" \
"$BIN" run "看看当前目录里有什么" --yes

echo
echo "== session file =="
find "$WORK/.kilux/sessions" -name '*.jsonl' -exec sh -c 'echo "$1"; head -c 600 "$1"; echo' _ {} \;
echo
echo "workspace: $WORK/demo-workspace"
