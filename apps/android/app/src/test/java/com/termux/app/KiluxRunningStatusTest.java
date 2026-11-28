package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.recyclerview.widget.RecyclerView;

import com.termux.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Arrays;

/**
 * 工作步骤的展示照 DSH：运行中底部是「深度求索中，用时 N 秒」指示行，
 * 过程头「已完成，用时 N 秒」只在轮次结束后出现；运行中的工具行带「运行中」标签。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class KiluxRunningStatusTest {

    private static Context context() {
        return new ContextThemeWrapper(RuntimeEnvironment.getApplication(),
            R.style.Theme_TermuxApp_DayNight_NoActionBar);
    }

    private static View bind(KiluxChatAdapter adapter, int position) {
        FrameLayout parent = new FrameLayout(context());
        int type = adapter.getItemViewType(position);
        RecyclerView.ViewHolder holder = adapter.onCreateViewHolder(parent, type);
        adapter.onBindViewHolder(holder, position);
        return holder.itemView;
    }

    @Test
    public void runningTurnHidesTheProcessHeaderUntilItCloses() {
        ChatItem turn = ChatItem.turnHeader(0);
        KiluxChatAdapter adapter = new KiluxChatAdapter(context(), null);
        adapter.replace(Arrays.asList(ChatItem.user("跑一下"), turn));

        View header = bind(adapter, 1);
        assertEquals("运行中不显示过程头（底部有运行指示行）",
            View.GONE, header.getVisibility());

        turn.endedAt = turn.startedAt + 3200;
        adapter.notifyItemChanged(turn);
        header = bind(adapter, 1);
        assertEquals(View.VISIBLE, header.getVisibility());
        TextView label = header.findViewById(R.id.kilux_turn_text);
        assertTrue("结束后显示用时：" + label.getText(),
            label.getText().toString().startsWith("已完成，用时 "));
        assertTrue(label.getText().toString().endsWith("秒"));
    }

    @Test
    public void runningRowShowsTheLiveElapsedClock() {
        ChatItem running = ChatItem.running();
        running.text = "深度求索中，用时 12秒 ···";
        KiluxChatAdapter adapter = new KiluxChatAdapter(context(), null);
        adapter.replace(Arrays.asList(ChatItem.user("跑一下"), ChatItem.turnHeader(0), running));

        View row = bind(adapter, 2);
        assertEquals("深度求索中，用时 12秒 ···",
            ((TextView) row.findViewById(R.id.kilux_running_text)).getText().toString());
    }

    @Test
    public void runningToolRowCarriesTheRunningLabel() {
        ChatItem tool = ChatItem.tool("bash", "{\"command\":\"sleep 9\"}", "call-1");
        KiluxChatAdapter adapter = new KiluxChatAdapter(context(), null);
        adapter.replace(java.util.Collections.singletonList(tool));

        View row = bind(adapter, 0);
        assertEquals(View.VISIBLE, row.findViewById(R.id.kilux_tool_state).getVisibility());
        assertEquals("运行中",
            ((TextView) row.findViewById(R.id.kilux_tool_state)).getText().toString());

        tool.toolRunning = false;
        adapter.notifyItemChanged(tool);
        row = bind(adapter, 0);
        assertEquals(View.GONE, row.findViewById(R.id.kilux_tool_state).getVisibility());
    }

    @Test
    public void runningRowStaysBelowTheNewestStep() {
        ChatItem user = ChatItem.user("跑一下");
        ChatItem turn = ChatItem.turnHeader(0);
        ChatItem running = ChatItem.running();
        running.text = "深度求索中…";
        KiluxChatAdapter adapter = new KiluxChatAdapter(context(), null);
        adapter.replace(Arrays.asList(user, turn, running));

        ChatItem step = ChatItem.assistant("先看目录");
        adapter.add(step);
        adapter.moveToEnd(running);

        assertEquals(ChatItem.RUNNING, adapter.itemAt(adapter.size() - 1).kind);
        assertEquals(step, adapter.itemAt(adapter.size() - 2));
    }
}
