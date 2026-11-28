#!/usr/bin/env bash
# Run the Rust and Android unit test suites.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TOOLCHAIN="${KILUX_TOOLCHAIN:-$ROOT/../.toolchain}"
export CARGO_HOME="${CARGO_HOME:-$TOOLCHAIN/cargo}"
export RUSTUP_HOME="${RUSTUP_HOME:-$TOOLCHAIN/rustup}"
export PATH="$CARGO_HOME/bin:$PATH"
echo "[test] rust"
(cd "$ROOT/crates/kilux-agent" && cargo test --offline)
echo "[test] android"
(cd "$ROOT/apps/android" && \
  GRADLE_USER_HOME="${GRADLE_USER_HOME:-$ROOT/.build/gradle-home}" \
  ANDROID_USER_HOME="${ANDROID_USER_HOME:-$ROOT/.build/android-home}" \
  JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk-amd64}" \
  ./gradlew :app:testDebugUnitTest --offline)
