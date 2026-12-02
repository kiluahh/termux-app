# CLAUDE.md

This file provides guidance to Claude Code when working in this repository.

## What This Project Is

Kilux — a fork of Termux (Android terminal emulator + Linux environment), renamed and customized. Based on Termux 0.118.0. Merged with termux-api for full API support. Uses date-based versioning (YYYY.MM.DD.N).

The launcher opens `TermuxActivity` directly. The app intentionally contains no AI chat UI and no local agent kernel. Claude Code is supported through the one-click installer in Settings, which runs it inside a normal terminal session.

## Build Commands

**Before building, run `./version.sh` from repo root** to set the date-based version.
`scripts/build-android.sh assembleDebug` bumps the sequence automatically (set
`KILUX_NO_VERSION_BUMP=1` to opt out); every build keeps `apps/android/app/build.gradle` in sync
with that single value.

All gradle commands run from `apps/android/`.

```bash
# Debug build
JAVA_HOME="/usr/lib/jvm/java-21-openjdk-amd64" ./gradlew assembleDebug
# APK: app/build/outputs/apk/debug/termux-app_apt-android-7-debug_*.apk

# Release build (requires signing key)
./gradlew assembleRelease
```

From the repository root:

```bash
scripts/build-android.sh assembleDebug
scripts/test.sh                         # Android unit tests
```

APK output directory (relative to repo root): `apps/android/app/build/outputs/apk/`

**交付构建：debug 和 release 一起出。** 版本号相同：

```bash
KILUX_NO_VERSION_BUMP=1 ./scripts/build-android.sh assembleDebug assembleRelease
```

## Repository Layout

| Path | Role |
|---|---|
| `apps/android/` | Android app and Termux modules (the only APK source) |
| `docs/` | Build, permissions and architecture docs |
| `tools/termux/` | Emulator smoke tests |
| `scripts/` | `build-android.sh`, `test.sh` |

Do not add new top-level application directories. Put runnable apps under `apps/`, reusable
Rust/native code under the relevant module, and development-only helpers under `tools/`.

## Project Architecture

Five Gradle modules:

| Module | Path | Role |
|--------|------|------|
| `app` | `app/` | Main Android app: Activity, Settings, Bootstrap installer, Service, file manager, editor |
| `termux-shared` | `termux-shared/` | Shared library: constants, properties, theme, extra keys, file utils |
| `terminal-emulator` | `terminal-emulator/` | Core terminal emulation engine (TerminalEmulator, TerminalSession) |
| `terminal-view` | `terminal-view/` | Android View layer: TerminalView (canvas rendering), TerminalRenderer |
| `termux-api` | `termux-api/` | Android API library: SocketListener, broadcast receiver, ~40 API implementations |

### Key source files

| File | Purpose |
|---|---|
| `app/.../TermuxActivity.java` | Main terminal activity, toolbar, drawer wiring |
| `app/.../TermuxInstaller.java` | Bootstrap extraction, motd writing, storage symlinks, CRLF filtering |
| `app/.../TermuxService.java` | Background terminal service, session management |
| `app/.../FileManagerActivity.java` | File manager UI (browse, multi-select, copy/move/delete/rename) |
| `app/.../EditorActivity.java` | Text editor |
| `app/.../filemanager/FileListAdapter.java` | File list adapter with multi-select support |
| `app/.../filemanager/FileOperationHelper.java` | File CRUD operations |
| `app/.../editor/LineNumberEditText.java` | EditText with line number gutter |
| `termux-shared/.../TermuxConstants.java` | App-wide constants (names, URLs, paths, versions) |
| `termux-shared/.../TermuxUtils.java` | App info markdown generation, About page content |
| `termux-shared/.../AndroidUtils.java` | Package info extraction, device info, markdown helpers |
| `termux-shared/.../ExtraKeysView.java` | On-screen extra keys rendering |
| `terminal-view/.../TerminalView.java` | Custom View for terminal display |
| `terminal-view/.../TerminalRenderer.java` | Canvas-based text rendering engine |
| `termux-api/.../TermuxApiReceiver.java` | Broadcast receiver handling API requests from terminal scripts |
| `termux-api/.../SocketListener.java` | Unix socket server receiving script calls |

## Important Modifications Made

- App name: **Kilux** (changed in `strings.xml` XML entities + `TermuxConstants.java`)
- Added `BASED_ON` field in About page showing "Termux 0.118.0"
- Added `KILUX_GITHUB_REPO_URL` constant for GitHub attribution
- Launcher goes straight to `TermuxActivity`; app icon is the original Termux `>_` icon
- Top toolbar with hamburger menu opens session drawer
- Terminal toolbar has 4 pages: custom keyboard (7×2 editable keys, leftmost) → extra keys → common symbols (14 symbol keys) → single-line text input; opens on the extra-keys page by default
- Terminal settings: Termux mirror switcher (rewrites APT sources, then runs `apt-get update`) and Custom keyboard editor
- Bottom toolbar divider (thin white line)
- Default extra keys: SHIFT replaces `-`
- Custom welcome message written to `$PREFIX/etc/motd` after bootstrap install
- Release signing key: `app/release-key.jks` (alias: kilux)
- Merged termux-api: ~55 API scripts + 8 native binaries (4 architectures × 2 programs)
- File manager: browse, multi-select, copy/move/delete/rename operations
- Text editor: line number gutter, file open/save
- Runtime CRLF filtering in TermuxInstaller: strips `\r` from scripts corrupted by Windows `core.autocrlf`
- Claude Code one-click installer in Settings (`res/raw/setup_claude_code.sh`)

## Native Code

- `app/src/main/cpp/`: NDK build (`Android.mk`), bootstrap extraction (`termux-bootstrap.c`), bootstrap zips for 4 architectures (aarch64, arm, i686, x86_64)

## Version Info

Date-based versioning (`YYYY.MM.DD.N`). Managed via `version.sh` at repo root.

```bash
./version.sh              # Auto-detect date + sequence, update build.gradle, create changelog
./version.sh -m "summary" # With changelog entry
./version.sh --dry-run    # Preview only, no changes
```

- **versionName**: `YYYY.MM.DD.N` in `apps/android/app/build.gradle`
- **versionCode**: `YYYYMMDD * 100 + N`; must stay monotonic
- **Changelogs**: `changelogs/YYYY.MM.DD.N.md`
- `TERMUX_APP_BASED_ON` in `TermuxConstants.java` — keep in sync with upstream base version
