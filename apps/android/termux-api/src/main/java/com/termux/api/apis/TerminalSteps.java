package com.termux.api.apis;

import java.nio.charset.StandardCharsets;

/**
 * 解析 Agent 通过 stdin 送进来的有序步骤，翻译成写进 pty 的字符串。
 *
 * <p>格式是一串「类型字节 + 4 字节大端长度 + 负载」：
 * <ul>
 *   <li>{@code T}：文本，原样写出（空格、换行、引号都保真）；</li>
 *   <li>{@code K}：按键，负载是逗号分隔的键名（{@code ctrl+c} 这种写法）。</li>
 * </ul>
 *
 * <p>走 stdin 而不是广播 extra，是为了避开命令行/Intent 对空白的切分；
 * 长度前缀则保证文本里出现任何字节都不会打乱分段。
 */
public final class TerminalSteps {

    private static final byte TEXT = 'T';
    private static final byte KEYS = 'K';

    private TerminalSteps() {}

    public static String encode(byte[] body, boolean cursorApp, boolean keypadApp) {
        if (body == null) return "";
        StringBuilder out = new StringBuilder();
        int offset = 0;
        while (offset < body.length) {
            int type = body[offset++] & 0xff;
            if (offset + 4 > body.length) {
                throw new IllegalArgumentException("truncated step header");
            }
            int length = ((body[offset] & 0xff) << 24)
                | ((body[offset + 1] & 0xff) << 16)
                | ((body[offset + 2] & 0xff) << 8)
                | (body[offset + 3] & 0xff);
            offset += 4;
            if (length < 0 || offset + length > body.length) {
                throw new IllegalArgumentException("truncated step body");
            }
            String payload = new String(body, offset, length, StandardCharsets.UTF_8);
            offset += length;

            if (type == TEXT) {
                out.append(payload);
            } else if (type == KEYS) {
                out.append(TerminalInput.encode(null, payload.split(",", -1), cursorApp, keypadApp));
            } else {
                throw new IllegalArgumentException("unknown step type '" + (char) type + "'");
            }
        }
        return out.toString();
    }
}
