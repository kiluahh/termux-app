package com.termux.app.terminal;

import android.content.ContentResolver;
import android.content.Intent;
import android.net.Uri;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Exports a terminal session transcript through the system document picker.
 *
 * <p>The picker is {@link Intent#ACTION_CREATE_DOCUMENT} (available since API 19), so the user
 * chooses the destination file through the Storage Access Framework and no storage permission is
 * needed. The file name is derived from the session name; the actual write happens in
 * {@link #writeTranscript} and returns an error message instead of throwing.
 */
public final class TermuxSessionTranscriptExporter {

    /** Request code used by {@code TermuxActivity} for {@link Intent#ACTION_CREATE_DOCUMENT}. */
    public static final int REQUEST_CODE_EXPORT_TRANSCRIPT = 1001;

    public static final String DEFAULT_FILE_NAME = "session-untitled.txt";
    public static final int MAX_FILE_NAME_LENGTH = 80;

    private static final String FILE_NAME_PREFIX = "session-";
    private static final String FILE_NAME_SUFFIX = ".txt";
    private static final int MAX_NAME_PART_LENGTH =
        MAX_FILE_NAME_LENGTH - FILE_NAME_PREFIX.length() - FILE_NAME_SUFFIX.length();

    /** Characters that are not usable in a document file name on the supported storage backends. */
    private static final Pattern ILLEGAL_FILE_NAME_CHARS =
        Pattern.compile("[\\\\/:*?\"<>|\\p{Cntrl}]");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private TermuxSessionTranscriptExporter() {
    }

    /** Intent that asks the system file picker where the transcript should be written. */
    public static Intent createDocumentIntent(String fileName) {
        String suggestedName = fileName != null && !fileName.trim().isEmpty()
            ? fileName : DEFAULT_FILE_NAME;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_TITLE, suggestedName);
        return intent;
    }

    /**
     * Builds a safe, user recognizable file name like {@code session-bash.txt} from the session
     * name and, when the session has no name, from the terminal title.
     */
    public static String suggestedFileName(String sessionName, String terminalTitle) {
        String base = firstNonBlank(sessionName, terminalTitle);

        if (base == null) {
            return FILE_NAME_PREFIX + "untitled" + FILE_NAME_SUFFIX;
        }

        base = base.trim();
        if (base.toLowerCase(Locale.US).endsWith(FILE_NAME_SUFFIX)) {
            base = base.substring(0, base.length() - FILE_NAME_SUFFIX.length());
        }
        base = ILLEGAL_FILE_NAME_CHARS.matcher(base).replaceAll("-");
        base = WHITESPACE.matcher(base).replaceAll(" ");
        base = trimEdges(base);

        if (base.isEmpty() || base.equals(".") || base.equals("..")) {
            base = "untitled";
        }
        if (base.length() > MAX_NAME_PART_LENGTH) {
            base = trimEdges(base.substring(0, MAX_NAME_PART_LENGTH));
            if (base.isEmpty()) base = "untitled";
        }

        return FILE_NAME_PREFIX + base + FILE_NAME_SUFFIX;
    }

    /**
     * Writes {@code transcript} to the document {@code uri}.
     *
     * @return {@code null} on success, or a user reportable English error message on failure.
     */
    public static String writeTranscript(ContentResolver contentResolver, Uri uri, String transcript) {
        if (contentResolver == null) return "No content resolver available.";
        if (uri == null) return "No destination file was selected.";
        if (transcript == null) return "The terminal transcript is not available.";

        OutputStream output = null;
        try {
            output = contentResolver.openOutputStream(uri);
            if (output == null) return "Could not open the selected file for writing.";
            output.write(transcript.getBytes(StandardCharsets.UTF_8));
            output.flush();
            return null;
        } catch (IOException e) {
            return "Could not write the transcript: " + e.getMessage();
        } catch (SecurityException e) {
            return "No permission to write the selected file: " + e.getMessage();
        } finally {
            if (output != null) {
                try {
                    output.close();
                } catch (IOException ignored) {
                    // The write above already succeeded or failed; closing is best effort.
                }
            }
        }
    }

    private static String firstNonBlank(String first, String second) {
        if (first != null && !first.trim().isEmpty()) return first;
        if (second != null && !second.trim().isEmpty()) return second;
        return null;
    }

    private static String trimEdges(String value) {
        int start = 0;
        int end = value.length();
        while (start < end && (value.charAt(start) == ' ' || value.charAt(start) == '-')) start++;
        while (end > start && (value.charAt(end - 1) == ' ' || value.charAt(end - 1) == '-')) end--;
        return value.substring(start, end);
    }

}
