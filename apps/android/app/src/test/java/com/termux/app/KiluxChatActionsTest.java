package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Arrays;

/**
 * 一轮里被思考/工具切成多段正文时，只有最后一段带时间/复制/分支；复制内容取整轮拼接。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class KiluxChatActionsTest {

    private static KiluxChatAdapter adapter() {
        Context context = RuntimeEnvironment.getApplication();
        return new KiluxChatAdapter(context, null);
    }

    private static ChatItem[] turnWithTwoSteps() {
        return new ChatItem[]{
            ChatItem.user("看看目录"),
            ChatItem.turnHeader(0),
            ChatItem.assistant("先列一下目录。"),
            ChatItem.tool("bash", "{\"command\":\"ls\"}", "t1"),
            ChatItem.assistant("目录里有两个文件。"),
        };
    }

    @Test
    public void onlyTheLastBodySegmentCarriesTheActionRow() {
        KiluxChatAdapter adapter = adapter();
        adapter.replace(Arrays.asList(turnWithTwoSteps()));

        assertEquals(5, adapter.size());
        ChatItem first = adapter.itemAt(2);
        ChatItem last = adapter.itemAt(4);
        assertFalse("中间段落不能各带一份复制/分支按钮", first.showActions);
        assertTrue("只有最后一段挂动作行", last.showActions);
        assertEquals("复制的是整轮拼接后的正文",
            "先列一下目录。\n\n目录里有两个文件。", last.copyText);
    }

    @Test
    public void streamingSegmentsHideTheActionRow() {
        KiluxChatAdapter adapter = adapter();
        ChatItem[] items = turnWithTwoSteps();
        items[4].streaming = true;
        adapter.replace(Arrays.asList(items));

        assertFalse("流式中的正文不显示复制/分支", adapter.itemAt(4).showActions);

        adapter.itemAt(4).streaming = false;
        adapter.notifyItemChanged(adapter.itemAt(4));
        assertTrue("落定后才挂动作行", adapter.itemAt(4).showActions);
    }

    @Test
    public void aNewTurnOwnsItsOwnFooter() {
        KiluxChatAdapter adapter = adapter();
        adapter.replace(Arrays.asList(
            ChatItem.user("一"),
            ChatItem.turnHeader(0),
            ChatItem.assistant("第一轮回答"),
            ChatItem.user("二"),
            ChatItem.turnHeader(0),
            ChatItem.assistant("第二轮回答")));

        assertTrue(adapter.itemAt(2).showActions);
        assertTrue(adapter.itemAt(5).showActions);
        assertEquals("第一轮回答", adapter.itemAt(2).copyText);
        assertEquals("第二轮回答", adapter.itemAt(5).copyText);
    }
}
