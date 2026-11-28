package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import android.app.Activity;
import android.os.Looper;
import android.view.View;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.termux.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import java.time.Duration;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class KiluxScrollControllerTest {

    @Test
    public void tail_scrolls_to_bottom_when_last_row_is_not_laid_out() {
        ContextThemeWrapper context = new ContextThemeWrapper(
            RuntimeEnvironment.getApplication(), R.style.Theme_TermuxApp_DayNight_NoActionBar);
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        RecyclerView list = new RecyclerView(context);
        activity.setContentView(list);
        list.setLayoutManager(new LinearLayoutManager(context));
        list.setPadding(0, 0, 0, 40);
        KiluxChatAdapter adapter = new KiluxChatAdapter(context, null);
        for (int index = 0; index < 40; index += 1) {
            adapter.add(ChatItem.assistant("message " + index));
        }
        list.setAdapter(adapter);
        list.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
        list.layout(0, 0, 1080, 800);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        KiluxScrollController controller = new KiluxScrollController(list, adapter);
        controller.scrollToTail();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));

        // 布局回调执行后最后一条才会被 attach；再跑一次布局确认最终位置。
        list.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
        list.layout(0, 0, 1080, 800);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));

        LinearLayoutManager manager = (LinearLayoutManager) list.getLayoutManager();
        View last = manager.findViewByPosition(adapter.size() - 1);
        assertNotNull(last);
        assertEquals(760, last.getBottom(), 2);
    }
}
