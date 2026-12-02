package com.termux.app;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** 引用卡片与链接列表的纯文本部分：卡片标题、每行的域名。 */
public class KiluxSourcesTest {

    @Test
    public void card_label_counts_links() {
        assertEquals("1 个链接", KiluxSources.label(1));
        assertEquals("26 个链接", KiluxSources.label(26));
    }

    @Test
    public void host_is_shown_without_scheme_or_path() {
        assertEquals("example.com", KiluxSources.host("https://example.com/a/b?c=1"));
        assertEquals("www.zhihu.com", KiluxSources.host("http://www.zhihu.com/question/1"));
    }

    @Test
    public void host_falls_back_to_the_whole_text_without_a_scheme() {
        assertEquals("只是文字", KiluxSources.host("只是文字"));
    }

    @Test
    public void non_ascii_host_is_kept_as_written() {
        assertEquals("例子", KiluxSources.host("https://例子/a"));
    }
}
