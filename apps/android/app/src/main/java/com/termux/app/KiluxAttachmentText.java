package com.termux.app;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * 附件是否能作为文本发送。二进制文件（图片、压缩包、APK）没有可读文本，
 * 直接塞进对话只会浪费上下文；在选文件时就拒绝，而不是发出去再让模型猜。
 */
final class KiluxAttachmentText {

    /** 与内核的 MAX_ATTACHMENT_BYTES / MAX_IMAGE_BYTES 保持一致。 */
    static final int MAX_BYTES = 512 * 1024;
    static final int MAX_IMAGE_BYTES = 4 * 1024 * 1024;
    static final int MAX_FILE_BYTES = 50 * 1024 * 1024;

    private KiluxAttachmentText() {
    }

    static boolean tooLarge(int size) {
        return size > MAX_BYTES;
    }

    static int maxBytes(String mime, String name) {
        return isImage(mime, name) ? MAX_IMAGE_BYTES : MAX_BYTES;
    }

    /** DSH 支持的四种内联图片格式；其余格式按普通文件处理。 */
    static boolean isImage(String mime, String name) {
        String type = mime == null ? "" : mime.trim().toLowerCase(java.util.Locale.ROOT);
        String lower = name == null ? "" : name.toLowerCase(java.util.Locale.ROOT);
        return type.equals("image/png") || type.equals("image/jpeg")
            || type.equals("image/webp") || type.equals("image/gif")
            || lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
            || lower.endsWith(".webp") || lower.endsWith(".gif");
    }

    static boolean isText(byte[] bytes) {
        if (bytes == null) return false;
        for (byte value : bytes) {
            if (value == 0) return false;
        }
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            decoder.decode(ByteBuffer.wrap(bytes));
            return true;
        } catch (CharacterCodingException error) {
            return false;
        }
    }
}
