package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Collections;

/**
 * 工作区列表是手动维护的：没有会话也要留着，只有用户自己删才消失
 * （内核会隐藏空会话，光靠会话推导会让加过的工作区自己不见）。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class KiluxWorkspaceStoreTest {

    private Context context() {
        return RuntimeEnvironment.getApplication();
    }

    @Test
    public void saved_workspaces_come_back_in_order() {
        KiluxWorkspaceStore.save(context(), Arrays.asList("/a", "/b"));
        assertEquals(Arrays.asList("/a", "/b"), KiluxWorkspaceStore.load(context()));
    }

    @Test
    public void adding_the_same_workspace_twice_keeps_one() {
        KiluxWorkspaceStore.save(context(), Collections.emptyList());
        KiluxWorkspaceStore.add(context(), "/a");
        KiluxWorkspaceStore.add(context(), "/a");
        assertEquals(Collections.singletonList("/a"), KiluxWorkspaceStore.load(context()));
    }

    @Test
    public void removing_a_workspace_drops_only_that_one() {
        KiluxWorkspaceStore.save(context(), Arrays.asList("/a", "/b", "/c"));
        KiluxWorkspaceStore.remove(context(), "/b");
        assertEquals(Arrays.asList("/a", "/c"), KiluxWorkspaceStore.load(context()));
    }

    @Test
    public void pinned_workspaces_come_first_in_pin_order() {
        KiluxWorkspaceStore.pin(context(), "/b");
        KiluxWorkspaceStore.pin(context(), "/c");
        assertEquals(Arrays.asList("/b", "/c"), KiluxWorkspaceStore.pinned(context()));
        assertEquals(Arrays.asList("/b", "/c", "/a"),
            KiluxWorkspaceGroups.pinnedFirst(Arrays.asList("/a", "/b", "/c"),
                KiluxWorkspaceStore.pinned(context())));
    }

    @Test
    public void unpinning_restores_plain_order() {
        KiluxWorkspaceStore.pin(context(), "/b");
        KiluxWorkspaceStore.unpin(context(), "/b");
        assertTrue(KiluxWorkspaceStore.pinned(context()).isEmpty());
    }

    @Test
    public void removing_a_workspace_also_clears_its_pin() {
        KiluxWorkspaceStore.save(context(), Arrays.asList("/a", "/b"));
        KiluxWorkspaceStore.pin(context(), "/b");
        KiluxWorkspaceStore.remove(context(), "/b");
        assertTrue(KiluxWorkspaceStore.pinned(context()).isEmpty());
    }

    @Test
    public void empty_store_loads_as_empty_list() {
        KiluxWorkspaceStore.clear(context());
        assertTrue(KiluxWorkspaceStore.load(context()).isEmpty());
    }

    /** 侧栏要画的分组：已有会话的走会话分组，没有会话的工作区补一行。 */
    @Test
    public void workspaces_without_sessions_are_the_ones_to_add_headers_for() {
        assertEquals(Collections.singletonList("/b"),
            KiluxWorkspaceGroups.withoutSessions(
                Arrays.asList("/a", "/b"), Collections.singletonList("/a")));
    }

    @Test
    public void workspaces_with_a_session_do_not_need_an_extra_header() {
        assertTrue(KiluxWorkspaceGroups.withoutSessions(
            Collections.singletonList("/a"), Collections.singletonList("/a")).isEmpty());
    }

    @Test
    public void every_empty_workspace_keeps_its_header() {
        assertEquals(Arrays.asList("/a", "/b"),
            KiluxWorkspaceGroups.withoutSessions(
                Arrays.asList("/a", "/b"), Collections.emptyList()));
    }
}
