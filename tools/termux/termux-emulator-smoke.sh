#!/usr/bin/env bash
# Install kilux-agent into the emulator's Termux and run a first smoke test.
# Prerequisites: emulator booted, Termux APK downloaded to .toolchain/apk/termux.apk.
set -euo pipefail

PROJECT="${KILUX_PROJECT:-$(cd "$(dirname "$0")/../.." && pwd)}"
WORKSPACE="${WORKSPACE:-$(cd "$PROJECT/.." && pwd)}"
# 安全闸：默认只允许操作模拟器。真机必须显式 ALLOW_DEVICE=1，且从不卸载/清数据。
SERIAL="${ANDROID_SERIAL:-emulator-5554}"
case "$SERIAL" in
  emulator-*) ;;
  *) [ "${ALLOW_DEVICE:-0}" = "1" ] || { echo "refusing to touch non-emulator device $SERIAL (set ALLOW_DEVICE=1 to override)"; exit 1; } ;;
esac
ADB="adb -s $SERIAL"
APK="${TERMUX_APK:-$WORKSPACE/.toolchain/apk/termux.apk}"
BIN="${KILUX_BIN:-$PROJECT/crates/kilux-agent/target/x86_64-linux-android/release/kilux-agent}"
PKG=com.termux
HOME_DIR=/data/data/com.termux/files/home

say() { printf '\n== %s\n' "$*"; }

[ -f "$APK" ] || { echo "missing Termux APK: $APK"; exit 1; }
[ -f "$BIN" ] || { echo "missing kilux-agent binary: $BIN"; exit 1; }

say "wait for device"
$ADB wait-for-device
for _ in $(seq 1 120); do
  [ "$($ADB shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && break
  sleep 5
done

say "install Termux"
$ADB install -r "$APK"

say "launch Termux once (installs the bootstrap)"
$ADB shell am start -n "$PKG/com.termux.app.TermuxActivity" >/dev/null
for _ in $(seq 1 90); do
  if $ADB shell "run-as $PKG test -x files/usr/bin/bash" >/dev/null 2>&1; then break; fi
  sleep 5
done
$ADB shell "run-as $PKG test -x files/usr/bin/bash" || { echo "bootstrap did not finish"; exit 1; }

say "push kilux-agent"
$ADB push "$BIN" /data/local/tmp/kilux-agent >/dev/null
$ADB shell "run-as $PKG cp /data/local/tmp/kilux-agent files/kilux-agent"
$ADB shell "run-as $PKG chmod 700 files/kilux-agent"

say "doctor"
$ADB shell "run-as $PKG env HOME=$HOME_DIR KILUX_WORKSPACE=$HOME_DIR/kilux-workspace files/kilux-agent doctor"

say "smoke: mock provider round trip"
# Start the mock on the host, reachable from the emulator as 10.0.2.2
python3 "$PROJECT/tools/demo/mock_deepseek.py" 8787 0.0.0.0 >/tmp/mock.log 2>&1 &
MOCK=$!
trap 'kill $MOCK 2>/dev/null || true' EXIT
sleep 1

$ADB shell "run-as $PKG env HOME=$HOME_DIR \\
  KILUX_WORKSPACE=$HOME_DIR/kilux-workspace \\
  KILUX_BASE_URL=http://10.0.2.2:8787/v1 \\
  DEEPSEEK_API_KEY=mock \\
  files/kilux-agent run --yes '看看当前目录'"

say "done"
