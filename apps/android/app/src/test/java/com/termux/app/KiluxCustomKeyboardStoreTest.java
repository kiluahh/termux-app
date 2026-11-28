package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.util.ArrayList;
import java.util.List;

/** The 14 custom key definitions are persisted in SharedPreferences. */
@RunWith(RobolectricTestRunner.class)
public class KiluxCustomKeyboardStoreTest {

    private Context context;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences(KiluxCustomKeyboardStore.PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit();
    }

    @Test
    public void defaultsAreFourteenEmptyKeys() {
        List<KiluxCustomKeyboardKey> keys = KiluxCustomKeyboardStore.load(context);
        assertEquals(14, keys.size());
        for (KiluxCustomKeyboardKey key : keys) {
            assertTrue(key.isEmpty());
            assertEquals("", key.getTitle());
            assertFalse(key.isAutoEnter());
        }
    }

    @Test
    public void savedKeysSurviveAReload() {
        List<KiluxCustomKeyboardKey> keys = new ArrayList<>(KiluxCustomKeyboard.emptyKeys());
        keys.set(0, new KiluxCustomKeyboardKey("ls", "ls -la", true));
        keys.set(7, new KiluxCustomKeyboardKey("\"q\"", "echo \"a b\"", false));
        keys.set(13, new KiluxCustomKeyboardKey("€", "€", false));

        KiluxCustomKeyboardStore.save(context, keys);
        List<KiluxCustomKeyboardKey> reloaded = KiluxCustomKeyboardStore.load(context);

        assertEquals(14, reloaded.size());
        assertEquals("ls", reloaded.get(0).getTitle());
        assertEquals("ls -la", reloaded.get(0).getContent());
        assertTrue(reloaded.get(0).isAutoEnter());
        assertEquals("echo \"a b\"", reloaded.get(7).getContent());
        assertEquals("€", reloaded.get(13).getTitle());
    }

    @Test
    public void contentWithNewlinesAndBackslashesRoundTrips() {
        List<KiluxCustomKeyboardKey> keys = new ArrayList<>(KiluxCustomKeyboard.emptyKeys());
        String content = "printf 'a\\nb'\r";
        keys.set(3, new KiluxCustomKeyboardKey("pf", content, false));

        KiluxCustomKeyboardStore.save(context, keys);
        assertEquals(content, KiluxCustomKeyboardStore.load(context).get(3).getContent());
    }

    @Test
    public void saveKeyUpdatesOnlyOneSlot() {
        List<KiluxCustomKeyboardKey> keys = new ArrayList<>(KiluxCustomKeyboard.emptyKeys());
        keys.set(1, new KiluxCustomKeyboardKey("a", "aaa", false));
        KiluxCustomKeyboardStore.save(context, keys);

        KiluxCustomKeyboardStore.saveKey(context, 5, new KiluxCustomKeyboardKey("b", "bbb", true));

        List<KiluxCustomKeyboardKey> reloaded = KiluxCustomKeyboardStore.load(context);
        assertEquals("aaa", reloaded.get(1).getContent());
        assertEquals("b", reloaded.get(5).getTitle());
        assertEquals("bbb", reloaded.get(5).getContent());
        assertTrue(reloaded.get(5).isAutoEnter());
        assertEquals(14, reloaded.size());
    }

    @Test
    public void outOfRangeSaveKeyIsIgnored() {
        KiluxCustomKeyboardStore.save(context, KiluxCustomKeyboard.emptyKeys());
        KiluxCustomKeyboardStore.saveKey(context, -1, new KiluxCustomKeyboardKey("x", "x", false));
        KiluxCustomKeyboardStore.saveKey(context, 14, new KiluxCustomKeyboardKey("y", "y", false));

        List<KiluxCustomKeyboardKey> reloaded = KiluxCustomKeyboardStore.load(context);
        assertEquals(14, reloaded.size());
        for (KiluxCustomKeyboardKey key : reloaded) assertTrue(key.isEmpty());
    }

    @Test
    public void titlesAreTruncatedWhenPersisted() {
        KiluxCustomKeyboardStore.saveKey(context, 0,
            new KiluxCustomKeyboardKey("TOOLONG", "cmd", false));
        assertEquals("TOOL", KiluxCustomKeyboardStore.load(context).get(0).getTitle());
    }

    @Test
    public void corruptPreferencesFallBackToDefaults() {
        SharedPreferences preferences = context.getSharedPreferences(
            KiluxCustomKeyboardStore.PREFERENCES_NAME, Context.MODE_PRIVATE);
        preferences.edit().putString(KiluxCustomKeyboardStore.KEY_DEFINITIONS, "{not json").commit();

        List<KiluxCustomKeyboardKey> keys = KiluxCustomKeyboardStore.load(context);
        assertEquals(14, keys.size());
        for (KiluxCustomKeyboardKey key : keys) assertTrue(key.isEmpty());
    }

    @Test
    public void shortAndLongPersistedListsAreNormalizedToFourteen() {
        SharedPreferences preferences = context.getSharedPreferences(
            KiluxCustomKeyboardStore.PREFERENCES_NAME, Context.MODE_PRIVATE);
        preferences.edit().putString(KiluxCustomKeyboardStore.KEY_DEFINITIONS,
            "[{\"title\":\"a\",\"content\":\"a\",\"autoEnter\":false}]").commit();
        assertEquals(14, KiluxCustomKeyboardStore.load(context).size());

        StringBuilder longList = new StringBuilder("[");
        for (int i = 0; i < 20; i++) {
            if (i > 0) longList.append(',');
            longList.append("{\"title\":\"k\",\"content\":\"v\",\"autoEnter\":false}");
        }
        longList.append(']');
        preferences.edit().putString(KiluxCustomKeyboardStore.KEY_DEFINITIONS,
            longList.toString()).commit();
        assertEquals(14, KiluxCustomKeyboardStore.load(context).size());
    }

}
