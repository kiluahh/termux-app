#!/data/data/com.termux/files/usr/bin/bash
#===============================================================================
# Claude Code installer for Termux (Android)
# Tested with Claude Code 2.1.145
#
# This script installs Claude Code in a Termux environment by:
#   1. Pointing APT at the Termux CDN and refreshing the package index
#   2. Upgrading existing packages (pkg upgrade), so a stale environment does
#      not make the install fail later
#   3. Installing glibc (64-bit) via apt + direct .deb download, plus proot
#   4. Downloading the official native binary tarball straight from the npm
#      registry (no nodejs/npm install, no node_modules, no npm cache)
#   5. Fixing glibc linker scripts (libc.so)
#   6. Creating a launch wrapper at $PREFIX/bin/claude that routes through
#      glibc ld-linux (or proot on Android 12+)
#   7. Removing node_modules/npm-cache leftovers of older installer revisions
#   8. Creating the global config to skip onboarding
#   9. Verifying that `claude --version` runs
#
# The primary challenge is that Termux uses bionic libc while Claude Code's
# native binary is linked against glibc. We solve this by installing a 64-bit
# glibc and invoking the binary through ld-linux. On older Android kernels
# (<10), proot -0 is used to bypass seccomp filters that block newer syscalls.
#
# A 32-bit Termux userland (e.g. armv8l / arm) can still run the 64-bit binary
# on a 64-bit kernel, but the 64-bit glibc must not overwrite the 32-bit one
# that other -glibc packages use, so it is installed into $PREFIX/glibc-<arch>
# in that case and the launcher wrapper picks the right directory.
#
# If any step fails, the script stops immediately and prints one detailed
# failure report at the end (failing step, command, exit code, environment,
# captured output and suggestions) instead of scattering hints at each step.
#===============================================================================
set -o pipefail
set -e

#-------------------------------------------------------------------------------
# Configuration
#-------------------------------------------------------------------------------
CLAUDE_CODE_VERSION="2.1.145"  # tested version
# Bumped whenever the installer itself changes; shown in the log and failure
# report so a stale copy in $HOME is easy to spot.
INSTALLER_REV="2026.11.29.2+1"
# Termux already exports PREFIX/HOME; the defaults keep the script usable from a
# bare shell and let the smoke test run it inside a temporary sandbox.
PREFIX="${PREFIX:-/data/data/com.termux/files/usr}"
HOME_DIR="${HOME_DIR:-/data/data/com.termux/files/home}"
GLIBC_DIR="$PREFIX/glibc"
GLIBC_LIB="$GLIBC_DIR/lib"
GLIBC_ISOLATED="false"
# Claude Code itself is a single native binary; only these paths are needed.
CC_DIR="$PREFIX/lib/claude-code"
CC_BIN="$CC_DIR/claude"
CC_VERSION_FILE="$CC_DIR/VERSION"
CC_VERSION=""
# npm registry endpoints used to resolve/download the official binary tarball.
CC_REGISTRY="${KILUX_CC_REGISTRY:-https://registry.npmjs.org}"
CC_REGISTRY_MIRROR="${KILUX_CC_REGISTRY_MIRROR:-https://registry.npmmirror.com}"
# Kept for cleaning up the node_modules/npm leftovers of older revisions.
NPM_GLOBAL="$PREFIX/lib/node_modules"
CLAUDE_DIR="$NPM_GLOBAL/@anthropic-ai/claude-code"
ARCH_KERNEL=$(uname -m)
APT_SOURCES="$PREFIX/etc/apt/sources.list"
CDN_BASE="https://packages-cf.termux.dev/apt"
GLIBC_REPO="$CDN_BASE/termux-glibc"
LOG_FILE="$PREFIX/tmp/claude-code-install.log"

# Filled in while the script runs; used by the failure report.
STEP_LABEL="0/9 Prepare"
CURRENT_CMD=""
NETWORK_STATE="not checked"
UPGRADE_NOTE="not run"

#-------------------------------------------------------------------------------
# Failure handling: one detailed report, printed once at the very end.
#-------------------------------------------------------------------------------
first_line() {
    local value="$1"
    [ -n "$value" ] || value="<unset>"
    printf '%s' "$value" | head -n 1
}

network_state_now() {
    if curl -fsSL --connect-timeout 5 "$CDN_BASE/termux-main/dists/stable/InRelease" >/dev/null 2>&1; then
        echo "reachable"
    else
        echo "unreachable"
    fi
}

report_failure() {
    local status="$1"
    local reason="$2"
    set +e
    trap - ERR
    {
        echo ""
        echo "===================="
        echo "Claude Code installation failed"
        echo "===================="
        echo "Installer:  setup_claude_code.sh $INSTALLER_REV"
        echo "Step:       $STEP_LABEL"
        echo "Reason:     $reason"
        echo "Command:    $(first_line "$CURRENT_CMD")"
        echo "Exit code:  $status"
        echo ""
        echo "Environment:"
        echo "  Device:       $(getprop ro.product.model 2>/dev/null || echo unknown) / Android $(getprop ro.build.version.release 2>/dev/null || echo unknown)"
        echo "  CPU/kernel:   ${ARCH_KERNEL:-unknown} / userland ${USERLAND_ARCH:-unknown} (target=${TARGET_ARCH:-?}, ld-linux-${LD_SUFFIX:-?})"
        echo "  Prefix:       $PREFIX"
        echo "  Free space:   $(df -h "$PREFIX" 2>/dev/null | awk 'NR==2 {print $4" free"}')"
        echo "  Network:      $(network_state_now)"
        echo "  APT sources:  $(first_line "$(cat "$APT_SOURCES" 2>/dev/null)")"
        echo "  Claude Code:  ${CC_VERSION:-not installed} ($CC_DIR)"
        echo "  proot:        $(proot --version 2>/dev/null | head -n 1 || echo "<missing>")"
        if [ -n "${LD_SUFFIX:-}" ] && verify_ld; then
            echo "  glibc ld:     present ($GLIBC_LIB/ld-linux-${LD_SUFFIX}.so.*)"
        else
            echo "  glibc ld:     missing in $GLIBC_DIR/lib (isolated=$GLIBC_ISOLATED)"
        fi
        echo "  pkg upgrade:  $UPGRADE_NOTE"
        echo "  LD_PRELOAD:   $(first_line "${LD_PRELOAD:-}")"
        echo "  Proxy:        ${https_proxy:-${HTTPS_PROXY:-${http_proxy:-${HTTP_PROXY:-<unset>}}}}"
        echo "  Install log:  $LOG_FILE"
        echo ""
        echo "Last output (installer log, last 40 lines):"
        if [ -s "$LOG_FILE" ]; then
            tail -n 40 "$LOG_FILE" | sed 's/^/  /'
        else
            echo "  <no output captured>"
        fi
        echo ""
        echo "Suggestions:"
        echo "  1. Check network:   curl -I $CDN_BASE"
        echo "  2. Check disk:      df -h $PREFIX"
        echo "  3. Check packages:  dpkg --audit && pkg upgrade"
        echo "  4. Change mirror:   termux-change-repo, then run this script again"
        echo "  5. glibc manual:    apt install glibc-repo && apt install glibc"
        echo "  6. Download:        curl -I https://registry.npmjs.org/@anthropic-ai/claude-code"
        echo "  7. Retry:           bash ~/setup-claude-code.sh"
        echo "===================="
    } >&2
    exit "$status"
}

die() {
    local status="$1"
    shift
    report_failure "$status" "$*"
}

trap 'ERR_STATUS=$?; CURRENT_CMD="$BASH_COMMAND"; die "$ERR_STATUS" "Unexpected failure while running: $BASH_COMMAND"' ERR

#-------------------------------------------------------------------------------
# Helpers
#-------------------------------------------------------------------------------
log()  { echo ">>> $*"; }
ok()   { echo "  [OK] $*"; }
warn() { echo "  [WARN] $*" >&2; }

# Runs a command with its combined output shown live and appended to the log,
# so the failure report can show what actually went wrong. The pipeline runs in
# a subshell so the caller's errexit setting is never changed by this helper.
run() {
    CURRENT_CMD="$*"
    (
        set +e
        "$@" 2>&1 | tee -a "$LOG_FILE"
        exit "${PIPESTATUS[0]}"
    )
}

verify_ld() {
    [ -f "$GLIBC_LIB/ld-linux-${LD_SUFFIX}.so.2" ] || \
    [ -f "$GLIBC_LIB/ld-linux-${LD_SUFFIX}.so.1" ]
}

verify_network() {
    STEP_LABEL="1/9 System checks (network)"
    if run curl -fsSL --connect-timeout 10 "$CDN_BASE/termux-main/dists/stable/InRelease" >/dev/null; then
        NETWORK_STATE="reachable"
    else
        local status=$?
        NETWORK_STATE="unreachable"
        die "$status" "Network unreachable: cannot download the Termux package index from $CDN_BASE. Check Wi-Fi/mobile data, a VPN/proxy, or the system clock."
    fi
}

#-------------------------------------------------------------------------------
# Architecture detection
#-------------------------------------------------------------------------------
# Claude Code only ships x86_64 and aarch64 native binaries. The decisive value
# is the Termux userland architecture (`dpkg --print-architecture`), not the
# kernel one: a 32-bit Termux (arm / i686) can run a 64-bit binary on a 64-bit
# kernel, but then the 64-bit glibc must live in its own directory so it does
# not overwrite the 32-bit glibc that other -glibc packages use.
USERLAND_ARCH=$(dpkg --print-architecture 2>/dev/null || true)
USERLAND_BITS=""
TARGET_ARCH=""
LD_SUFFIX=""
BIN_PKG=""
case "$USERLAND_ARCH" in
    aarch64)
        USERLAND_BITS=64; TARGET_ARCH="aarch64"; LD_SUFFIX="aarch64"
        BIN_PKG="@anthropic-ai/claude-code-linux-arm64"
        ;;
    x86_64)
        USERLAND_BITS=64; TARGET_ARCH="x86_64"; LD_SUFFIX="x86-64"
        BIN_PKG="@anthropic-ai/claude-code-linux-x64"
        ;;
    arm)
        USERLAND_BITS=32; TARGET_ARCH="aarch64"; LD_SUFFIX="aarch64"
        BIN_PKG="@anthropic-ai/claude-code-linux-arm64"
        ;;
    i686|i386)
        USERLAND_BITS=32; TARGET_ARCH="x86_64"; LD_SUFFIX="x86-64"
        BIN_PKG="@anthropic-ai/claude-code-linux-x64"
        ;;
esac
if [ -z "$TARGET_ARCH" ]; then
    # dpkg is not available: fall back to the kernel name.
    case "$ARCH_KERNEL" in
        x86_64)
            USERLAND_ARCH="x86_64"; USERLAND_BITS=64; TARGET_ARCH="x86_64"; LD_SUFFIX="x86-64"
            BIN_PKG="@anthropic-ai/claude-code-linux-x64"
            ;;
        aarch64)
            USERLAND_ARCH="aarch64"; USERLAND_BITS=64; TARGET_ARCH="aarch64"; LD_SUFFIX="aarch64"
            BIN_PKG="@anthropic-ai/claude-code-linux-arm64"
            ;;
        armv8l|armv7l)
            USERLAND_ARCH="$ARCH_KERNEL"; USERLAND_BITS=32; TARGET_ARCH="aarch64"; LD_SUFFIX="aarch64"
            BIN_PKG="@anthropic-ai/claude-code-linux-arm64"
            ;;
        i686|i386)
            USERLAND_ARCH="$ARCH_KERNEL"; USERLAND_BITS=32; TARGET_ARCH="x86_64"; LD_SUFFIX="x86-64"
            BIN_PKG="@anthropic-ai/claude-code-linux-x64"
            ;;
        *)
            STEP_LABEL="1/9 System checks (architecture)"
            die 1 "Unsupported CPU architecture '$ARCH_KERNEL'. Claude Code requires x86_64 or aarch64 (arm64). Device ABI: $(getprop ro.product.cpu.abi 2>/dev/null || echo unknown)."
            ;;
    esac
fi

# A 32-bit userland is only usable if the kernel/device is 64-bit capable.
if [ "$USERLAND_BITS" = "32" ]; then
    DEVICE_ABI=$(getprop ro.product.cpu.abi 2>/dev/null || echo unknown)
    case "$DEVICE_ABI" in
        arm64*|aarch64*|x86_64*) ;;
        *)
            STEP_LABEL="1/9 System checks (architecture)"
            die 1 "32-bit-only device ($USERLAND_ARCH / $DEVICE_ABI): Claude Code has no 32-bit native binary and the kernel cannot run the 64-bit one."
            ;;
    esac
    GLIBC_DIR="$PREFIX/glibc-$TARGET_ARCH"
    GLIBC_ISOLATED="true"
else
    GLIBC_DIR="$PREFIX/glibc"
    GLIBC_ISOLATED="false"
fi
GLIBC_LIB="$GLIBC_DIR/lib"

mkdir -p "$PREFIX/tmp"
: > "$LOG_FILE"

#-------------------------------------------------------------------------------
STEP_LABEL="1/9 System checks"
echo "=== 1. System checks ==="
#-------------------------------------------------------------------------------
log "Installer script revision: $INSTALLER_REV"
log "Architecture: kernel=$ARCH_KERNEL target=$TARGET_ARCH ld=ld-linux-${LD_SUFFIX}"

# glibc + native binary + npm cache need about 1.5 GB.
MIN_FREE_KB=1500000
FREE_KB=$(df "$PREFIX" 2>/dev/null | awk 'NR==2{print $4}')
if [ -n "$FREE_KB" ] && [ "$FREE_KB" -lt "$MIN_FREE_KB" ]; then
    die 1 "Not enough free space in $PREFIX: ${FREE_KB}KB available, but the install needs about 1.5GB (glibc, native binary, npm cache)."
fi

verify_network
ok "Network reachable"

# Point termux-main at the Termux CDN so a mid-sync mirror cannot break the
# install, but keep every other repository the user configured (root, x11,
# custom entries) and keep a backup of the original file.
STEP_LABEL="1/9 System checks (APT sources)"
mkdir -p "$(dirname "$APT_SOURCES")"
if [ -f "$APT_SOURCES" ]; then
    cp "$APT_SOURCES" "$APT_SOURCES.bak" 2>/dev/null || true
    TMP_SOURCES="$PREFIX/tmp/sources.list.kilux"
    {
        echo "deb $CDN_BASE/termux-main stable main"
        grep -v 'termux-main' "$APT_SOURCES" || true
    } > "$TMP_SOURCES"
    mv "$TMP_SOURCES" "$APT_SOURCES"
else
    echo "deb $CDN_BASE/termux-main stable main" > "$APT_SOURCES"
fi
run apt update -o "Acquire::Retries=5" || \
    die $? "apt update failed: the package index could not be refreshed (network problem, unsynced mirror, or damaged package lists)."
ok "apt sources set to CDN (other repositories kept)"

#-------------------------------------------------------------------------------
STEP_LABEL="2/9 Upgrade existing packages"
echo "=== 2. Upgrade existing packages ==="
#-------------------------------------------------------------------------------
# A stale Termux environment (old package/dpkg state) is a common reason for the
# later install steps to fail, so bring the installed packages up to date first.
log "Running pkg upgrade -y so stale packages do not break the install..."
if run pkg upgrade -y -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold; then
    UPGRADE_NOTE="ok"
    ok "existing packages upgraded"
else
    UPGRADE_NOTE="failed (exit $?); continued with the installed packages"
    warn "pkg upgrade failed; continuing anyway, but the failure report will include it"
fi

#-------------------------------------------------------------------------------
echo "=== 3. Install dependencies ==="
#-------------------------------------------------------------------------------

# Older installer builds extracted the glibc .deb directly into $PREFIX, which
# nested the payload under $PREFIX/data/data/com.termux/... Remove that debris.
LEGACY_GLIBC="$PREFIX/data/data/com.termux/files/usr/glibc"
if [ -d "$LEGACY_GLIBC" ]; then
    log "Removing glibc debris left by an older installer: $PREFIX/data"
    run rm -rf "$LEGACY_GLIBC" || true
    run rmdir -p "$PREFIX/data/data/com.termux/files/usr" || true
fi

# --- glibc ---
STEP_LABEL="3/9 Install dependencies (glibc)"
if ! verify_ld; then
    log "Installing glibc ($TARGET_ARCH)..."

    if [ "$GLIBC_ISOLATED" = "true" ]; then
        # 32-bit userland: apt would install the 32-bit glibc, so go straight to
        # the matching 64-bit .deb instead of touching the existing glibc.
        log "32-bit Termux userland: installing $TARGET_ARCH glibc into $GLIBC_DIR (existing $PREFIX/glibc left untouched)"
    else
        # Install glibc-repo to register the glibc apt repository
        run apt install glibc-repo -y || \
            die $? "Failed to install the glibc-repo package (apt/dpkg error)."

        # Try native apt install first (works for x86_64-on-x86_64, aarch64-on-aarch64)
        run apt install glibc -y || true
    fi

    # If ld-linux is still missing, download the right .deb directly.
    if ! verify_ld; then
        log "Downloading ${TARGET_ARCH} glibc .deb..."

        CURRENT_CMD="curl -fsSL --connect-timeout 30 $GLIBC_REPO/dists/glibc/stable/binary-${TARGET_ARCH}/Packages"
        GLIBC_PKG_LIST=$(run curl -fsSL --connect-timeout 30 \
            "$GLIBC_REPO/dists/glibc/stable/binary-${TARGET_ARCH}/Packages") || \
            die $? "Failed to fetch the glibc package list from $GLIBC_REPO (network or mirror problem)."

        # First `Filename:` after the `Package: glibc` stanza.
        GLIBC_FILENAME=$(printf '%s\n' "$GLIBC_PKG_LIST" \
            | awk '/^Package: glibc$/{found=1} found && /^Filename:/{print $2; exit}')

        if [ -z "$GLIBC_FILENAME" ]; then
            die 1 "No glibc package found in $GLIBC_REPO for $TARGET_ARCH (package index changed?)."
        fi

        DEB_URL="$GLIBC_REPO/$GLIBC_FILENAME"
        TMP_DEB="$PREFIX/tmp/glibc-${TARGET_ARCH}.deb"
        TMP_EXTRACT="$PREFIX/tmp/glibc-extract"
        mkdir -p "$PREFIX/tmp"

        run curl -fsSL --connect-timeout 60 --retry 3 "$DEB_URL" -o "$TMP_DEB" || \
            die $? "Failed to download glibc from $DEB_URL (network error or missing package for this architecture)."

        if [ ! -s "$TMP_DEB" ]; then
            die 1 "The downloaded glibc .deb is empty: $DEB_URL."
        fi

        # The .deb stores files under ./data/data/com.termux/files/usr/glibc,
        # so extract into a scratch directory and copy only that subtree.
        # Extracting straight into $PREFIX would nest it under $PREFIX/data.
        run rm -rf "$TMP_EXTRACT" || true
        run mkdir -p "$TMP_EXTRACT" || \
            die $? "Failed to create the extraction directory $TMP_EXTRACT."
        run dpkg-deb -x "$TMP_DEB" "$TMP_EXTRACT" || \
            die $? "Failed to extract the downloaded glibc .deb (corrupted download?)."

        GLIBC_PAYLOAD="$TMP_EXTRACT/data/data/com.termux/files/usr/glibc"
        if [ ! -d "$GLIBC_PAYLOAD" ]; then
            die 1 "Unexpected glibc .deb layout: $GLIBC_PAYLOAD is missing. The package format changed."
        fi
        if [ "$GLIBC_ISOLATED" = "true" ]; then
            run rm -rf "$GLIBC_DIR" || true
        fi
        run mkdir -p "$GLIBC_DIR" || \
            die $? "Failed to create $GLIBC_DIR."
        run cp -a "$GLIBC_PAYLOAD/." "$GLIBC_DIR/" || \
            die $? "Failed to copy the glibc payload into $GLIBC_DIR."

        run rm -rf "$TMP_EXTRACT" || true
        run rm -f "$TMP_DEB" || true
        ok "glibc extracted to $GLIBC_DIR"
    fi
fi

if ! verify_ld; then
    die 1 "glibc ld-linux is still missing after install. Expected $GLIBC_LIB/ld-linux-${LD_SUFFIX}.so.{1,2}; check with: find $PREFIX/glibc -name 'ld-linux*'."
fi
ok "glibc (ld-linux-${LD_SUFFIX})"

# --- proot (seccomp bypass for old kernels) ---
STEP_LABEL="3/9 Install dependencies (proot)"
if ! command -v proot >/dev/null 2>&1; then
    log "Installing proot..."
    run apt install proot -y || \
        die $? "Failed to install proot (apt/dpkg error)."
fi
ok "proot $(proot --version 2>/dev/null | head -n 1 || echo ok)"

#-------------------------------------------------------------------------------
STEP_LABEL="4/9 Download Claude Code"
echo "=== 4. Download Claude Code binary ==="
#-------------------------------------------------------------------------------
# Claude Code ships as a single native binary in the npm platform package
# (@anthropic-ai/claude-code-linux-<arch>). Download that tarball directly so no
# nodejs/npm install, node_modules tree or npm cache is needed on the device.

META=$(run curl -fsSL --connect-timeout 30 "$CC_REGISTRY/@anthropic-ai%2fclaude-code/latest") || \
    die $? "Could not query the latest Claude Code version from $CC_REGISTRY (network or registry problem)."

LATEST_VERSION=$(printf '%s' "$META" | grep -o '"version":"[0-9][0-9.]*"' | head -1 | cut -d'"' -f4)
BIN_VERSION=$(printf '%s' "$META" | grep -o "\"$BIN_PKG\":\"[^\"]*\"" | head -1 | cut -d'"' -f4)
[ -n "$BIN_VERSION" ] || BIN_VERSION="$LATEST_VERSION"
[ -n "$BIN_VERSION" ] || BIN_VERSION="$CLAUDE_CODE_VERSION"

CC_VERSION=$(cat "$CC_VERSION_FILE" 2>/dev/null || true)
if [ -x "$CC_BIN" ] && [ "$CC_VERSION" = "$BIN_VERSION" ]; then
    log "Claude Code $BIN_VERSION is already installed; skipping the download"
else
    PKG_LEAF="${BIN_PKG##*/}"
    TARBALL_PATH="@anthropic-ai/$PKG_LEAF/-/$PKG_LEAF-$BIN_VERSION.tgz"
    TMP_TGZ="$PREFIX/tmp/claude-code-$BIN_VERSION.tgz"
    TMP_DIR="$PREFIX/tmp/claude-code-extract"
    mkdir -p "$PREFIX/tmp"

    log "Downloading Claude Code $BIN_VERSION for $TARGET_ARCH..."
    DOWNLOAD_OK="false"
    rm -f "$TMP_TGZ"
    for REGISTRY in "$CC_REGISTRY" "$CC_REGISTRY_MIRROR"; do
        TARBALL_URL="$REGISTRY/$TARBALL_PATH"
        CURRENT_CMD="curl -fsSL --http1.1 --connect-timeout 60 --retry 3 --retry-all-errors --retry-delay 2 $TARBALL_URL -o $TMP_TGZ"
        if run curl -fsSL --http1.1 --connect-timeout 60 --retry 3 --retry-all-errors --retry-delay 2 "$TARBALL_URL" -o "$TMP_TGZ"; then
            DOWNLOAD_OK="true"
            break
        fi
        rm -f "$TMP_TGZ"
        warn "Download failed from $REGISTRY, trying a mirror"
    done
    [ "$DOWNLOAD_OK" = "true" ] || \
        die 1 "Failed to download the Claude Code binary for $TARGET_ARCH from the npm registry (network, proxy, or the package does not exist for this architecture)."

    [ -s "$TMP_TGZ" ] || die 1 "The downloaded Claude Code tarball is empty."
    # Guard against a truncated download that still exited 0.
    TGZ_BYTES=$(wc -c < "$TMP_TGZ" 2>/dev/null || echo 0)
    if [ "$TGZ_BYTES" -lt "${KILUX_CC_MIN_TGZ_BYTES:-1000000}" ]; then
        die 1 "The downloaded Claude Code tarball is too small ($TGZ_BYTES bytes); the download was truncated. Retry on a stable connection."
    fi

    run rm -rf "$TMP_DIR" || true
    run mkdir -p "$TMP_DIR" || die $? "Failed to create $TMP_DIR."
    run tar -xzf "$TMP_TGZ" -C "$TMP_DIR" package/claude || \
        die $? "Failed to extract the Claude Code tarball (corrupted download?)."
    if [ ! -f "$TMP_DIR/package/claude" ]; then
        die 1 "Unexpected Claude Code tarball layout: package/claude is missing."
    fi

    run rm -rf "$CC_DIR" || true
    run mkdir -p "$CC_DIR" || die $? "Failed to create $CC_DIR."
    run cp "$TMP_DIR/package/claude" "$CC_BIN" || \
        die $? "Failed to install the Claude Code binary into $CC_DIR."
    chmod 755 "$CC_BIN"
    printf '%s\n' "$BIN_VERSION" > "$CC_VERSION_FILE"

    run rm -rf "$TMP_DIR" || true
    run rm -f "$TMP_TGZ" || true
    CC_VERSION="$BIN_VERSION"
    ok "Claude Code binary $BIN_VERSION ($(du -h "$CC_BIN" | cut -f1))"
fi

#-------------------------------------------------------------------------------
STEP_LABEL="5/9 Fix glibc linker scripts"
echo "=== 5. Fix glibc linker scripts ==="
#-------------------------------------------------------------------------------
# libc.so (and others) are GNU ld linker scripts (ASCII), not ELF shared
# objects. The dynamic linker cannot parse them — replace with symlinks to
# the real .so.N files.
FIXED_COUNT=0
for script in "$GLIBC_LIB"/*.so; do
    [ -f "$script" ] || continue
    if head -1 "$script" 2>/dev/null | grep -q "GNU ld script"; then
        base=$(basename "$script")
        # Find the matching .so.N file
        real=$(ls "$GLIBC_LIB/${base}".* 2>/dev/null | grep -v "\.a$" | head -1) || real=""
        if [ -n "$real" ]; then
            mv "$script" "${script}.bak"
            ln -sf "$(basename "$real")" "$script"
            FIXED_COUNT=$((FIXED_COUNT + 1))
        fi
    fi
done
ok "Fixed $FIXED_COUNT linker script(s)"

#-------------------------------------------------------------------------------
STEP_LABEL="6/9 Install launch wrapper"
echo "=== 6. Install launch wrapper ==="
#-------------------------------------------------------------------------------
mkdir -p "$PREFIX/bin"
# Remove a stale launcher (also handles a dangling symlink from old installs).
rm -f "$PREFIX/bin/claude"
cat > "$PREFIX/bin/claude" << 'WRAPPER_EOF'
#!/data/data/com.termux/files/usr/bin/bash

unset LD_PRELOAD

# This launcher lives at $PREFIX/bin/claude; derive the prefix from there so
# the same file also works when the installer runs in a custom sandbox.
PREFIX="$(cd "$(dirname "$0")/.." && pwd)"
BIONIC_LIB="$PREFIX/lib"
REAL="$PREFIX/lib/claude-code/claude"

ARCH=$(uname -m)
case "$ARCH" in
    x86_64|i686|i386)
        LD_NAME="ld-linux-x86-64.so.2" ;;
    aarch64|armv8l|armv7l)
        LD_NAME="ld-linux-aarch64.so.1" ;;
    *) echo "Unsupported: $ARCH" >&2; exit 1 ;;
esac

# 64-bit Termux keeps glibc in $PREFIX/glibc; a 32-bit userland uses the
# isolated $PREFIX/glibc-<arch> so the 32-bit glibc stays untouched.
GLIBC_LIB=""
for candidate in "$PREFIX/glibc/lib" "$PREFIX/glibc-aarch64/lib" "$PREFIX/glibc-x86_64/lib"; do
    if [ -f "$candidate/$LD_NAME" ]; then
        GLIBC_LIB="$candidate"
        break
    fi
done
[ -n "$GLIBC_LIB" ] || { echo "glibc for $ARCH not found under $PREFIX/glibc*/lib" >&2; exit 1; }
LD="$GLIBC_LIB/$LD_NAME"

[ -f "$LD" ]   || { echo "ld not found: $LD" >&2; exit 1; }
[ -f "$REAL" ] || { echo "Claude Code binary not found: $REAL" >&2; exit 1; }

# Bionic libs first so child processes (pkg, termux-api) use bionic.
# Glibc libs second so the Claude Code binary finds libc.so.6 etc.
# Android 12+ (API 31) blocks syscalls that glibc 2.4x needs, which kills the
# plain ld-linux launch with SIGSYS (exit 159); go through proot there, which
# tunnels those syscalls. Older Android (e.g. Android 10) runs it directly.
SDK=$(getprop ro.build.version.sdk 2>/dev/null || echo 0)
case "$SDK" in
    ''|*[!0-9]*) SDK=0 ;;
esac

if [ "${CLAUDE_TERMUX_FORCE_DIRECT:-0}" = "1" ] || [ "$SDK" -lt 31 ]; then
    "$LD" --library-path "$BIONIC_LIB:$GLIBC_LIB" "$REAL" "$@"
    EXIT_CODE=$?
    stty sane 2>/dev/null || true
    # Rare: an older device still rejects the glibc binary; retry through proot.
    if [ $EXIT_CODE -eq 159 ] && command -v proot >/dev/null 2>&1; then
        proot -i "$(id -u):$(id -g)" \
            "$LD" --library-path "$BIONIC_LIB:$GLIBC_LIB" "$REAL" "$@"
        EXIT_CODE=$?
        stty sane 2>/dev/null || true
    fi
else
    if command -v proot >/dev/null 2>&1; then
        proot -i "$(id -u):$(id -g)" \
            "$LD" --library-path "$BIONIC_LIB:$GLIBC_LIB" "$REAL" "$@"
        EXIT_CODE=$?
        stty sane 2>/dev/null || true
    else
        echo "This Android version needs proot to run the glibc binary." >&2
        echo "Run: pkg install proot, then start claude again." >&2
        exit 1
    fi
fi
exit $EXIT_CODE
WRAPPER_EOF
chmod 755 "$PREFIX/bin/claude"
ok "launcher installed at $PREFIX/bin/claude"

#-------------------------------------------------------------------------------
STEP_LABEL="7/9 Clean up the old npm install"
echo "=== 7. Clean up old npm install ==="
#-------------------------------------------------------------------------------
# Older installer revisions installed @anthropic-ai/claude-code through npm,
# which left a node_modules tree plus an npm cache of several hundred MB.
# The binary is now downloaded directly, so drop those leftovers.
LEGACY_CLEANED="0"
for legacy in "$NPM_GLOBAL/@anthropic-ai/claude-code" "$NPM_GLOBAL"/@anthropic-ai/claude-code-linux-*; do
    if [ -e "$legacy" ] || [ -L "$legacy" ]; then
        run rm -rf "$legacy" || true
        LEGACY_CLEANED="1"
    fi
done
if [ -d "$NPM_GLOBAL/@anthropic-ai" ]; then
    run rmdir -p "$NPM_GLOBAL/@anthropic-ai" || true
fi
if [ -d "$HOME_DIR/.npm" ]; then
    log "Removing the old npm cache ($(du -sh "$HOME_DIR/.npm" 2>/dev/null | cut -f1))..."
    run rm -rf "$HOME_DIR/.npm" || true
    LEGACY_CLEANED="1"
fi
if [ "$LEGACY_CLEANED" = "1" ]; then
    ok "removed old npm packages/cache"
else
    ok "no old npm leftovers"
fi
run apt clean || true

#-------------------------------------------------------------------------------
STEP_LABEL="8/9 Create global config"
echo "=== 8. Create global config ==="
#-------------------------------------------------------------------------------
CONFIG_FILE="$HOME_DIR/.claude.json"
if [ ! -f "$CONFIG_FILE" ]; then
    echo '{"hasCompletedOnboarding": true}' > "$CONFIG_FILE"
    ok "Created $CONFIG_FILE"
else
    ok "$CONFIG_FILE already exists"
fi

#-------------------------------------------------------------------------------
STEP_LABEL="9/9 Verify installation"
echo "=== 9. Verify installation ==="
#-------------------------------------------------------------------------------
if ! command -v claude >/dev/null 2>&1; then
    die 1 "'claude' was installed but is not on PATH. Check that $PREFIX/bin is in PATH and reopen the terminal."
fi

set +e
CLAUDE_OUTPUT=$(claude --version 2>&1)
CLAUDE_STATUS=$?
set -e
printf '%s\n' "$CLAUDE_OUTPUT" >> "$LOG_FILE"
if [ "$CLAUDE_STATUS" -ne 0 ]; then
    CURRENT_CMD="claude --version"
    die "$CLAUDE_STATUS" "'claude --version' failed: the native binary could not run (glibc/linker problem or unsupported device). Output: $(first_line "$CLAUDE_OUTPUT")"
fi

echo ""
echo "=============================================="
echo "  Claude Code installed successfully!"
echo "  Version: $CLAUDE_OUTPUT"
echo "  Binary:  $CC_BIN"
echo "=============================================="
