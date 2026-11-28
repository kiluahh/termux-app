#!/usr/bin/env bash
# Regression test for the Claude Code one-click installer script.
#
# The installer must download the official native binary directly from the npm
# registry (no npm/node install), keep the user's other APT repositories, fix
# the glibc extraction, isolate the 64-bit glibc on 32-bit Termux userland,
# clean up the old npm-based install, and print one detailed report on failure.
#
# The real script runs with fake Termux commands on PATH and a temporary
# PREFIX, so no device is needed (only host bash/tar).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
INSTALLER="$ROOT/apps/android/app/src/main/res/raw/setup_claude_code.sh"
[ -f "$INSTALLER" ] || { echo "FAIL: installer script not found: $INSTALLER" >&2; exit 1; }

WORK="$(mktemp -d)"
trap 'if [ "${KEEP_WORK:-0}" != "1" ]; then rm -rf "$WORK"; fi' EXIT

# The script (and the launcher it writes) uses the Termux bash shebang, which
# does not exist on the test host. Rewrite only that shebang so the launcher can
# be executed for real here; everything else is the shipped script.
INSTALLER_RUN="$WORK/installer.sh"
sed 's|^#!/data/data/com.termux/files/usr/bin/bash|#!/usr/bin/env bash|' "$INSTALLER" > "$INSTALLER_RUN"
chmod +x "$INSTALLER_RUN"

say() { printf '\n== %s\n' "$*"; }
pass() { printf '  ok: %s\n' "$*"; }
LAST_CASE_DIR=""
fail() {
    printf 'FAIL: %s\n' "$*" >&2
    if [ -n "$LAST_CASE_DIR" ] && [ -f "$LAST_CASE_DIR/out.txt" ]; then
        printf -- '--- last case output (tail) ---\n' >&2
        tail -60 "$LAST_CASE_DIR/out.txt" >&2 || true
    fi
    exit 1
}

assert_equals() { [ "$1" = "$2" ] || fail "$3 (expected '$2', got '$1')"; pass "$3"; }
assert_contains() { grep -qF -- "$2" "$1" || fail "$3 (missing: $2)"; pass "$3"; }
assert_not_contains() { ! grep -qF -- "$2" "$1" || fail "$3 (unexpected: $2)"; pass "$3"; }
assert_matches() { grep -qE -- "$2" "$1" || fail "$3 (pattern not found: $2)"; pass "$3"; }
assert_file() { [ -f "$1" ] || fail "$2 (missing file: $1)"; pass "$2"; }
assert_no_file() { [ ! -e "$1" ] || fail "$2 (unexpected path: $1)"; pass "$2"; }

# A fake glibc loader that simply executes the binary it was given (stripping
# the --library-path arguments the wrapper passes).
ld_stub() {
    local path="$1"
    cat > "$path" <<'LD'
#!/usr/bin/env bash
while [ "$#" -gt 0 ]; do
    case "$1" in
        --library-path) shift 2 ;;
        *) break ;;
    esac
done
exec "$@"
LD
    chmod +x "$path"
}

make_stubs() {
    local dir="$1" mode="$2" stub="$dir/stub"
    mkdir -p "$stub" "$dir/prefix/etc/apt" "$dir/prefix/glibc/lib" "$dir/prefix/tmp" "$dir/home"

    case "$mode" in
        with-glibc)
            ld_stub "$dir/prefix/glibc/lib/ld-linux-x86-64.so.2"
            ;;
        armhf-glibc)
            : > "$dir/prefix/glibc/lib/ld-linux-armhf.so.3"
            ;;
        custom-sources)
            ld_stub "$dir/prefix/glibc/lib/ld-linux-x86-64.so.2"
            cat > "$dir/prefix/etc/apt/sources.list" <<'SOURCES'
deb https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-main stable main
deb https://packages-cf.termux.dev/apt/termux-root stable root
# deb https://packages-cf.termux.dev/apt/termux-x11 stable x11
SOURCES
            ;;
        legacy-npm)
            ld_stub "$dir/prefix/glibc/lib/ld-linux-x86-64.so.2"
            mkdir -p "$dir/prefix/lib/node_modules/@anthropic-ai/claude-code/bin"
            : > "$dir/prefix/lib/node_modules/@anthropic-ai/claude-code/package.json"
            mkdir -p "$dir/prefix/lib/node_modules/@anthropic-ai/claude-code-linux-x64"
            : > "$dir/prefix/lib/node_modules/@anthropic-ai/claude-code-linux-x64/claude"
            mkdir -p "$dir/home/.npm/_cacache"
            : > "$dir/home/.npm/_cacache/blob"
            ;;
        no-glibc) ;;
        *) echo "unknown stub mode: $mode" >&2; exit 1 ;;
    esac

    cat > "$stub/pkg" <<'STUB'
#!/usr/bin/env bash
printf 'pkg %s\n' "$*" >> "$STUB_LOG"
exit 0
STUB

    cat > "$stub/apt" <<'STUB'
#!/usr/bin/env bash
printf 'apt %s\n' "$*" >> "$STUB_LOG"
if [ "${FAIL_APT_INSTALL:-0}" != "0" ] && [ "$1" = "install" ]; then
    echo "E: Sub-process /usr/bin/dpkg returned an error code (1)" >&2
    exit "${FAIL_APT_INSTALL}"
fi
exit 0
STUB

    cat > "$stub/dpkg" <<'STUB'
#!/usr/bin/env bash
printf 'dpkg %s\n' "$*" >> "$STUB_LOG"
if [ "$1" = "--print-architecture" ]; then
    echo "${STUB_DPKG_ARCH:-x86_64}"
fi
exit 0
STUB

    cat > "$stub/dpkg-deb" <<'STUB'
#!/usr/bin/env bash
printf 'dpkg-deb %s\n' "$*" >> "$STUB_LOG"
if [ "$1" = "-x" ]; then
    dest="${@: -1}"
    case "${STUB_GLIBC_LD:-ld-linux-x86-64.so.2}" in
        ld-linux-aarch64.so.1) ld=ld-linux-aarch64.so.1 ;;
        *) ld=ld-linux-x86-64.so.2 ;;
    esac
    mkdir -p "$dest/data/data/com.termux/files/usr/glibc/lib"
    cat > "$dest/data/data/com.termux/files/usr/glibc/lib/$ld" <<'LD'
#!/usr/bin/env bash
while [ "$#" -gt 0 ]; do
    case "$1" in
        --library-path) shift 2 ;;
        *) break ;;
    esac
done
exec "$@"
LD
    chmod +x "$dest/data/data/com.termux/files/usr/glibc/lib/$ld"
    printf '/* GNU ld script */\n' > "$dest/data/data/com.termux/files/usr/glibc/lib/libc.so"
    exit 0
fi
exit 0
STUB

    cat > "$stub/curl" <<'STUB'
#!/usr/bin/env bash
printf 'curl %s\n' "$*" >> "$STUB_LOG"
if [ "${FAIL_CURL:-0}" = "1" ]; then
    echo "curl: (6) Could not resolve host: registry.npmjs.org" >&2
    exit 6
fi
url=""
for arg in "$@"; do case "$arg" in http*) url="$arg" ;; esac; done
out="" prev=""
for arg in "$@"; do
    [ "$prev" = "-o" ] && out="$arg"
    prev="$arg"
done
case "$url" in
    *claude-code/latest*)
        V="${STUB_VERSION:-2.1.332}"
        printf '{"version":"%s","optionalDependencies":{"@anthropic-ai/claude-code-linux-x64":"%s","@anthropic-ai/claude-code-linux-arm64":"%s"}}\n' "$V" "$V" "$V"
        exit 0
        ;;
    *.tgz)
        if [ "${FAIL_TARBALL:-0}" = "1" ]; then
            echo "curl: (22) The requested URL returned error: 404" >&2
            exit 22
        fi
        tmp="$(mktemp -d)"
        mkdir -p "$tmp/package"
        printf '#!/usr/bin/env bash\necho "%s (Claude Code)"\n' "${STUB_VERSION:-2.1.332}" > "$tmp/package/claude"
        chmod +x "$tmp/package/claude"
        (cd "$tmp" && tar -czf "$out" package)
        rm -rf "$tmp"
        exit 0
        ;;
    *Packages*)
        printf 'Package: glibc\nVersion: 2.44\nFilename: pool/stable/g/glibc/glibc_2.44_%s.deb\n' "${STUB_DEB_ARCH:-aarch64}"
        exit 0
        ;;
esac
[ -n "$out" ] && printf 'fake download\n' > "$out"
exit 0
STUB

    cat > "$stub/proot" <<'STUB'
#!/usr/bin/env bash
echo "proot 5.1"
exit 0
STUB

    cat > "$stub/getprop" <<'STUB'
#!/usr/bin/env bash
case "$1" in
    ro.product.model) echo "Pixel Test" ;;
    ro.build.version.release) echo "10" ;;
    ro.build.version.sdk) echo "${STUB_SDK:-29}" ;;
    ro.product.cpu.abi) echo "${STUB_ABI:-x86_64}" ;;
    *) echo "" ;;
esac
exit 0
STUB

    cat > "$stub/uname" <<'STUB'
#!/usr/bin/env bash
if [ "$1" = "-m" ]; then echo "${STUB_UNAME_M:-x86_64}"; else echo Linux; fi
exit 0
STUB

    chmod +x "$stub"/*
}

# run_case <name> <stub-mode> [VAR=value ...] -> prints the case dir
run_case() {
    local name="$1" mode="$2"
    shift 2
    local dir="$WORK/$name"
    make_stubs "$dir" "$mode"
    run_installer "$dir" "$@"
    printf '%s\n' "$dir"
}

run_installer() {
    local dir="$1"
    shift
    set +e
    env PATH="$dir/prefix/bin:$dir/stub:$PATH" STUB_LOG="$dir/stub.log" \
        PREFIX="$dir/prefix" HOME_DIR="$dir/home" KILUX_CC_MIN_TGZ_BYTES=0 "$@" \
        bash "$INSTALLER_RUN" > "$dir/out.txt" 2>&1
    local status=$?
    set -e
    printf '%s\n' "$status" > "$dir/status"
    LAST_CASE_DIR="$dir"
}

run_and_track() {
    DIR="$(run_case "$@")"
    LAST_CASE_DIR="$DIR"
}

#-------------------------------------------------------------------------------
say "case 1: success path downloads the binary directly (no npm)"
#-------------------------------------------------------------------------------
run_and_track success with-glibc
assert_equals "$(cat "$DIR/status")" '0' "installer exits 0"
assert_contains "$DIR/out.txt" "Claude Code installed successfully" "success banner printed"
assert_contains "$DIR/out.txt" "2.1.332" "installed version shown"
assert_contains "$DIR/out.txt" "=== 4. Download Claude Code binary ===" "binary is downloaded directly"
assert_file "$DIR/prefix/lib/claude-code/claude" "binary installed outside node_modules"
assert_file "$DIR/prefix/bin/claude" "launcher installed on PATH"
assert_contains "$DIR/stub.log" "pkg upgrade -y" "pkg upgrade -y executed"
assert_not_contains "$DIR/stub.log" "apt install nodejs" "nodejs is no longer installed"
assert_not_contains "$DIR/stub.log" "npm install" "npm is no longer used"
UPGRADE_LINE="$(grep -n 'pkg upgrade' "$DIR/stub.log" | head -1 | cut -d: -f1)"
TGZ_LINE="$(grep -n '\.tgz' "$DIR/stub.log" | head -1 | cut -d: -f1)"
[ "$UPGRADE_LINE" -lt "$TGZ_LINE" ] || fail "pkg upgrade must run before the binary download"
pass "pkg upgrade runs before the binary download"

#-------------------------------------------------------------------------------
say "case 2: rerunning the installer does not download the same binary again"
#-------------------------------------------------------------------------------
set +e
run_installer "$DIR"
set -e
assert_equals "$(cat "$DIR/status")" '0' "second run exits 0"
assert_contains "$DIR/out.txt" "already installed" "second run skips the download"
assert_equals "$(grep -c '\.tgz' "$DIR/stub.log")" '1' "tarball fetched only once"

#-------------------------------------------------------------------------------
say "case 3: 32-bit Termux userland installs the 64-bit glibc separately"
#-------------------------------------------------------------------------------
run_and_track armv8l armhf-glibc STUB_DPKG_ARCH=arm STUB_UNAME_M=armv8l STUB_ABI=arm64-v8a STUB_GLIBC_LD=ld-linux-aarch64.so.1
assert_equals "$(cat "$DIR/status")" '0' "installer exits 0"
assert_file "$DIR/prefix/glibc-aarch64/lib/ld-linux-aarch64.so.1" "aarch64 glibc installed into glibc-aarch64"
assert_file "$DIR/prefix/glibc/lib/ld-linux-armhf.so.3" "existing armhf glibc left untouched"
assert_no_file "$DIR/prefix/data" "no nested \$PREFIX/data debris created"
assert_not_contains "$DIR/stub.log" "apt install glibc-repo" "apt glibc not touched on 32-bit userland"

#-------------------------------------------------------------------------------
say "case 4: existing APT repositories are preserved"
#-------------------------------------------------------------------------------
run_and_track sources custom-sources
assert_equals "$(cat "$DIR/status")" '0' "installer exits 0"
assert_contains "$DIR/prefix/etc/apt/sources.list" "deb https://packages-cf.termux.dev/apt/termux-main stable main" "termux-main replaced with CDN"
assert_not_contains "$DIR/prefix/etc/apt/sources.list" "tuna.tsinghua.edu.cn" "old mirror line removed"
assert_contains "$DIR/prefix/etc/apt/sources.list" "termux-root stable root" "other repository kept"
assert_contains "$DIR/prefix/etc/apt/sources.list" "termux-x11" "commented repository kept"

#-------------------------------------------------------------------------------
say "case 5: old npm-based install and npm cache are cleaned up"
#-------------------------------------------------------------------------------
run_and_track legacy-npm legacy-npm
assert_equals "$(cat "$DIR/status")" '0' "installer exits 0"
assert_no_file "$DIR/prefix/lib/node_modules/@anthropic-ai/claude-code" "old npm package removed"
assert_no_file "$DIR/prefix/lib/node_modules/@anthropic-ai/claude-code-linux-x64" "old npm binary package removed"
assert_no_file "$DIR/home/.npm" "old npm cache removed"
assert_file "$DIR/prefix/lib/claude-code/claude" "binary installed in the new location"

#-------------------------------------------------------------------------------
say "case 6: tarball download failure prints one detailed report at the end"
#-------------------------------------------------------------------------------
run_and_track download-failure with-glibc FAIL_TARBALL=1
assert_equals "$(cat "$DIR/status")" '1' "installer exits non-zero"
assert_contains "$DIR/out.txt" "Claude Code installation failed" "report names the failure"
assert_contains "$DIR/out.txt" "Installer: " "report shows which installer revision ran"
assert_contains "$DIR/out.txt" "curl: (22)" "report includes the captured download error"
assert_contains "$DIR/out.txt" "Suggestions:" "report has suggestions"
assert_equals "$(grep -cF 'Claude Code installation failed' "$DIR/out.txt")" '1' "report printed exactly once"
LAST_LINE="$(sed '/^[[:space:]]*$/d' "$DIR/out.txt" | tail -1)"
assert_equals "$LAST_LINE" "====================" "report ends with the separator"

#-------------------------------------------------------------------------------
say "case 7: network failure also ends with the detailed report"
#-------------------------------------------------------------------------------
run_and_track network-failure with-glibc FAIL_CURL=1
STATUS="$(cat "$DIR/status")"
[ "$STATUS" -ne 0 ] || fail "installer must exit non-zero on a network failure"
pass "installer exits non-zero (got $STATUS)"
assert_contains "$DIR/out.txt" "Claude Code installation failed" "report names the failure"
assert_contains "$DIR/out.txt" "curl: (6)" "report includes the captured curl error"

#-------------------------------------------------------------------------------
say "case 8: apt failure is reported with its exit code"
#-------------------------------------------------------------------------------
run_and_track apt-failure no-glibc FAIL_APT_INSTALL=100
STATUS="$(cat "$DIR/status")"
[ "$STATUS" -ne 0 ] || fail "installer must exit non-zero on an apt failure"
pass "installer exits non-zero (got $STATUS)"
assert_matches "$DIR/out.txt" "Exit code:[[:space:]]+100" "report contains apt's exit code"
assert_contains "$DIR/out.txt" "dpkg returned an error code" "report includes dpkg output"

#-------------------------------------------------------------------------------
say "all Claude Code installer smoke checks passed"
