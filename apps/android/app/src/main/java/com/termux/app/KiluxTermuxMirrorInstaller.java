package com.termux.app;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Applies a {@link KiluxTermuxMirror} to the Termux APT configuration.
 *
 * <p>{@code $PREFIX/etc/apt/sources.list} and every {@code $PREFIX/etc/apt/sources.list.d/*.list}
 * file are rewritten with a temporary file + rename, so an interrupted write never leaves a
 * half-written sources file behind. The previous contents are kept in memory and restored if any
 * of the renames fails. All failure modes are reported through {@link Result#errors}; nothing is
 * swallowed silently.
 */
public final class KiluxTermuxMirrorInstaller {

    /** Suffix of the temporary files used for the atomic-ish write. */
    public static final String TEMP_FILE_SUFFIX = ".kilux-tmp";

    /** Outcome of a mirror switch. */
    public static final class Result {
        public final boolean success;
        /** The rewritten {@code sources.list} file, or {@code null} on early validation failure. */
        public final File sourcesList;
        /** The {@code sources.list.d/*.list} files that were actually rewritten. */
        public final List<File> rewrittenExtraFiles;
        /** User reportable error messages. Empty on success. */
        public final List<String> errors;
        /** Whether the previous sources were restored after a failed switch. */
        public final boolean restoredPreviousSources;

        private Result(boolean success, File sourcesList, List<File> rewrittenExtraFiles,
                       List<String> errors, boolean restoredPreviousSources) {
            this.success = success;
            this.sourcesList = sourcesList;
            this.rewrittenExtraFiles = Collections.unmodifiableList(new ArrayList<>(rewrittenExtraFiles));
            this.errors = Collections.unmodifiableList(new ArrayList<>(errors));
            this.restoredPreviousSources = restoredPreviousSources;
        }

        private static Result failure(File sourcesList, List<String> errors, boolean restored) {
            return new Result(false, sourcesList, Collections.<File>emptyList(), errors, restored);
        }
    }

    private KiluxTermuxMirrorInstaller() {
    }

    /** Detects the mirror currently configured in {@code $PREFIX/etc/apt/sources.list}. */
    public static KiluxTermuxMirror detectCurrentMirror(File prefixDir) {
        return KiluxTermuxMirrors.forMainUrl(detectCurrentMainUrl(prefixDir));
    }

    /** Returns the {@code termux-main} URL currently configured, or {@code null}. */
    public static String detectCurrentMainUrl(File prefixDir) {
        File sourcesList = sourcesListFile(prefixDir);
        if (sourcesList == null) return null;
        try {
            return KiluxTermuxSourcesRewriter.currentMainUrl(readIfRegularFile(sourcesList));
        } catch (IOException e) {
            return null;
        }
    }

    public static File sourcesListFile(File prefixDir) {
        if (prefixDir == null) return null;
        return new File(new File(prefixDir, "etc/apt"), "sources.list");
    }

    /**
     * Rewrites the APT sources to {@code mirror}.
     *
     * @param prefixDir the Termux prefix directory ({@code $PREFIX}), normally
     *                  {@code /data/data/com.termux/files/usr}.
     */
    public static Result apply(File prefixDir, KiluxTermuxMirror mirror) {
        List<String> errors = new ArrayList<>();

        if (prefixDir == null || !prefixDir.isDirectory()) {
            errors.add("Termux prefix directory not found: " + prefixDir);
            return Result.failure(null, errors, false);
        }
        if (mirror == null || !isHttpUrl(mirror.mainUrl)) {
            errors.add("Invalid mirror URL: " + (mirror != null ? mirror.mainUrl : null));
            return Result.failure(sourcesListFile(prefixDir), errors, false);
        }

        File sourcesList = sourcesListFile(prefixDir);
        String originalMain;
        try {
            originalMain = readIfRegularFile(sourcesList);
        } catch (IOException e) {
            errors.add("Could not read " + sourcesList + ": " + e.getMessage());
            return Result.failure(sourcesList, errors, false);
        }

        Map<File, String> originals = new LinkedHashMap<>();
        Map<File, String> rewritten = new LinkedHashMap<>();

        originals.put(sourcesList, originalMain);
        rewritten.put(sourcesList, KiluxTermuxSourcesRewriter.rewriteSources(originalMain, mirror));

        List<File> extraSourceFiles = listExtraSourceFiles(prefixDir);
        for (File extraSourceFile : extraSourceFiles) {
            String original;
            try {
                original = readIfRegularFile(extraSourceFile);
            } catch (IOException e) {
                errors.add("Could not read " + extraSourceFile + ": " + e.getMessage());
                return Result.failure(sourcesList, errors, false);
            }
            if (original == null) continue;
            String newContent = KiluxTermuxSourcesRewriter.rewriteSources(original, mirror);
            if (!newContent.equals(original)) {
                originals.put(extraSourceFile, original);
                rewritten.put(extraSourceFile, newContent);
            }
        }

        List<File> written = new ArrayList<>();
        for (Map.Entry<File, String> entry : rewritten.entrySet()) {
            try {
                writeAtomically(entry.getKey(), entry.getValue());
                written.add(entry.getKey());
            } catch (IOException e) {
                errors.add("Could not write " + entry.getKey() + ": " + e.getMessage());
                boolean restored = restorePreviousContents(originals, written, errors);
                return Result.failure(sourcesList, errors, restored);
            }
        }

        List<File> rewrittenExtraFiles = new ArrayList<>();
        for (File file : written) {
            if (!file.equals(sourcesList)) rewrittenExtraFiles.add(file);
        }
        return new Result(true, sourcesList, rewrittenExtraFiles, errors, false);
    }

    private static boolean restorePreviousContents(Map<File, String> originals,
                                                   List<File> written, List<String> errors) {
        boolean allRestored = true;
        for (File file : written) {
            String original = originals.get(file);
            try {
                if (original == null) {
                    if (file.exists() && !file.delete()) {
                        throw new IOException("could not delete newly created file");
                    }
                } else {
                    writeAtomically(file, original);
                }
            } catch (IOException e) {
                allRestored = false;
                errors.add("Could not restore " + file + ": " + e.getMessage());
            }
        }
        return allRestored;
    }

    private static void writeAtomically(File target, String content) throws IOException {
        File parent = target.getParentFile();
        if (parent == null) throw new IOException("No parent directory");
        if (!parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("Could not create directory " + parent);
        }

        File temp = new File(parent, target.getName() + TEMP_FILE_SUFFIX);
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(temp);
            out.write(content.getBytes(StandardCharsets.UTF_8));
            out.flush();
            out.getFD().sync();
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (IOException ignored) {
                    // The write already succeeded or failed above; closing is best effort.
                }
            }
        }

        // On Android/Linux rename(2) replaces the target atomically when both paths are on the
        // same filesystem, which is guaranteed here because the temp file is in the same directory.
        if (!temp.renameTo(target)) {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
            throw new IOException("Could not replace the file");
        }
    }

    private static List<File> listExtraSourceFiles(File prefixDir) {
        File extraDir = new File(new File(prefixDir, "etc/apt"), "sources.list.d");
        File[] files = extraDir.listFiles((dir, name) -> name.endsWith(".list"));
        if (files == null) return Collections.emptyList();
        Arrays.sort(files);
        return Arrays.asList(files);
    }

    private static String readIfRegularFile(File file) throws IOException {
        if (!file.exists()) return null;
        if (!file.isFile()) throw new IOException("not a regular file");
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[(int) Math.min(file.length(), 1024 * 1024)];
            int length = 0;
            int read;
            while (length < buffer.length && (read = in.read(buffer, length, buffer.length - length)) != -1) {
                length += read;
            }
            return new String(buffer, 0, length, StandardCharsets.UTF_8);
        }
    }

    private static boolean isHttpUrl(String url) {
        return url != null && (url.startsWith("https://") || url.startsWith("http://"));
    }

}
