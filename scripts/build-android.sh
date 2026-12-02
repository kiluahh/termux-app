#!/usr/bin/env bash
# Build Kilux APK on this Linux box.
#
# Why this wrapper exists:
#   * $HOME is read-only in the agent sandbox, so GRADLE_USER_HOME and
#     ANDROID_USER_HOME are redirected into .build/ (same filesystem as the repo).
#   * SDK + NDK live in .build/sdk (a copy of ~/Android/Sdk plus the NDK installed
#     via sdkmanager --sdk_root); apps/android/local.properties points there.
#   * services.gradle.org / dl.google.com are much faster through the local Clash
#     proxy, so the proxy is injected as JVM system properties.
#
# Usage:
#   .build/build-apk.sh                 # assembleDebug
#   .build/build-apk.sh assembleRelease # signed release APK
#   .build/build-apk.sh assembleDebug assembleRelease
#                                       # 交付用：两个包一起出（同版本号）
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BUILD_DIR="$ROOT/.build"

export GRADLE_USER_HOME="$BUILD_DIR/gradle-home"
export ANDROID_USER_HOME="$BUILD_DIR/android-home"
export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk-amd64}"

PROXY_HOST="${BUILD_PROXY_HOST:-127.0.0.1}"
PROXY_PORT="${BUILD_PROXY_PORT:-7897}"
if curl -s -m 2 -o /dev/null "http://$PROXY_HOST:$PROXY_PORT" 2>/dev/null || \
   (exec 3<>"/dev/tcp/$PROXY_HOST/$PROXY_PORT") 2>/dev/null; then
  export JAVA_OPTS="-Dhttps.proxyHost=$PROXY_HOST -Dhttps.proxyPort=$PROXY_PORT \
-Dhttp.proxyHost=$PROXY_HOST -Dhttp.proxyPort=$PROXY_PORT \
-Dhttp.nonProxyHosts=localhost|127.0.0.1 ${JAVA_OPTS:-}"
  echo "[build-apk] using proxy $PROXY_HOST:$PROXY_PORT"
else
  echo "[build-apk] proxy $PROXY_HOST:$PROXY_PORT unreachable, going direct"
fi

# 开头的非选项参数是 gradle 任务；剩下的（--offline 之类）原样转给 gradle。
TASKS=()
while [[ $# -gt 0 && "$1" != -* ]]; do
  TASKS+=("$1")
  shift
done
if [[ ${#TASKS[@]} -eq 0 ]]; then
  TASKS=(assembleDebug)
fi
TASK="${TASKS[*]}"

cd "$ROOT"

# Debug builds get a fresh date sequence unless the caller opts out (release
# pipelines keep the version they signed). `version.sh` also writes the kernel
# asset trigger, so APK and kilux-agent versions never drift apart.
if [[ "$TASK" == *assembleDebug* && "${KILUX_NO_VERSION_BUMP:-0}" != "1" ]]; then
  "$ROOT/version.sh" -m "Debug build" >/dev/null
fi
APP_VERSION="$(sed -n 's/.*versionName "\([^"]*\)".*/\1/p' "$ROOT/apps/android/app/build.gradle" | head -1)"
KERNEL_VERSION_FILE="$ROOT/apps/android/app/src/main/assets/kilux/VERSION"
printf '%s\n' "$APP_VERSION" > "$KERNEL_VERSION_FILE"
echo "[build-apk] version $APP_VERSION (kernel asset synced)"

cd "$ROOT/apps/android"
[ -x gradlew ] || chmod +x gradlew
./gradlew "${TASKS[@]}" --console=plain --no-daemon -Dorg.gradle.jvmargs=-Xmx2g "$@"

echo "[build-apk] artifacts:"
ls -lh app/build/outputs/apk/*/*.apk
