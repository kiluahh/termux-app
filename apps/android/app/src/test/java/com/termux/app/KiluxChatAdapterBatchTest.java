package com.termux.app;

import static org.junit.Assert.assertEquals;

import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class KiluxChatAdapterBatchTest {

    @Test
    public void replayBatchIsInvisibleUntilOneFinalNotification() {
        Context context = RuntimeEnvironment.getApplication();
        KiluxChatAdapter adapter = new KiluxChatAdapter(context, null);

        adapter.beginBatch();
        adapter.add(ChatItem.user("one"));
        adapter.add(ChatItem.user("two"));
        assertEquals("replayed rows must not be laid out one by one", 0, adapter.size());

        adapter.endBatch();
        assertEquals(2, adapter.size());
    }
}
