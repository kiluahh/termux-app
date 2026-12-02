package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import android.app.Activity;
import android.content.Intent;

import com.termux.app.activities.FileManagerActivity;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** 文件管理器回传的目录直接当工作区：只在 RESULT_OK 且带了路径时才算数。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class KiluxWorkspacePickResultTest {

    @Test
    public void cancel_yields_no_workspace() {
        Intent data = new Intent();
        data.putExtra(FileManagerActivity.EXTRA_PICKED_PATH, "/data/data/com.termux/files/home/project");
        assertNull(KiluxAgentActivity.pickedWorkspace(Activity.RESULT_CANCELED, data));
    }

    @Test
    public void missing_result_yields_no_workspace() {
        assertNull(KiluxAgentActivity.pickedWorkspace(Activity.RESULT_OK, null));
    }

    @Test
    public void empty_path_yields_no_workspace() {
        Intent data = new Intent();
        data.putExtra(FileManagerActivity.EXTRA_PICKED_PATH, "");
        assertNull(KiluxAgentActivity.pickedWorkspace(Activity.RESULT_OK, data));
    }

    @Test
    public void picked_path_is_returned_verbatim() {
        Intent data = new Intent();
        data.putExtra(FileManagerActivity.EXTRA_PICKED_PATH, "/data/data/com.termux/files/home/project");
        assertEquals("/data/data/com.termux/files/home/project",
            KiluxAgentActivity.pickedWorkspace(Activity.RESULT_OK, data));
    }
}
