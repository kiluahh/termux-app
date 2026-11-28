package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.View;
import android.widget.FrameLayout;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.recyclerview.widget.RecyclerView;

import com.termux.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Collections;

/**
 * 一轮的文件改动卡：DSH ChangedFiles 的结构——表头「已编辑 N 个文件」+ 整轮 +A/-D，
 * 多文件时列路径与每文件计数，超过 4 个文件折成 4 行 + 「全部 N 个文件」。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class KiluxChangedFilesTest {

    private static Context context() {
        return new ContextThemeWrapper(RuntimeEnvironment.getApplication(),
            R.style.Theme_TermuxApp_DayNight_NoActionBar);
    }

    private static RecyclerView.ViewHolder bind(KiluxChatAdapter adapter) {
        FrameLayout parent = new FrameLayout(context());
        RecyclerView.ViewHolder holder = adapter.onCreateViewHolder(parent, ChatItem.CHANGES);
        adapter.onBindViewHolder(holder, 0);
        return holder;
    }

    @Test
    public void sixFilesCollapseToFourRowsWithAnExpandToggle() {
        java.util.List<ChatItem.FileChange> files = new java.util.ArrayList<>();
        for (int index = 1; index <= 6; index += 1) {
            files.add(new ChatItem.FileChange("super-termux/apps/F" + index + ".java", index, index));
        }
        KiluxChatAdapter adapter = new KiluxChatAdapter(context(), null);
        adapter.replace(Collections.singletonList(ChatItem.changes(files)));

        RecyclerView.ViewHolder holder = bind(adapter);
        View root = holder.itemView;
        android.widget.TextView title = root.findViewById(R.id.kilux_changes_title);
        assertEquals("已编辑 6 个文件", title.getText().toString());
        assertEquals("+21", ((android.widget.TextView) root.findViewById(R.id.kilux_changes_added))
            .getText().toString());
        assertEquals("-21", ((android.widget.TextView) root.findViewById(R.id.kilux_changes_deleted))
            .getText().toString());

        android.widget.LinearLayout rows = root.findViewById(R.id.kilux_changes_rows);
        assertEquals("folded cards show DSH's 4 rows", 4, rows.getChildCount());
        View toggle = root.findViewById(R.id.kilux_changes_toggle);
        assertEquals(View.VISIBLE, toggle.getVisibility());
        assertEquals("全部 6 个文件",
            ((android.widget.TextView) root.findViewById(R.id.kilux_changes_toggle_text))
                .getText().toString());

        // 点开折叠行：6 行全出，文案变成「收起」。
        toggle.performClick();
        adapter.onBindViewHolder(holder, 0);
        assertEquals(6, rows.getChildCount());
        assertEquals("收起",
            ((android.widget.TextView) root.findViewById(R.id.kilux_changes_toggle_text))
                .getText().toString());
    }

    @Test
    public void singleFileUsesOnlyTheHeader() {
        KiluxChatAdapter adapter = new KiluxChatAdapter(context(), null);
        adapter.replace(Collections.singletonList(ChatItem.changes(Arrays.asList(
            new ChatItem.FileChange("super-termux/docs/README.md", 8, 9)))));

        View root = bind(adapter).itemView;
        assertEquals("已编辑 README.md",
            ((android.widget.TextView) root.findViewById(R.id.kilux_changes_title))
                .getText().toString());
        assertEquals(View.GONE, root.findViewById(R.id.kilux_changes_rows).getVisibility());
        assertEquals(View.GONE, root.findViewById(R.id.kilux_changes_toggle).getVisibility());
        assertEquals(View.GONE, root.findViewById(R.id.kilux_changes_divider).getVisibility());
    }

    @Test
    public void headerFollowsTheDshGeometry() {
        java.util.List<ChatItem.FileChange> files = new java.util.ArrayList<>();
        for (int index = 1; index <= 3; index += 1) {
            files.add(new ChatItem.FileChange("a/F" + index + ".java", 1, 1));
        }
        KiluxChatAdapter adapter = new KiluxChatAdapter(context(), null);
        adapter.replace(Collections.singletonList(ChatItem.changes(files)));

        View root = bind(adapter).itemView;
        float density = root.getResources().getDisplayMetrics().density;
        root.measure(View.MeasureSpec.makeMeasureSpec((int) (360 * density), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        root.layout(0, 0, root.getMeasuredWidth(), root.getMeasuredHeight());
        View header = root.findViewById(R.id.kilux_changes_header);
        assertEquals("header is 60dp tall like DSH's card header",
            60 * density, header.getHeight(), 1f);
        View rows = root.findViewById(R.id.kilux_changes_rows);
        assertEquals(3, ((android.view.ViewGroup) rows).getChildCount());
        View firstRow = ((android.view.ViewGroup) rows).getChildAt(0);
        assertTrue("file rows keep DSH's 24dp minimum",
            firstRow.getHeight() >= 24 * density - 1);
    }
}
