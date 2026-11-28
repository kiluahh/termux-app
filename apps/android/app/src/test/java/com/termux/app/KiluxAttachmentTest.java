package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.nio.charset.StandardCharsets;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class KiluxAttachmentTest {

    @Test
    public void payloadCarriesNameAndPathNotFileContents() throws Exception {
        JSONObject body = KiluxClient.turnPayload("看看这个", List.of(
            new KiluxClient.Attachment("note.txt", "/tmp/uploads/1-note.txt")));
        assertEquals("看看这个", body.getString("input"));
        assertEquals(1, body.getJSONArray("attachments").length());
        JSONObject row = body.getJSONArray("attachments").getJSONObject(0);
        assertEquals("note.txt", row.getString("name"));
        assertEquals("/tmp/uploads/1-note.txt", row.getString("path"));
        assertFalse(row.has("content"));
    }

    @Test
    public void payloadOmitsAnEmptyAttachmentList() throws Exception {
        assertFalse(KiluxClient.turnPayload("hi", List.of()).has("attachments"));
    }

    @Test
    public void utf8TextIsAccepted() {
        assertTrue(KiluxAttachmentText.isText("你好\nworld".getBytes(StandardCharsets.UTF_8)));
        assertTrue(KiluxAttachmentText.isText(new byte[0]));
    }

    @Test
    public void binaryAndInvalidUtf8AreRejected() {
        assertFalse(KiluxAttachmentText.isText(new byte[]{1, 0, 2}));
        assertFalse(KiluxAttachmentText.isText(new byte[]{(byte) 0xFF, (byte) 0xFE}));
    }

    @Test
    public void pngAndJpegAreImagesEvenWithoutAMimeType() {
        assertTrue(KiluxAttachmentText.isImage("image/png", "a.bin"));
        assertTrue(KiluxAttachmentText.isImage(null, "photo.JPG"));
        assertFalse(KiluxAttachmentText.isImage("text/plain", "note.txt"));
        assertTrue(KiluxAttachmentText.maxBytes("image/png", "a.png")
            > KiluxAttachmentText.maxBytes("text/plain", "a.txt"));
    }

    @Test
    public void oversizeFilesAreRejectedBeforeUpload() {
        assertFalse(KiluxAttachmentText.tooLarge(KiluxAttachmentText.MAX_BYTES));
        assertTrue(KiluxAttachmentText.tooLarge(KiluxAttachmentText.MAX_BYTES + 1));
    }
}
