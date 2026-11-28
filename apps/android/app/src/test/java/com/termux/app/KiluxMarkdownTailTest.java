package com.termux.app;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class KiluxMarkdownTailTest {

    @Test
    public void closes_unclosed_bold() {
        assertEquals("**bold**", KiluxMarkdownTail.repair("**bold"));
    }

    @Test
    public void closes_unclosed_inline_code() {
        assertEquals("`code`", KiluxMarkdownTail.repair("`code"));
    }

    @Test
    public void closes_unclosed_strike() {
        assertEquals("~~gone~~", KiluxMarkdownTail.repair("~~gone"));
    }

    @Test
    public void drops_incomplete_link_label() {
        assertEquals("see ", KiluxMarkdownTail.repair("see [label"));
    }

    @Test
    public void closes_link_when_url_missing_closing_paren() {
        assertEquals("see [label](https://x)", KiluxMarkdownTail.repair("see [label](https://x"));
    }

    @Test
    public void leaves_open_fence_untouched() {
        String text = "```java\nint a = 1;";
        assertEquals(text, KiluxMarkdownTail.repair(text));
    }

    @Test
    public void leaves_complete_markdown_untouched() {
        String text = "a **bold** and `code` and [link](https://x)";
        assertEquals(text, KiluxMarkdownTail.repair(text));
    }

    @Test
    public void ignores_markers_inside_inline_code() {
        assertEquals("use `a**b` ok", KiluxMarkdownTail.repair("use `a**b` ok"));
    }

    @Test
    public void ignores_markers_inside_closed_fence() {
        String text = "```\na**b\n```\n```java\nint a = 1;";
        assertEquals(text, KiluxMarkdownTail.repair(text));
    }

    @Test
    public void repair_is_idempotent() {
        String once = KiluxMarkdownTail.repair("**half `code");
        assertEquals(once, KiluxMarkdownTail.repair(once));
    }

    @Test
    public void every_prefix_is_safe() {
        String full = "start **bold** mid `code` and [link](https://x) end\n"
            + "- item **one**\n- item two\n";
        for (int end = 0; end <= full.length(); end += 1) {
            String repaired = KiluxMarkdownTail.repair(full.substring(0, end));
            assertEquals(repaired, KiluxMarkdownTail.repair(repaired));
        }
    }
}
