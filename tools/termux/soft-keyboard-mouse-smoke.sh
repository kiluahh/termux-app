#!/usr/bin/env bash
# Regression test for the soft keyboard in mouse-tracking programs.
#
# Programs such as Claude Code enable xterm mouse tracking (?1000/?1002/?1003/?1006) for their
# whole session, and Termux delivers every finger tap to them as a mouse click. Dismissing the
# soft keyboard with back used to leave no way to type again: later taps only clicked. This
# script reproduces that state (a shell with mouse tracking enabled), dismisses the keyboard,
# taps the terminal and requires the keyboard to come back.
#
# Requires a debug APK installed on an emulator (run-as is used to push the helper script).
set -euo pipefail

SERIAL="${ANDROID_SERIAL:-emulator-5554}"
case "$SERIAL" in
  emulator-*) ;;
  *) echo "refusing to touch non-emulator device $SERIAL"; exit 1 ;;
esac
ADB="adb -s $SERIAL"
PKG=com.termux

say() { printf '\n== %s\n' "$*"; }

say "push mouse tracking helper"
HELPER=$(mktemp)
trap 'rm -f "$HELPER"' EXIT
cat > "$HELPER" <<'HELPER_EOF'
printf '\033[?1000h\033[?1002h\033[?1003h\033[?1006h'
printf 'MOUSE-TRACKING-ON\n'
HELPER_EOF
B64=$(base64 -w0 "$HELPER")
$ADB shell "run-as $PKG sh -c 'echo $B64 | base64 -d > files/home/mouse-tracking.sh'"

say "start Termux"
$ADB shell am force-stop $PKG
$ADB shell am start -n "$PKG/com.termux.app.TermuxActivity" >/dev/null
sleep 5

SIZE=$($ADB shell wm size | tr -d '\r' | awk '{print $3}')
W=${SIZE%x*}
H=${SIZE#*x}
X=$((W / 2))
Y=$((H * 45 / 100))

say "enable mouse tracking in the terminal"
$ADB shell input tap "$X" "$Y"
sleep 1
$ADB shell input text "sh%s~/mouse-tracking.sh"
$ADB shell input keyevent 66
sleep 1

say "dismiss keyboard with back"
$ADB shell input keyevent 4
sleep 1
if $ADB shell dumpsys input_method | grep -q 'mInputShown=true'; then
  echo "FAIL: the keyboard is still shown after pressing back"
  exit 1
fi

say "tap the terminal"
$ADB shell input tap "$X" "$Y"
sleep 1.5
if ! $ADB shell dumpsys input_method | grep -q 'mInputShown=true'; then
  echo "FAIL: tapping did not reopen the soft keyboard while mouse tracking is active"
  exit 1
fi

echo "PASS: tap reopened the soft keyboard with mouse tracking active"
