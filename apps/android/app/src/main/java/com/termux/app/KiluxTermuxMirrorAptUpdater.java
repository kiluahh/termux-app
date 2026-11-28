package com.termux.app;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Runs {@code $PREFIX/bin/apt-get update} after the APT mirror has been switched, so the package
 * metadata is refreshed without asking the user to open a terminal.
 *
 * <p>The process is started directly from the app process (not through the RUN_COMMAND service,
 * which would require the {@code allow-external-apps} property) with the Termux environment,
 * combined stdout/stderr capture and a hard timeout. The result always carries the captured output
 * so the UI can show its tail when the command fails. A failure here does not roll back the
 * mirror switch.
 */
public final class KiluxTermuxMirrorAptUpdater {

    /** Maximum time {@code apt-get update} may take before it is force-killed. */
    public static final long DEFAULT_TIMEOUT_MS = 90_000L;

    /** Upper bound of the captured output; older bytes are dropped so the tail is kept. */
    public static final int MAX_OUTPUT_BYTES = 128 * 1024;

    /** Result of one {@code apt-get update} run. */
    public static final class Result {
        public final boolean success;
        public final int exitCode;
        public final boolean timedOut;
        /** Combined stdout and stderr output. */
        public final String output;
        /** User reportable English error message, or {@code null} on success. */
        public final String error;

        public Result(boolean success, int exitCode, boolean timedOut, String output, String error) {
            this.success = success;
            this.exitCode = exitCode;
            this.timedOut = timedOut;
            this.output = output == null ? "" : output;
            this.error = error;
        }

        /** The last {@code maxChars} characters of the combined output. */
        public String tail(int maxChars) {
            if (maxChars <= 0) return "";
            if (output.length() <= maxChars) return output;
            return output.substring(output.length() - maxChars);
        }
    }

    private KiluxTermuxMirrorAptUpdater() {
    }

    /** Runs {@code apt-get update} with the default timeout. */
    public static Result update(File prefixDir) {
        return update(prefixDir, DEFAULT_TIMEOUT_MS);
    }

    /** Runs {@code apt-get update} with an explicit timeout, mainly for tests. */
    public static Result update(File prefixDir, long timeoutMs) {
        if (prefixDir == null) {
            return new Result(false, -1, false, "", "The Termux prefix directory is not available.");
        }

        File binaryDir = new File(prefixDir, "bin");
        File aptGet = new File(binaryDir, "apt-get");
        if (!aptGet.isFile() || !aptGet.canExecute()) {
            return new Result(false, -1, false, "",
                "apt-get was not found in " + binaryDir + ".");
        }

        ProcessBuilder processBuilder = new ProcessBuilder(aptGet.getAbsolutePath(), "update");
        processBuilder.redirectErrorStream(true);
        configureEnvironment(processBuilder.environment(), prefixDir, binaryDir);

        Process process = null;
        CappedOutput output = new CappedOutput(MAX_OUTPUT_BYTES);
        Thread reader = null;
        try {
            process = processBuilder.start();
            final InputStream stdout = process.getInputStream();
            reader = new Thread(() -> copyToEnd(stdout, output), "kilux-apt-get-update");
            reader.setDaemon(true);
            reader.start();

            boolean finished = process.waitFor(Math.max(timeoutMs, 1), TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
                joinQuietly(reader, 1000);
                return new Result(false, -1, true, output.asString(),
                    "apt-get update timed out after " + timeoutMs + " ms.");
            }

            joinQuietly(reader, 5000);
            int exitCode = process.exitValue();
            String captured = output.asString();
            if (exitCode == 0) {
                return new Result(true, 0, false, captured, null);
            }
            return new Result(false, exitCode, false, captured,
                "apt-get update failed with exit code " + exitCode + ".");
        } catch (IOException e) {
            if (process != null) process.destroyForcibly();
            joinQuietly(reader, 1000);
            return new Result(false, -1, false, output.asString(),
                "Could not run apt-get update: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (process != null) process.destroyForcibly();
            joinQuietly(reader, 1000);
            return new Result(false, -1, false, output.asString(),
                "apt-get update was interrupted.");
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
        }
    }

    private static void configureEnvironment(java.util.Map<String, String> environment,
                                             File prefixDir, File binaryDir) {
        File filesDir = prefixDir.getParentFile();
        File homeDir = filesDir != null ? new File(filesDir, "home") : new File(prefixDir, "home");

        String existingPath = System.getenv("PATH");
        String path = binaryDir.getAbsolutePath();
        if (existingPath != null && !existingPath.isEmpty()) path = path + ":" + existingPath;

        environment.put("PREFIX", prefixDir.getAbsolutePath());
        environment.put("HOME", homeDir.getAbsolutePath());
        environment.put("PATH", path);
        environment.put("LD_LIBRARY_PATH", new File(prefixDir, "lib").getAbsolutePath());
        environment.put("TMPDIR", new File(prefixDir, "tmp").getAbsolutePath());
        environment.put("TERM", "xterm-256color");
        environment.put("LANG", Locale.getDefault().toString());
    }

    private static void copyToEnd(InputStream inputStream, CappedOutput output) {
        byte[] buffer = new byte[8192];
        try {
            int read;
            while ((read = inputStream.read(buffer)) != -1) {
                output.write(buffer, 0, read);
            }
        } catch (IOException ignored) {
            // The process was killed or the pipe closed; whatever was captured is kept.
        } finally {
            try {
                inputStream.close();
            } catch (IOException ignored) {
                // Nothing to do.
            }
        }
    }

    private static void joinQuietly(Thread thread, long millis) {
        if (thread == null) return;
        try {
            thread.join(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Keeps the last {@code maxBytes} of a byte stream. */
    static final class CappedOutput {
        private final int maxBytes;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();

        CappedOutput(int maxBytes) {
            this.maxBytes = Math.max(maxBytes, 1);
        }

        synchronized void write(byte[] data, int offset, int length) {
            if (length >= maxBytes) {
                buffer.reset();
                buffer.write(data, offset + length - maxBytes, maxBytes);
                return;
            }
            int overflow = buffer.size() + length - maxBytes;
            if (overflow > 0) {
                byte[] existing = buffer.toByteArray();
                buffer.reset();
                buffer.write(existing, overflow, existing.length - overflow);
            }
            buffer.write(data, offset, length);
        }

        synchronized String asString() {
            return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
        }
    }

}
