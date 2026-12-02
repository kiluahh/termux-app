package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.text.Spanned;
import android.text.style.ForegroundColorSpan;

import java.util.List;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)

public class KiluxMarkdownTest {

    @Test
    public void marks_unclosed_fence_open() {
        List<KiluxMarkdown.Block> blocks = KiluxMarkdown.blocks("```java\nint a = 1;");
        assertTrue(blocks.get(blocks.size() - 1).open);
    }

    @Test
    public void closed_fence_is_not_open() {
        List<KiluxMarkdown.Block> blocks = KiluxMarkdown.blocks("```java\nint a = 1;\n```");
        assertFalse(blocks.get(0).open);
    }

    /** 裸网址要按链接着色，而不是原样输出。 */
    @Test
    public void bare_url_is_rendered_as_a_link() {
        CharSequence out = KiluxMarkdown.render("文档在 https://example.com/guide?a=1 这里");
        assertEquals("文档在 https://example.com/guide?a=1 这里", out.toString());
        assertEquals("https://example.com/guide?a=1", onlyLink((Spanned) out));
    }

    /** 句末标点属于句子，不属于网址。 */
    @Test
    public void trailing_punctuation_stays_out_of_the_url() {
        CharSequence out = KiluxMarkdown.render("见 https://example.com/x. 还有别的");
        assertEquals("见 https://example.com/x. 还有别的", out.toString());
        assertEquals("https://example.com/x", onlyLink((Spanned) out));
    }

    /** 中文句号紧贴网址时同样不能吞进去。 */
    @Test
    public void chinese_punctuation_stays_out_of_the_url() {
        CharSequence out = KiluxMarkdown.render("打开 https://example.com/路径。然后");
        assertEquals("打开 https://example.com/路径。然后", out.toString());
        assertEquals("https://example.com/路径", onlyLink((Spanned) out));
    }

    /** 普通文字不该被标成链接。 */
    @Test
    public void plain_text_has_no_link_span() {
        Spanned out = (Spanned) KiluxMarkdown.render("这里没有网址");
        assertEquals(0, out.getSpans(0, out.length(), ForegroundColorSpan.class).length);
    }

    /** 正文里的网址按出现顺序收集，供末尾的引用卡片使用。 */
    @Test
    public void links_collects_bare_urls_in_order() {
        java.util.List<String> links = KiluxMarkdown.links(
            "先看 https://a.example.com/x 再看 https://b.example.com/y。");
        assertEquals(java.util.Arrays.asList(
            "https://a.example.com/x", "https://b.example.com/y"), links);
    }

    /** `[文字](链接)` 只收链接目标。 */
    @Test
    public void links_collects_markdown_link_targets() {
        assertEquals(java.util.Collections.singletonList("https://example.com/doc"),
            KiluxMarkdown.links("参考 [这篇文档](https://example.com/doc) 即可"));
    }

    /** 同一个网址多次出现只留一次，顺序按首次出现。 */
    @Test
    public void links_deduplicates() {
        assertEquals(java.util.Collections.singletonList("https://example.com/a"),
            KiluxMarkdown.links("https://example.com/a 和 [再次](https://example.com/a)"));
    }

    /** 代码块里的网址是示例，不算引用。 */
    @Test
    public void links_skips_fenced_code() {
        assertEquals(java.util.Collections.singletonList("https://real.example.com"),
            KiluxMarkdown.links("```\ncurl https://example.com/demo\n```\nhttps://real.example.com"));
    }

    /** 行内代码同理。 */
    @Test
    public void links_skips_inline_code() {
        assertEquals(java.util.Collections.emptyList(), KiluxMarkdown.links("命令是 `curl https://example.com/demo`"));
    }

    /** 非 http(s) 链接目标不进引用列表。 */
    @Test
    public void links_ignores_non_http_targets() {
        assertEquals(java.util.Collections.emptyList(), KiluxMarkdown.links("[写信](mailto:a@b.c)"));
    }

    private static String onlyLink(Spanned text) {
        ForegroundColorSpan[] spans = text.getSpans(0, text.length(), ForegroundColorSpan.class);
        assertEquals(1, spans.length);
        return text.subSequence(text.getSpanStart(spans[0]), text.getSpanEnd(spans[0])).toString();
    }
}
