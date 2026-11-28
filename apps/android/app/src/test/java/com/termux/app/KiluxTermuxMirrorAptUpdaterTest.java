package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Runs {@code $PREFIX/bin/apt-get update} from the app process after a mirror switch, with the
 * Termux environment, a hard timeout and combined output capture. The tests use fake apt-get
 * scripts inside a temporary prefix, so they also verify the argv and env that are passed.
 */
public class KiluxTermuxMirrorAptUpdaterTest {

    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    private File prefix;

    @Before
    public void setUp() throws IOException {
        File files = temporaryFolder.newFolder("files");
        prefix = new File(files, "usr");
        assertTrue(new File(prefix, "bin").mkdirs());
        assertTrue(new File(prefix, "lib").mkdirs());
        assertTrue(new File(prefix, "tmp").mkdirs());
        assertTrue(new File(files, "home").mkdirs());
    }

    private String interpreter() {
        return new File("/system/bin/sh").exists() ? "/system/bin/sh" : "/bin/sh";
    }

    private File writeAptGet(String body) throws IOException {
        File script = new File(prefix, "bin/apt-get");
        Files.write(script.toPath(), ("#!" + interpreter() + "\n" + body + "\n")
            .getBytes(StandardCharsets.UTF_8));
        assertTrue("fake apt-get must be executable", script.setExecutable(true));
        return script;
    }

    @Test
    public void successCapturesOutputAndTermuxEnvironment() throws IOException {
        writeAptGet("echo \"args=$@\"\n"
            + "echo \"PREFIX=$PREFIX\"\n"
            + "echo \"HOME=$HOME\"\n"
            + "echo \"PATH=$PATH\"\n"
            + "echo \"LD_LIBRARY_PATH=$LD_LIBRARY_PATH\"\n"
            + "echo \"TMPDIR=$TMPDIR\"\n"
            + "echo \"warning on stderr\" >&2\n"
            + "exit 0");

        KiluxTermuxMirrorAptUpdater.Result result = KiluxTermuxMirrorAptUpdater.update(prefix, 10000);

        assertTrue(result.error, result.success);
        assertEquals(0, result.exitCode);
        assertFalse(result.timedOut);
        assertNull(result.error);
        assertTrue("apt-get must be called with update: " + result.output, result.output.contains("args=update"));
        assertTrue(result.output.contains("PREFIX=" + prefix.getAbsolutePath()));
        assertTrue(result.output.contains("HOME=" + new File(prefix.getParentFile(), "home").getAbsolutePath()));
        assertTrue(result.output.contains("PATH=" + new File(prefix, "bin").getAbsolutePath()));
        assertTrue(result.output.contains("LD_LIBRARY_PATH=" + new File(prefix, "lib").getAbsolutePath()));
        assertTrue(result.output.contains("TMPDIR=" + new File(prefix, "tmp").getAbsolutePath()));
        assertTrue("stderr is combined: " + result.output, result.output.contains("warning on stderr"));
    }

    @Test
    public void nonZeroExitIsReportedWithExitCodeAndOutputTail() throws IOException {
        writeAptGet("echo 'E: repository is not signed' >&2\nexit 3");

        KiluxTermuxMirrorAptUpdater.Result result = KiluxTermuxMirrorAptUpdater.update(prefix, 10000);

        assertFalse(result.success);
        assertEquals(3, result.exitCode);
        assertFalse(result.timedOut);
        assertNotNull(result.error);
        assertTrue(result.error, result.error.contains("3"));
        assertTrue(result.output.contains("E: repository is not signed"));
        assertTrue(result.tail(200).contains("E: repository is not signed"));
    }

    @Test
    public void missingAptGetIsReportedWithoutRunningAnything() {
        KiluxTermuxMirrorAptUpdater.Result result = KiluxTermuxMirrorAptUpdater.update(prefix, 10000);

        assertFalse(result.success);
        assertFalse(result.timedOut);
        assertNotNull(result.error);
        assertTrue(result.error, result.error.toLowerCase().contains("apt-get"));
        assertEquals("", result.output);
    }

    @Test
    public void timeoutKillsTheProcessAndIsReported() throws IOException {
        writeAptGet("echo started\nsleep 5\necho never");

        long start = System.currentTimeMillis();
        KiluxTermuxMirrorAptUpdater.Result result = KiluxTermuxMirrorAptUpdater.update(prefix, 300);
        long elapsed = System.currentTimeMillis() - start;

        assertFalse(result.success);
        assertTrue("timeout flag must be set", result.timedOut);
        assertNotNull(result.error);
        assertTrue(result.error.toLowerCase().contains("timed out"));
        assertTrue("timeout must not block for the full sleep, took " + elapsed + "ms", elapsed < 4000);
    }

    @Test
    public void tailKeepsTheEndOfLargeOutput() {
        StringBuilder output = new StringBuilder();
        for (int i = 0; i < 500; i++) output.append("line ").append(i).append('\n');

        KiluxTermuxMirrorAptUpdater.Result result = new KiluxTermuxMirrorAptUpdater.Result(
            false, 1, false, output.toString(), "boom");

        String tail = result.tail(100);
        assertTrue(tail.length() <= 100);
        assertTrue(tail, tail.contains("line 499"));
        assertFalse(tail, tail.contains("line 0\n"));
    }

}
