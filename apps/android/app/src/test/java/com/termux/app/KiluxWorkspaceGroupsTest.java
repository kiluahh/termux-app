package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.termux.shared.termux.TermuxConstants;

import org.junit.Test;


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
    public void workspace_without_sessions_is_listed_for_a_header() {
        assertEquals(java.util.Collections.singletonList(HOME + "/kilux-workspace/novels"),
            KiluxWorkspaceGroups.withoutSessions(
                java.util.Arrays.asList(HOME + "/kilux-workspace", HOME + "/kilux-workspace/novels"),
                java.util.Collections.singletonList(HOME + "/kilux-workspace")));
    }

    @Test
    public void workspace_with_sessions_needs_no_header() {
        assertTrue(KiluxWorkspaceGroups.withoutSessions(
            java.util.Collections.singletonList(HOME + "/kilux-workspace"),
            java.util.Collections.singletonList(HOME + "/kilux-workspace")).isEmpty());
    }

    @Test
    public void group_key_follows_the_sidebar_view_option() {
        String workspace = HOME + "/kilux-workspace/novels";
        assertEquals("novels", KiluxWorkspaceGroups.groupKey(workspace, KiluxViewOptionsMenu.GROUP_WORKSPACE));
        assertEquals("~/kilux-workspace/novels", KiluxWorkspaceGroups.groupKey(workspace, KiluxViewOptionsMenu.GROUP_TREE));
        assertEquals("", KiluxWorkspaceGroups.groupKey(workspace, KiluxViewOptionsMenu.GROUP_FLAT));
    }
}
