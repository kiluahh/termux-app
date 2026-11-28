package com.termux.app;

import static org.junit.Assert.assertEquals;

import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Collections;

/**
 * The "load earlier" affordance belongs to the transcript itself, not to a
 * fixed strip above it. It must scroll out of view when the reader leaves the
 * top of the list.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class KiluxChatAdapterHistoryTest {

    private KiluxChatAdapter adapter() {
        Context context = RuntimeEnvironment.getApplication();
        return new KiluxChatAdapter(context, null);
    }

    @Test
    public void historyRowLeadsTheScrollableList() {
        KiluxChatAdapter adapter = adapter();
        adapter.replace(Arrays.asList(ChatItem.user("one"), ChatItem.user("two")));

        adapter.setHistoryState(true, false, false);

        assertEquals(3, adapter.size());
        assertEquals(ChatItem.LOAD_MORE, adapter.itemAt(0).kind);
        assertEquals("加载更早", adapter.itemAt(0).text);
        assertEquals("one", adapter.itemAt(1).text);
    }

    @Test
    public void olderPageIsInsertedAfterTheHistoryRow() {
        KiluxChatAdapter adapter = adapter();
        adapter.replace(Collections.singletonList(ChatItem.user("current")));
        adapter.setHistoryState(true, false, false);

        adapter.prependAll(Collections.singletonList(ChatItem.user("older")));

        assertEquals(3, adapter.size());
        assertEquals(ChatItem.LOAD_MORE, adapter.itemAt(0).kind);
        assertEquals("older", adapter.itemAt(1).text);
        assertEquals("current", adapter.itemAt(2).text);
    }

    @Test
    public void historyRowDisappearsAtTheStartOfTheSession() {
        KiluxChatAdapter adapter = adapter();
        adapter.replace(Collections.singletonList(ChatItem.user("only")));
        adapter.setHistoryState(true, false, false);

        adapter.setHistoryState(false, false, false);

        assertEquals(1, adapter.size());
        assertEquals(ChatItem.USER, adapter.itemAt(0).kind);
    }

    @Test
    public void historyRowShowsLoadingAndErrorStates() {
        KiluxChatAdapter adapter = adapter();
        adapter.replace(Collections.singletonList(ChatItem.user("one")));

        adapter.setHistoryState(true, true, false);
        assertEquals("正在加载…", adapter.itemAt(0).text);

        adapter.setHistoryState(true, false, true);
        assertEquals("加载失败，点按重试", adapter.itemAt(0).text);
    }
}
