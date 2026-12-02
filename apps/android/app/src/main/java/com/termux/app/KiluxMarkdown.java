package com.termux.app;

import android.graphics.Color;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.text.style.UnderlineSpan;

import com.termux.R;

import java.util.ArrayList;
import java.util.List;

/**
 * 轻量 Markdown：把整段文本切成「块」，每块由界面用独立视图渲染。
 *
 * <p>块的种类与间距全部照 DSH 的 {@code ui-primitives/src/markdown/MarkdownText.module.css}：
 * 正文 14/24、h1 21/30、h2 19/28、h3 18/26、h4 14/24(600)；段落上下 16、
 * 列表左缩进 18 且项间 6、引用左框 2px + 左内边距 14、分割线 0.5px 上下 32。
 * 行内只处理 DSH 也支持的几种：代码、加粗、斜体、链接。
 */
final class KiluxMarkdown {

    enum Kind { HEADING, PARAGRAPH, LIST, QUOTE, RULE, CODE, TABLE }

    /** 一个渲染块。`level` 只对标题有意义，`ordered`/`index` 只对列表有意义。 */
    static final class Block {
        Kind kind;
        String text = "";
        int level;
        boolean ordered;
        int index;
        /** 列表嵌套层级（0 起），以及任务项的勾选状态。 */
        int depth;
        boolean task;
        boolean checked;
        /** 引用嵌套层级。 */
        int quoteDepth = 1;
        String language = "";
        List<String[]> rows;
        /** 表格每列对齐：-1 左、0 中、1 右。 */
        int[] align;
        /** 代码围栏还没等到闭合行：渲染层据此隐藏复制按钮。 */
        boolean open;
    }

    private static final int CODE_BG = Color.parseColor("#EFF1F4");
    /** DSH 的 --dsw-alias-link（deepseek-450）。 */
    private static final int LINK = Color.parseColor("#5686FE");

    private KiluxMarkdown() {
    }

    /** 按块切分；空行只作为段落边界。 */
    static List<Block> blocks(String markdown) {
        List<Block> out = new ArrayList<>();
        StringBuilder paragraph = new StringBuilder();
        StringBuilder code = new StringBuilder();
        StringBuilder quote = new StringBuilder();
        List<String[]> table = new ArrayList<>();
        int[] pendingAlign = null;
        String language = "";
        boolean inFence = false;

        int quoteDepth = 1;
        for (String line : markdown.split("\n", -1)) {
            String trimmed = line.trim();

            if (inFence) {
                if (trimmed.startsWith("```")) {
                    out.add(codeBlock(code.toString(), language, false));
                    code.setLength(0);
                    language = "";
                    inFence = false;
                } else {
                    if (code.length() > 0) code.append('\n');
                    code.append(line);
                }
                continue;
            }

            // 表格：连续的 | ... | 行归成一块。
            if (trimmed.startsWith("|")) {
                flushParagraph(out, paragraph);
                flushQuote(out, quote, quoteDepth);
                if (trimmed.matches("^\\|[\\s:|-]+\\|$")) {
                    if (!table.isEmpty()) {
                        String[] spec = trimmed.substring(1, trimmed.length() - 1).split("\\|");
                        int[] align = new int[spec.length];
                        for (int index = 0; index < spec.length; index += 1) {
                            String cell = spec[index].trim();
                            boolean left = cell.startsWith(":");
                            boolean right = cell.endsWith(":");
                            align[index] = left && right ? 0 : right ? 1 : -1;
                        }
                        pendingAlign = align;
                    }
                    continue;
                }
                String inner = trimmed.substring(1, Math.max(1, trimmed.length() - 1));
                String[] cells = inner.split("\\|");
                for (int index = 0; index < cells.length; index += 1) cells[index] = cells[index].trim();
                table.add(cells);
                continue;
            }
            if (!table.isEmpty()) {
                Block block = new Block();
                block.kind = Kind.TABLE;
                block.rows = table;
                block.align = pendingAlign;
                out.add(block);
                table = new ArrayList<>();
                pendingAlign = null;
            }

            if (trimmed.startsWith("```")) {
                flushParagraph(out, paragraph);
                flushQuote(out, quote, quoteDepth);
                language = trimmed.substring(3).trim();
                inFence = true;
                continue;
            }
            if (trimmed.isEmpty()) {
                flushParagraph(out, paragraph);
                flushQuote(out, quote, quoteDepth);
                continue;
            }
            if (trimmed.matches("^#{1,6}\\s+.*")) {
                flushParagraph(out, paragraph);
                flushQuote(out, quote, quoteDepth);
                int level = 0;
                while (level < trimmed.length() && trimmed.charAt(level) == '#') level += 1;
                Block block = new Block();
                block.kind = Kind.HEADING;
                block.level = Math.min(level, 4);
                block.text = trimmed.substring(level).trim();
                out.add(block);
                continue;
            }
            if (trimmed.matches("^(-{3,}|\\*{3,}|_{3,})$")) {
                flushParagraph(out, paragraph);
                flushQuote(out, quote, quoteDepth);
                Block block = new Block();
                block.kind = Kind.RULE;
                out.add(block);
                continue;
            }
            if (trimmed.startsWith(">")) {
                flushParagraph(out, paragraph);
                int depth = 0;
                String body = trimmed;
                while (body.trim().startsWith(">")) {
                    depth += 1;
                    body = body.trim().replaceFirst("^>\\s?", "");
                }
                // 每行引用单独成块，层级决定竖条数量（DSH 的嵌套引用）。
                if (!body.trim().isEmpty()) {
                    Block block = new Block();
                    block.kind = Kind.QUOTE;
                    block.text = body;
                    block.quoteDepth = depth;
                    out.add(block);
                }
                continue;
            }
            if (trimmed.matches("^[-*+]\\s+.*") || trimmed.matches("^\\d+[.)]\\s+.*")) {
                flushParagraph(out, paragraph);
                flushQuote(out, quote, quoteDepth);
                Block block = new Block();
                block.kind = Kind.LIST;
                // 每两个空格算一层，和 DSH 的列表缩进一致。
                int indent = line.indexOf(trimmed);
                block.depth = Math.min(3, indent / 2);
                boolean ordered = trimmed.matches("^\\d+[.)]\\s+.*");
                block.ordered = ordered;
                String body;
                if (ordered) {
                    int space = trimmed.indexOf(' ');
                    block.index = Integer.parseInt(trimmed.substring(0, space).replaceAll("[.)]", ""));
                    body = trimmed.substring(space + 1);
                } else {
                    body = trimmed.substring(2);
                }
                // 任务项：`- [ ]` / `- [x]`
                if (body.matches("^\\[[ xX]\\]\\s+.*")) {
                    block.task = true;
                    block.checked = !body.trim().substring(1, 2).equals(" ");
                    body = body.replaceFirst("^\\[[ xX]\\]\\s+", "");
                }
                block.text = body;
                out.add(block);
                continue;
            }
            flushQuote(out, quote, quoteDepth);
            if (paragraph.length() > 0) paragraph.append('\n');
            paragraph.append(trimmed);
        }

        if (inFence && code.length() > 0) out.add(codeBlock(code.toString(), language, true));
        if (!table.isEmpty()) {
            Block block = new Block();
            block.kind = Kind.TABLE;
            block.rows = table;
            block.align = pendingAlign;
            out.add(block);
        }
        flushQuote(out, quote, quoteDepth);
        flushParagraph(out, paragraph);
        return out;
    }

    private static Block codeBlock(String text, String language, boolean open) {
        Block block = new Block();
        block.kind = Kind.CODE;
        block.text = text;
        block.language = language;
        block.open = open;
        return block;
    }

    private static void flushParagraph(List<Block> out, StringBuilder paragraph) {
        if (paragraph.length() == 0) return;
        Block block = new Block();
        block.kind = Kind.PARAGRAPH;
        block.text = paragraph.toString();
        out.add(block);
        paragraph.setLength(0);
    }

    private static void flushQuote(List<Block> out, StringBuilder quote, int depth) {
        if (quote.length() == 0) return;
        Block block = new Block();
        block.kind = Kind.QUOTE;
        block.text = quote.toString();
        block.quoteDepth = Math.max(1, depth);
        out.add(block);
        quote.setLength(0);
    }

    /** 行内样式：`code`、**加粗**、*斜体*、[文字](链接)。 */
    /** 转义字符先换成占位符（U+E000 起），渲染完再还原。 */
    private static String protectEscapes(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int index = 0; index < text.length(); index += 1) {
            char current = text.charAt(index);
            if (current == '\\' && index + 1 < text.length()
                && "\\`*_[]()#+-.!".indexOf(text.charAt(index + 1)) >= 0) {
                out.append((char) (0xE000 + text.charAt(index + 1)));
                index += 1;
            } else {
                out.append(current);
            }
        }
        return out.toString();
    }

    private static void restoreEscapes(SpannableStringBuilder text) {
        for (int index = 0; index < text.length(); index += 1) {
            char current = text.charAt(index);
            if (current >= 0xE000 && current <= 0xE07F) {
                text.replace(index, index + 1, String.valueOf((char) (current - 0xE000)));
            }
        }
    }

    static CharSequence render(String text) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        String source = protectEscapes(text);
        int index = 0;
        while (index < source.length()) {
            int tick = source.indexOf('`', index);
            int bold = source.indexOf("**", index);
            int italic = source.indexOf('*', index);
            if (italic >= 0 && bold >= 0 && italic == bold) {
                italic = source.indexOf('*', italic + 2);
            }
            int link = source.indexOf('[', index);
            int strike = source.indexOf("~~", index);
            int url = nextUrlStart(source, index);
            int next = minIndex(tick,
                minIndex(bold, minIndex(italic, minIndex(link, minIndex(strike, url)))));
            if (next < 0) {
                out.append(source.substring(index));
                break;
            }
            if (next > index) out.append(source.substring(index, next));
            if (next == strike) {
                int close = source.indexOf("~~", next + 2);
                if (close < 0) {
                    out.append(source.substring(next));
                    break;
                }
                int start = out.length();
                out.append(source, next + 2, close);
                out.setSpan(new android.text.style.StrikethroughSpan(), start, out.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                index = close + 2;
            } else if (next == link) {
                int close = source.indexOf("](", next);
                int end = close < 0 ? -1 : source.indexOf(')', close);
                if (close < 0 || end < 0) {
                    out.append(source.substring(next));
                    break;
                }
                int start = out.length();
                out.append(source, next + 1, close);
                out.setSpan(new ForegroundColorSpan(LINK), start, out.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new StyleSpan(Typeface.BOLD), start, out.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                index = end + 1;
            } else if (next == url) {
                int end = urlEnd(source, next);
                int start = out.length();
                out.append(source, next, end);
                out.setSpan(new ForegroundColorSpan(LINK), start, out.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new StyleSpan(Typeface.BOLD), start, out.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                index = end;
            } else if (next == tick) {
                int close = source.indexOf('`', next + 1);
                if (close < 0) {
                    out.append(source.substring(next));
                    break;
                }
                out.append('\u2009');
                int start = out.length();
                out.append(source, next + 1, close);
                out.setSpan(new TypefaceSpan("monospace"), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new KiluxRoundedBackgroundSpan(CODE_BG, Color.parseColor("#0F1115"),
                    4f * 2.75f, 3f * 2.75f), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new ForegroundColorSpan(Color.parseColor("#0F1115")), start, out.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.append('\u2009');
                index = close + 1;
            } else if (next == bold) {
                int close = source.indexOf("**", next + 2);
                if (close < 0) {
                    out.append(source.substring(next));
                    break;
                }
                int start = out.length();
                out.append(source, next + 2, close);
                out.setSpan(new StyleSpan(Typeface.BOLD), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                index = close + 2;
            } else {
                int close = source.indexOf('*', next + 1);
                if (close < 0) {
                    out.append(source.substring(next));
                    break;
                }
                int start = out.length();
                out.append(source, next + 1, close);
                out.setSpan(new StyleSpan(Typeface.ITALIC), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                index = close + 1;
            }
        }
        restoreEscapes(out);
        return out;
    }

    /**
     * 正文引用的网址，按首次出现排序并去重：裸网址 + `[文字](链接)` 的目标。
     * 围栏代码块和行内代码里的网址是示例，不算引用。
     */
    static List<String> links(String markdown) {
        List<String> out = new ArrayList<>();
        String source = withoutFences(markdown);
        int index = 0;
        while (index < source.length()) {
            int url = nextUrlStart(source, index);
            int link = source.indexOf('[', index);
            int tick = source.indexOf('`', index);
            int next = minIndex(url, minIndex(link, tick));
            if (next < 0) break;
            if (next == tick) {
                int close = source.indexOf('`', next + 1);
                if (close < 0) break;
                index = close + 1;
                continue;
            }
            if (next == url) {
                int end = urlEnd(source, next);
                addLink(out, source.substring(next, end));
                index = end;
                continue;
            }
            int close = source.indexOf("](", next);
            int end = close < 0 ? -1 : source.indexOf(')', close);
            if (close < 0 || end < 0) {
                index = next + 1;
                continue;
            }
            addLink(out, source.substring(close + 2, end).trim());
            index = end + 1;
        }
        return out;
    }

    /** 去掉围栏代码块，行号与换行保留，免得后面的定位错位。 */
    private static String withoutFences(String markdown) {
        StringBuilder out = new StringBuilder();
        boolean inFence = false;
        for (String line : markdown.split("\n", -1)) {
            if (line.trim().startsWith("```")) {
                inFence = !inFence;
                out.append('\n');
                continue;
            }
            if (!inFence) out.append(line);
            out.append('\n');
        }
        return out.toString();
    }

    private static void addLink(List<String> out, String url) {
        if (url == null || url.isEmpty()) return;
        if (!url.startsWith("http://") && !url.startsWith("https://")) return;
        if (out.contains(url)) return;
        out.add(url);
    }

    /** 裸网址（`http://` / `https://`）的起点；没有就返回 -1。 */
    private static int nextUrlStart(String source, int from) {
        return minIndex(source.indexOf("http://", from), source.indexOf("https://", from));
    }

    /**
     * 网址的结尾：遇到空白或成对符号就停，再把句末标点退回去——
     * `见 https://example.com/x.` 里的句号属于句子。
     */
    private static int urlEnd(String source, int start) {
        int end = start;
        while (end < source.length()) {
            char current = source.charAt(end);
            if (Character.isWhitespace(current) || current == '<' || current == '>'
                || current == '"' || current == '\''
                || URL_STOP_PUNCTUATION.indexOf(current) >= 0) break;
            end += 1;
        }
        while (end > start && TRAILING_URL_PUNCTUATION.indexOf(source.charAt(end - 1)) >= 0) {
            end -= 1;
        }
        return end;
    }

    /** 中文排版里网址后面常常不留空格，标点也得当成网址的终点。 */
    private static final String URL_STOP_PUNCTUATION = "。，！？；：、（）【】《》「」『』“”‘’…—";

    private static final String TRAILING_URL_PUNCTUATION = ".,;:!?)]}'\u3002\uff0c\uff01\uff1f\uff1b\uff1a\uff09\u3001\u300b\u3011\u201d\u2019";

    private static int minIndex(int left, int right) {
        if (left < 0) return right;
        if (right < 0) return left;
        return Math.min(left, right);
    }

    /** 供状态行等处显示纯文本：去掉行内标记。 */
    static String plain(String text) {
        return render(text).toString();
    }
}
