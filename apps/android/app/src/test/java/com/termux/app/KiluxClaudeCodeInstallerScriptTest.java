package com.termux.app;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import com.termux.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * The Claude Code one-click installer ({@code res/raw/setup_claude_code.sh}, mirrored in
 * {@code claude-code-patches/}) installs the official native binary directly from the npm
 * registry tarball (no nodejs/npm), upgrades stale packages first, keeps 32-bit Termux usable,
 * cleans up older npm installs and prints one detailed report on failure.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class KiluxClaudeCodeInstallerScriptTest {

    private static String installerScript() throws IOException {
        Context context = RuntimeEnvironment.getApplication();
        try (InputStream in = context.getResources().openRawResource(R.raw.setup_claude_code);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    @Test
    public void installsNativeBinaryDirectlyWithoutNpm() throws Exception {
        String script = installerScript();
        assertFalse("npm must not be used anymore", script.contains("npm install -g"));
        assertFalse("nodejs must not be installed anymore", script.contains("apt install nodejs"));
        assertTrue("binary is downloaded from the npm registry tarball",
            script.contains("claude-code-$BIN_VERSION.tgz"));
        assertTrue("tarball is extracted without npm", script.contains("tar -xzf \"$TMP_TGZ\""));
        assertTrue("binary is installed outside node_modules",
            script.contains("CC_BIN=\"$CC_DIR/claude\""));
        assertTrue("launcher is written to $PREFIX/bin/claude",
            script.contains("cat > \"$PREFIX/bin/claude\""));
    }

    @Test
    public void upgradesExistingPackagesBeforeDownloading() throws Exception {
        String script = installerScript();
        int upgrade = script.indexOf("run pkg upgrade -y");
        int glibc = script.indexOf("run apt install glibc-repo");
        int download = script.indexOf("Downloading Claude Code $BIN_VERSION");
        assertTrue("pkg upgrade step missing", upgrade >= 0);
        assertTrue("glibc install step missing", glibc >= 0);
        assertTrue("binary download step missing", download >= 0);
        assertTrue("pkg upgrade must run before the glibc install", upgrade < glibc);
        assertTrue("pkg upgrade must run before the binary download", upgrade < download);
    }

    @Test
    public void skipsRedownloadWhenVersionIsAlreadyInstalled() throws Exception {
        String script = installerScript();
        assertTrue("installer must compare the installed version",
            script.contains("CC_VERSION_FILE"));
        assertTrue("installer must skip an up-to-date download",
            script.contains("already installed; skipping the download"));
    }

    @Test
    public void detectsUserlandArchitectureAndIsolates64BitGlibc() throws Exception {
        String script = installerScript();
        assertTrue("must read the Termux userland architecture from dpkg",
            script.contains("dpkg --print-architecture"));
        assertTrue("32-bit userland must install glibc into an isolated dir",
            script.contains("$PREFIX/glibc-$TARGET_ARCH"));
        assertFalse("the stale hard-coded glibc fallback filenames must be gone",
            script.contains("glibc_2.42_x86_64.deb") || script.contains("glibc_2.41-1_aarch64.deb"));
    }

    @Test
    public void extractsGlibcDebWithoutNestingIntoPrefix() throws Exception {
        String script = installerScript();
        assertFalse("must not extract the .deb straight into $PREFIX",
            script.contains("dpkg-deb -x \"$TMP_DEB\" \"$PREFIX\""));
        assertTrue("must extract into a scratch dir and copy the glibc payload",
            script.contains("GLIBC_PAYLOAD"));
    }

    @Test
    public void keepsOtherAptRepositories() throws Exception {
        String script = installerScript();
        assertTrue("must rewrite only termux-main, keeping other repositories",
            script.contains("grep -v 'termux-main'"));
    }

    @Test
    public void removesLegacyNestedPrefixData() throws Exception {
        String script = installerScript();
        assertTrue("must clean up the $PREFIX/data debris of older runs",
            script.contains("LEGACY_GLIBC"));
    }

    @Test
    public void cleansUpOldNpmInstallAndCache() throws Exception {
        String script = installerScript();
        assertTrue("must remove the old @anthropic-ai node_modules tree",
            script.contains("NPM_GLOBAL"));
        assertTrue("must remove the old npm cache",
            script.contains("$HOME_DIR/.npm"));
        assertTrue("must log what was removed", script.contains("LEGACY_CLEANED"));
    }

    @Test
    public void launcherUsesProotOnAndroid12PlusAndKeepsExitCode() throws Exception {
        String script = installerScript();
        assertTrue("launcher must check the Android SDK level",
            script.contains("ro.build.version.sdk"));
        assertTrue("launcher must fall back to proot on Android 12+",
            script.contains("proot -i \"$(id -u):$(id -g)\""));
        assertTrue("launcher must allow forcing the direct path",
            script.contains("CLAUDE_TERMUX_FORCE_DIRECT"));
        assertTrue("launcher must report the real exit status",
            script.contains("exit $EXIT_CODE"));
        assertTrue("launcher must derive the prefix from its own location",
            script.contains("PREFIX=\"$(cd \"$(dirname \"$0\")/..\" && pwd)\""));
    }

    @Test
    public void failureReportIsVersionedAndDetailed() throws Exception {
        String script = installerScript();
        assertTrue("installer must carry a revision marker", script.contains("INSTALLER_REV"));
        assertTrue("installer must print its revision", script.contains("Installer script revision:"));
        assertTrue("report must show which installer revision ran", script.contains("Installer:"));
        assertTrue("report must show the userland architecture",
            script.contains("userland ${USERLAND_ARCH"));
        assertTrue("report must include the captured output", script.contains("Last output"));
        assertTrue("report must include suggestions", script.contains("Suggestions:"));
        assertTrue("die() must route through the shared report", script.contains("report_failure"));
    }
}
