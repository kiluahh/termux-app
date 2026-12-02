package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.termux.shared.termux.TermuxConstants;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

/**
 * 侧栏的工作区分组：新建的工作区还没有会话时，也要有一行分组标题，
 * 否则「添加工作区」选完之后侧栏看起来什么都没发生（内核会隐藏空会话）。
 */
public class KiluxWorkspaceGroupsTest {

    private static final String HOME = TermuxConstants.TERMUX_HOME_DIR_PATH;

    @Test
    public void group_name_is_the_last_path_segment() {
        assertEquals("novels", KiluxWorkspaceGroups.lastSegment(HOME + "/kilux-workspace/novels"));
    }

    @Test
    public void empty_workspace_falls_back_to_workspace() {
        assertEquals("workspace", KiluxWorkspaceGroups.lastSegment(""));
    }

    @Test
    public void tree_label_is_relative_to_home() {
        assertEquals("~", KiluxWorkspaceGroups.relativePath(HOME));
        assertEquals("~/kilux-workspace/novels", KiluxWorkspaceGroups.relativePath(HOME + "/kilux-workspace/novels"));
    }

    @Test
    public void tree_label_leaves_outside_paths_alone() {
        assertEquals("/sdcard/project", KiluxWorkspaceGroups.relativePath("/sdcard/project"));
    }

    @Test
    public void pending_workspace_needs_a_header_when_no_session_has_it() {
        assertTrue(KiluxWorkspaceGroups.needsHeader(
            Collections.singletonList(HOME + "/kilux-workspace"),
            HOME + "/kilux-workspace/novels"));
    }

    @Test
    public void pending_workspace_is_covered_once_a_session_lives_there() {
        assertFalse(KiluxWorkspaceGroups.needsHeader(
            Arrays.asList(HOME + "/kilux-workspace", HOME + "/kilux-workspace/novels"),
            HOME + "/kilux-workspace/novels"));
    }

    @Test
    public void no_pending_workspace_means_no_extra_header() {
        assertFalse(KiluxWorkspaceGroups.needsHeader(
            Collections.singletonList(HOME + "/kilux-workspace"), ""));
    }

    @Test
    public void group_key_follows_the_sidebar_view_option() {
        String workspace = HOME + "/kilux-workspace/novels";
        assertEquals("novels", KiluxWorkspaceGroups.groupKey(workspace, KiluxViewOptionsMenu.GROUP_WORKSPACE));
        assertEquals("~/kilux-workspace/novels", KiluxWorkspaceGroups.groupKey(workspace, KiluxViewOptionsMenu.GROUP_TREE));
        assertEquals("", KiluxWorkspaceGroups.groupKey(workspace, KiluxViewOptionsMenu.GROUP_FLAT));
    }
}
