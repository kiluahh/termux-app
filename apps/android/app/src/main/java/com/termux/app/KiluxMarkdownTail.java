package com.termux.app;

/**
 * 流式正文的尾部修复：只处理“还没收到闭合符”的行内标记。
 *
 * <p>规则（只作用于 streaming 文本，结束后必须传原文）：
 * 奇数个 ** / ~~ / 单反引号 → 末尾补一个闭合符；
 * 末尾未成链接的 [label → 从 [ 起截断；
 * 末尾 [label](url 缺右括号 → 补 )；
 * 未闭合 ``` 围栏原样保留（代码块渐进显示）；
 * 修复只发生在最后一个已闭合围栏之后，绝不改写代码块内容。
 * 不处理单星号斜体与三重强调（渲染器本就不支持，避免误判）。
 */
final class KiluxMarkdownTail {

    private KiluxMarkdownTail() {
    }

    static String repair(String text) {
        if (text == null || text.isEmpty()) return "";
        int safeStart = lastClosedFenceEnd(text);
        String head = safeStart <= 0 ? "" : text.substring(0, safeStart);
        String tail = text.substring(Math.max(0, safeStart));
        if (hasOpenFence(tail)) return text;
        return head + repairInline(tail);
    }

    private static String repairInline(String text) {
        int bold = 0;
        int strike = 0;
        boolean inCode = false;
        for (int index = 0; index < text.length(); index += 1) {
            char current = text.charAt(index);
            if (current == '`') {
                inCode = !inCode;
                continue;
            }
            if (inCode) continue;
            if (current == '*' && index + 1 < text.length() && text.charAt(index + 1) == '*') {
                bold ^= 1;
                index += 1;
            } else if (current == '~' && index + 1 < text.length()
                && text.charAt(index + 1) == '~') {
                strike ^= 1;
                index += 1;
            }
        }

        StringBuilder out = new StringBuilder(text);
        int lastOpen = text.lastIndexOf('[');
        int lastLink = text.lastIndexOf("](");
        int lastClose = text.lastIndexOf(')');
        if (lastOpen >= 0 && lastOpen > lastClose && lastLink <= lastOpen) {
            out.setLength(lastOpen);
        } else if (lastLink > lastClose) {
            out.append(')');
        }
        if (inCode) out.append('`');
        if (bold == 1) out.append("**");
        if (strike == 1) out.append("~~");
        return out.toString();
    }

    /** 最后一个已闭合围栏的结束位置（闭合行含换行）；没有闭合围栏返回 0。 */
    private static int lastClosedFenceEnd(String text) {
        boolean open = false;
        int end = 0;
        int start = 0;
        while (start <= text.length()) {
            int lineEnd = text.indexOf('\n', start);
            if (lineEnd < 0) lineEnd = text.length();
            if (text.substring(start, lineEnd).trim().startsWith("```")) {
                open = !open;
                if (!open) end = Math.min(text.length(), lineEnd + 1);
            }
            if (lineEnd == text.length()) break;
            start = lineEnd + 1;
        }
        return end;
    }

    /** 末尾是否存在未闭合的 ``` 围栏（行首起算）。 */
    static boolean hasOpenFence(String text) {
        boolean open = false;
        int start = 0;
        while (start <= text.length()) {
            int end = text.indexOf('\n', start);
            if (end < 0) end = text.length();
            if (text.substring(start, end).trim().startsWith("```")) open = !open;
            if (end == text.length()) break;
            start = end + 1;
        }
        return open;
    }
}
