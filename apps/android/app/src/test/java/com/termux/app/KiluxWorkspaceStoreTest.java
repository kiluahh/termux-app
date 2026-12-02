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
    public void creation_time_is_recorded_only_once() {
        KiluxWorkspaceStore.clear(context());
        KiluxWorkspaceStore.add(context(), "/a");
        long first = KiluxWorkspaceStore.created(context()).get("/a");
        KiluxWorkspaceStore.add(context(), "/b");
        assertEquals(Long.valueOf(first), KiluxWorkspaceStore.created(context()).get("/a"));
        assertTrue(KiluxWorkspaceStore.created(context()).containsKey("/b"));
    }

    /** 同一批里加入的工作区也要有先后，否则排序时它们全等，看起来「没有变化」。 */
    @Test
    public void creation_time_is_strictly_increasing_in_add_order() {
        KiluxWorkspaceStore.clear(context());
        KiluxWorkspaceStore.add(context(), "/a");
        KiluxWorkspaceStore.add(context(), "/b");
        KiluxWorkspaceStore.add(context(), "/c");
        java.util.Map<String, Long> created = KiluxWorkspaceStore.created(context());
        assertTrue(created.get("/a") < created.get("/b"));
        assertTrue(created.get("/b") < created.get("/c"));
    }

    /** 老数据里时间相同的，刷新时按列表顺序重新拉开。 */
    @Test
    public void normalize_repairs_equal_timestamps() {
        KiluxWorkspaceStore.clear(context());
        KiluxWorkspaceStore.add(context(), "/a");
        KiluxWorkspaceStore.add(context(), "/b");
        // 直接写死相同时间，模拟旧版本留下的数据。
        org.json.JSONObject raw = new org.json.JSONObject();
        try {
            raw.put("/a", 100L);
            raw.put("/b", 100L);
        } catch (org.json.JSONException error) {
            throw new AssertionError(error);
        }
        KiluxPrefs.put(context(), "workspace_created", raw.toString());
        KiluxWorkspaceStore.normalizeCreated(context(), Arrays.asList("/a", "/b"));
        java.util.Map<String, Long> after = KiluxWorkspaceStore.created(context());
        assertTrue(after.get("/a") < after.get("/b"));
    }

    @Test
    public void order_by_creation_time_puts_the_newest_first() {
        java.util.Map<String, Long> created = new java.util.HashMap<>();
        created.put("/c", 3L);
        created.put("/a", 1L);
        created.put("/b", 2L);
        assertEquals(Arrays.asList("/c", "/b", "/a"),
            KiluxWorkspaceGroups.order(Arrays.asList("/a", "/b", "/c"),
                KiluxViewOptionsMenu.ORDER_CREATED, java.util.Collections.emptyMap(), created));
    }

    @Test
    public void order_by_name_is_alphabetical() {
        assertEquals(Arrays.asList("/Alpha", "/beta"),
            KiluxWorkspaceGroups.order(Arrays.asList("/beta", "/Alpha"),
                KiluxViewOptionsMenu.ORDER_ALPHA, java.util.Collections.emptyMap(),
                java.util.Collections.emptyMap()));
    }

    @Test
    public void order_by_recent_activity_puts_the_newest_first() {
        java.util.Map<String, Long> activity = new java.util.HashMap<>();
        activity.put("/old", 10L);
        activity.put("/new", 99L);
        assertEquals(Arrays.asList("/new", "/old"),
            KiluxWorkspaceGroups.order(Arrays.asList("/old", "/new"),
                KiluxViewOptionsMenu.ORDER_UPDATED, activity, java.util.Collections.emptyMap()));
    }

    @Test
    public void pinned_workspaces_stay_first_whatever_the_order() {
        assertEquals(Arrays.asList("/pinned", "/alpha", "/beta"),
            KiluxWorkspaceGroups.pinnedFirst(
                KiluxWorkspaceGroups.order(Arrays.asList("/beta", "/alpha", "/pinned"),
                    KiluxViewOptionsMenu.ORDER_ALPHA, java.util.Collections.emptyMap(),
                    java.util.Collections.emptyMap()),
                Collections.singletonList("/pinned")));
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
