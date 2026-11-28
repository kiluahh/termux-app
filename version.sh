#!/bin/bash
# version.sh — Date-based version manager for Kilux
# Usage: ./version.sh [-m "summary"] [--dry-run]

set -e

CHANGELOG_DIR="changelogs"
BUILD_GRADLE="apps/android/app/build.gradle"
KERNEL_VERSION_FILE="apps/android/app/src/main/assets/kilux/VERSION"

DRY_RUN=false
MESSAGE=""

while [[ $# -gt 0 ]]; do
    case "$1" in
        --dry-run) DRY_RUN=true; shift ;;
        -m) MESSAGE="$2"; shift 2 ;;
        *) echo "Usage: ./version.sh [-m \"summary\"] [--dry-run]"; exit 1 ;;
    esac
done

TODAY=$(date +%Y.%m.%d)
TODAY_CODE=$(date +%Y%m%d)

# Count existing versions for today
if [ -d "$CHANGELOG_DIR" ]; then
    COUNT=$(find "$CHANGELOG_DIR" -maxdepth 1 -name "${TODAY}.*.md" 2>/dev/null | wc -l | tr -d ' ')
else
    COUNT=0
fi

SEQ=$((COUNT + 1))
VERSION_NAME="${TODAY}.${SEQ}"

# versionCode 必须单调递增，否则 Android 会把新包当成降级拒装。纯字符串拼接
# 做不到：20261128 + "52" = 2026112852（10 位），20261129 + "2" = 202611292
# （9 位），后者反而更小，"2026.11.29.2" 装不到 "2026.11.28.52" 上面。
# 改成 日期 * 100 + 当日序号：20261128.52 -> 2026112852（与旧值一致），
# 20261129.2 -> 2026112902，仍在 int 范围内（2026112999 < 2147483647）。
if [ "$SEQ" -gt 99 ]; then
    echo "Error: $VERSION_NAME is the ${SEQ}th release today; versionCode would overflow" >&2
    exit 1
fi
VERSION_CODE=$((TODAY_CODE * 100 + SEQ))

if $DRY_RUN; then
    echo "Would set version: $VERSION_NAME (code: $VERSION_CODE)"
    echo "Changelog: $CHANGELOG_DIR/${VERSION_NAME}.md"
    exit 0
fi

# Update build.gradle
if [ -f "$BUILD_GRADLE" ]; then
    sed -i "s/versionCode [0-9]*/versionCode $VERSION_CODE/" "$BUILD_GRADLE"
    sed -i "s/versionName \"[^\"]*\"/versionName \"$VERSION_NAME\"/" "$BUILD_GRADLE"
else
    echo "Error: $BUILD_GRADLE not found"
    exit 1
fi

# The kernel extraction trigger and the APK version are one value.
printf '%s\n' "$VERSION_NAME" > "$KERNEL_VERSION_FILE"

# Create changelog
mkdir -p "$CHANGELOG_DIR"
CHANGELOG_FILE="$CHANGELOG_DIR/${VERSION_NAME}.md"

cat > "$CHANGELOG_FILE" << EOF
# $VERSION_NAME

**Date:** $(date +%Y-%m-%d)
**versionCode:** $VERSION_CODE

## Changes

${MESSAGE:-<!-- 填写本次更新内容 -->}
EOF

echo "Version: $VERSION_NAME (code: $VERSION_CODE)"
echo "Kernel asset version: $KERNEL_VERSION_FILE"
echo "Changelog: $CHANGELOG_FILE"
