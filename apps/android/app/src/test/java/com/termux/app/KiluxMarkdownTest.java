package com.termux.app;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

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
}
