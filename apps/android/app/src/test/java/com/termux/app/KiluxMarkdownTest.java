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

    private static String onlyLink(Spanned text) {
        ForegroundColorSpan[] spans = text.getSpans(0, text.length(), ForegroundColorSpan.class);
        assertEquals(1, spans.length);
        return text.subSequence(text.getSpanStart(spans[0]), text.getSpanEnd(spans[0])).toString();
    }
}
