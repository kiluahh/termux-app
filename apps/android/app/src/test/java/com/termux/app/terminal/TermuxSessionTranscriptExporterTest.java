package com.termux.app.terminal;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.DocumentsContract;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.shadows.ShadowContentResolver;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/** Exporting the terminal transcript through the system file picker. */
@RunWith(RobolectricTestRunner.class)
public class TermuxSessionTranscriptExporterTest {

    private final Context context = RuntimeEnvironment.getApplication();

    @Test
    public void createDocumentIntentUsesTheSystemCreateDocumentPicker() {
        Intent intent = TermuxSessionTranscriptExporter.createDocumentIntent("session-bash.txt");

        assertEquals(Intent.ACTION_CREATE_DOCUMENT, intent.getAction());
        assertEquals("text/plain", intent.getType());
        assertEquals("session-bash.txt", intent.getStringExtra(Intent.EXTRA_TITLE));
        assertTrue(intent.hasCategory(Intent.CATEGORY_OPENABLE));
    }

    @Test
    public void suggestedFileNameUsesTheSessionName() {
        assertEquals("session-bash.txt",
            TermuxSessionTranscriptExporter.suggestedFileName("bash", null));
        assertEquals("session-my session.txt",
            TermuxSessionTranscriptExporter.suggestedFileName("my session", "user@host: ~"));
    }

    @Test
    public void suggestedFileNameFallsBackToTerminalTitleThenDefault() {
        assertEquals("session-user@host.txt",
            TermuxSessionTranscriptExporter.suggestedFileName("", "user@host"));
        assertEquals("session-untitled.txt",
            TermuxSessionTranscriptExporter.suggestedFileName(null, "   "));
        assertEquals("session-untitled.txt",
            TermuxSessionTranscriptExporter.suggestedFileName(null, null));
    }

    @Test
    public void suggestedFileNameCannotEscapeTheChosenDirectory() {
        assertEquals("session-..-..-etc-passwd.txt",
            TermuxSessionTranscriptExporter.suggestedFileName("../../etc/passwd", null));
        assertEquals("session-a-b-c-d-e.txt",
            TermuxSessionTranscriptExporter.suggestedFileName("a\\b:c*d?e", null));
    }

    @Test
    public void suggestedFileNameNormalizesWhitespaceAndDuplicates() {
        assertEquals("session-bash.txt",
            TermuxSessionTranscriptExporter.suggestedFileName("  bash  ", null));
        // no ".txt.txt"
        assertEquals("session-log.txt",
            TermuxSessionTranscriptExporter.suggestedFileName("log.txt", null));
        assertEquals("session-a-b.txt",
            TermuxSessionTranscriptExporter.suggestedFileName("a\nb", null));
    }

    @Test
    public void suggestedFileNameIsBounded() {
        StringBuilder longName = new StringBuilder();
        for (int i = 0; i < 300; i++) longName.append('x');

        String fileName = TermuxSessionTranscriptExporter.suggestedFileName(longName.toString(), null);

        assertTrue(fileName, fileName.endsWith(".txt"));
        assertTrue(fileName, fileName.length() <= TermuxSessionTranscriptExporter.MAX_FILE_NAME_LENGTH);
    }

    @Test
    public void writeTranscriptWritesTheFullTextToTheChosenUri() throws Exception {
        Uri uri = DocumentsContract.buildDocumentUri("com.example.provider", "doc/1");
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ShadowContentResolver shadowResolver = Shadows.shadowOf(context.getContentResolver());
        shadowResolver.registerOutputStream(uri, output);

        String error = TermuxSessionTranscriptExporter.writeTranscript(
            context.getContentResolver(), uri, "line 1\nline 2\nscrollback\n");

        assertNull(error);
        assertEquals("line 1\nline 2\nscrollback\n",
            new String(output.toByteArray(), StandardCharsets.UTF_8));
    }

    @Test
    public void writeTranscriptReportsErrorsInsteadOfThrowing() {
        assertNotNull("null uri must be reported",
            TermuxSessionTranscriptExporter.writeTranscript(context.getContentResolver(), null, "text"));

        Uri failingUri = DocumentsContract.buildDocumentUri("com.example.provider", "doc/2");
        Shadows.shadowOf(context.getContentResolver()).registerOutputStream(failingUri,
            new java.io.OutputStream() {
                @Override
                public void write(int b) throws java.io.IOException {
                    throw new java.io.IOException("disk full");
                }
            });

        String error = TermuxSessionTranscriptExporter.writeTranscript(
            context.getContentResolver(), failingUri, "text");
        assertNotNull("a failing destination must be reported", error);
        assertTrue(error, error.contains("disk full"));
    }

}
