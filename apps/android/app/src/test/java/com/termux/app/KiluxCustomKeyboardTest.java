package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import com.termux.shared.termux.extrakeys.ExtraKeyButton;
import com.termux.shared.termux.extrakeys.ExtraKeysInfo;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

/**
 * The custom page is rendered by the same {@link com.termux.shared.termux.extrakeys.ExtraKeysView}
 * as the extra keys and symbols pages. Its 14 keys are serialized into an {@link ExtraKeysInfo}
 * matrix of 2 rows × 7 keys so the button sizing matches the other toolbar pages.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class KiluxCustomKeyboardTest {

    private static List<KiluxCustomKeyboardKey> keysWithFirst(KiluxCustomKeyboardKey first) {
        List<KiluxCustomKeyboardKey> keys = new ArrayList<>(KiluxCustomKeyboard.emptyKeys());
        keys.set(0, first);
        return keys;
    }

    @Test
    public void emptyDefaultsHaveFourteenInertKeys() {
        List<KiluxCustomKeyboardKey> keys = KiluxCustomKeyboard.emptyKeys();
        assertEquals(14, keys.size());
        for (KiluxCustomKeyboardKey key : keys) {
            assertEquals("", key.getTitle());
            assertEquals("", key.getContent());
            assertEquals("", key.getTextToSend());
            assertInert(key);
        }
        assertEquals(2, KiluxCustomKeyboard.ROWS);
        assertEquals(7, KiluxCustomKeyboard.COLUMNS);
        assertEquals(14, KiluxCustomKeyboard.KEY_COUNT);
    }

    @Test
    public void jsonIsTwoRowsOfSevenKeys() throws Exception {
        JSONArray rows = new JSONArray(KiluxCustomKeyboard.buildExtraKeysJson(KiluxCustomKeyboard.emptyKeys()));
        assertEquals(2, rows.length());
        assertEquals(7, rows.getJSONArray(0).length());
        assertEquals(7, rows.getJSONArray(1).length());
    }

    @Test
    public void jsonShowsTitleAndSendsContentWithOptionalEnter() throws Exception {
        List<KiluxCustomKeyboardKey> keys = new ArrayList<>(KiluxCustomKeyboard.emptyKeys());
        keys.set(0, new KiluxCustomKeyboardKey("ab", "echo hi", true));
        keys.set(8, new KiluxCustomKeyboardKey("€", "€", false));

        JSONArray rows = new JSONArray(KiluxCustomKeyboard.buildExtraKeysJson(keys));
        JSONObject first = rows.getJSONArray(0).getJSONObject(0);
        assertEquals("ab", first.getString("display"));
        assertEquals("echo hi\r", first.getString("key"));

        JSONObject rowTwo = rows.getJSONArray(1).getJSONObject(1);
        assertEquals("€", rowTwo.getString("display"));
        assertEquals("€", rowTwo.getString("key"));
    }

    @Test
    public void jsonEscapesArbitraryContent() throws Exception {
        String content = "echo \"a\\b\"\nprintf 'x'";
        List<KiluxCustomKeyboardKey> keys = keysWithFirst(
            new KiluxCustomKeyboardKey("q\"", content, false));

        JSONArray rows = new JSONArray(KiluxCustomKeyboard.buildExtraKeysJson(keys));
        JSONObject first = rows.getJSONArray(0).getJSONObject(0);
        assertEquals("q\"", first.getString("display"));
        assertEquals(content, first.getString("key"));
    }

    @Test
    public void jsonPadsMissingKeysAndIgnoresExtraOnes() throws Exception {
        List<KiluxCustomKeyboardKey> shortList = new ArrayList<>();
        shortList.add(new KiluxCustomKeyboardKey("a", "a", false));
        JSONArray rows = new JSONArray(KiluxCustomKeyboard.buildExtraKeysJson(shortList));
        assertEquals(2, rows.length());
        assertEquals("", rows.getJSONArray(1).getJSONObject(6).getString("key"));

        List<KiluxCustomKeyboardKey> longList = new ArrayList<>();
        for (int i = 0; i < 20; i++) longList.add(new KiluxCustomKeyboardKey("k", "v", false));
        rows = new JSONArray(KiluxCustomKeyboard.buildExtraKeysJson(longList));
        assertEquals(2, rows.length());
        assertEquals(7, rows.getJSONArray(1).length());
    }

    @Test
    public void buildExtraKeysInfoReusesTheSharedExtraKeysMatrix() throws Exception {
        List<KiluxCustomKeyboardKey> keys = new ArrayList<>(KiluxCustomKeyboard.emptyKeys());
        keys.set(0, new KiluxCustomKeyboardKey("ab", "ls -la", true));

        ExtraKeysInfo info = KiluxCustomKeyboard.buildExtraKeysInfo(keys);
        ExtraKeyButton[][] matrix = info.getMatrix();
        assertEquals(2, matrix.length);
        assertEquals(7, matrix[0].length);
        assertEquals("ab", matrix[0][0].getDisplay());
        assertEquals("ls -la\r", matrix[0][0].getKey());
        assertEquals("", matrix[1][6].getKey());
        assertNotNull(matrix[1][6].getDisplay());
    }

    private static void assertInert(KiluxCustomKeyboardKey key) {
        assertEquals("", key.getTextToSend());
    }

}
