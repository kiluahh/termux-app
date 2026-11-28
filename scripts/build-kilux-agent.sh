#!/usr/bin/env bash
# Cross-compile kilux-agent for Android and copy it into the APK assets.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CRATE="$ROOT/crates/kilux-agent"
TOOLCHAIN="${KILUX_TOOLCHAIN:-$ROOT/../.toolchain}"
export CARGO_HOME="${CARGO_HOME:-$TOOLCHAIN/cargo}"
export RUSTUP_HOME="${RUSTUP_HOME:-$TOOLCHAIN/rustup}"
export PATH="$CARGO_HOME/bin:$PATH"
NDK_BIN="${KILUX_NDK_BIN:-$TOOLCHAIN/ndk/android-ndk-r29/toolchains/llvm/prebuilt/linux-x86_64/bin}"
export CC_x86_64_linux_android="${CC_x86_64_linux_android:-$NDK_BIN/x86_64-linux-android24-clang}"
export CC_aarch64_linux_android="${CC_aarch64_linux_android:-$NDK_BIN/aarch64-linux-android24-clang}"
export AR_x86_64_linux_android="${AR_x86_64_linux_android:-$NDK_BIN/llvm-ar}"
export AR_aarch64_linux_android="${AR_aarch64_linux_android:-$NDK_BIN/llvm-ar}"
TARGETS="${KILUX_TARGETS:-x86_64-linux-android aarch64-linux-android}"
cd "$CRATE"
for target in $TARGETS; do
  case "$target" in
    x86_64-linux-android) abi=x86_64 ;;
    aarch64-linux-android) abi=arm64-v8a ;;
    *) echo "unsupported target: $target" >&2; exit 2 ;;
  esac
  echo "[build-kilux-agent] $target -> $abi"
  cargo build --release --target "$target"
  install -Dm755 "$CRATE/target/$target/release/kilux-agent" \
    "$ROOT/apps/android/app/src/main/assets/kilux/$abi/kilux-agent"
done
