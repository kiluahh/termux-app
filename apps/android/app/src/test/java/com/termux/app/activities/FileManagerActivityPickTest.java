package com.termux.app.activities;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.io.File;

/**
 * 选择工作区走自带文件管理器：底部「选择当前目录」把 {@code currentDir} 的绝对路径
 * 原样回传，不经过 SAF 的 URI 猜路径。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class FileManagerActivityPickTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private ActivityController<FileManagerActivity> launch(File start, boolean picking) {
        Intent intent = new Intent(RuntimeEnvironment.getApplication(), FileManagerActivity.class)
            .putExtra(FileManagerActivity.EXTRA_START_DIR, start.getAbsolutePath());
        if (picking) intent.putExtra(FileManagerActivity.EXTRA_PICK_DIR, true);
        return Robolectric.buildActivity(FileManagerActivity.class, intent).setup();
    }

    @Test
    public void pick_bar_is_hidden_when_browsing_files() throws Exception {
        File dir = temp.newFolder("home");
        FileManagerActivity activity = launch(dir, false).get();
        View bar = activity.findViewById(com.termux.R.id.kilux_pick_bar);
        assertNotNull(bar);
        assertEquals(View.GONE, bar.getVisibility());
    }

    @Test
    public void pick_bar_is_visible_when_choosing_a_workspace() throws Exception {
        File dir = temp.newFolder("home");
        FileManagerActivity activity = launch(dir, true).get();
        View bar = activity.findViewById(com.termux.R.id.kilux_pick_bar);
        assertEquals(View.VISIBLE, bar.getVisibility());
    }

    @Test
    public void confirming_returns_the_start_directory() throws Exception {
        File dir = temp.newFolder("home");
        FileManagerActivity activity = launch(dir, true).get();

        activity.findViewById(com.termux.R.id.kilux_pick_confirm).performClick();

        Intent result = shadowOf(activity).getResultIntent();
        assertNotNull(result);
        assertEquals(dir.getAbsolutePath(),
            result.getStringExtra(FileManagerActivity.EXTRA_PICKED_PATH));
        assertTrue(activity.isFinishing());
    }

    /** 用户报的场景：进到 home 的子文件夹再确认，回来的必须是子文件夹，不能退回 home。 */
    @Test
    public void confirming_returns_the_subfolder_that_was_opened() throws Exception {
        File home = temp.newFolder("home");
        File project = temp.newFolder("home", "project");
        FileManagerActivity activity = launch(home, true).get();

        RecyclerView list = activity.findViewById(com.termux.R.id.file_list);
        list.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY));
        list.layout(0, 0, 1080, 1920);
        ((ViewGroup) list).getChildAt(0).performClick();

        TextView confirm = activity.findViewById(com.termux.R.id.kilux_pick_confirm);
        confirm.performClick();

        Intent result = shadowOf(activity).getResultIntent();
        assertNotNull(result);
        assertEquals(project.getAbsolutePath(),
            result.getStringExtra(FileManagerActivity.EXTRA_PICKED_PATH));
    }
}
