package com.termux.app;

import com.termux.shared.termux.extrakeys.ExtraKeyButton;
import com.termux.shared.termux.extrakeys.ExtraKeysConstants;
import com.termux.shared.termux.extrakeys.ExtraKeysInfo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * The fixed 7 columns × 2 rows custom keyboard page.
 *
 * <p>It is rendered with the same {@link com.termux.shared.termux.extrakeys.ExtraKeysView} as the
 * extra keys and symbols pages (via an {@link ExtraKeysInfo} matrix of 2 rows of 7 keys), so key
 * sizing and touch feedback match the rest of the terminal toolbar. The display name is the key
 * title; the button's key value is the text that is written to the terminal (content with an
 * optional trailing carriage return).
 */
public final class KiluxCustomKeyboard {

    public static final int COLUMNS = 7;
    public static final int ROWS = 2;
    public static final int KEY_COUNT = COLUMNS * ROWS;

    /**
     * Extra keys style used for the custom page. {@code "none"} means no built-in display name
     * mapping is applied, so a title is always shown exactly as the user typed it.
     */
    public static final String EXTRA_KEYS_STYLE = "none";

    private KiluxCustomKeyboard() {
    }

    /** Fourteen blank, inert keys. */
    public static List<KiluxCustomKeyboardKey> emptyKeys() {
        List<KiluxCustomKeyboardKey> keys = new ArrayList<>(KEY_COUNT);
        for (int i = 0; i < KEY_COUNT; i++) {
            keys.add(new KiluxCustomKeyboardKey("", "", false));
        }
        return keys;
    }

    /** Returns exactly {@link #KEY_COUNT} keys, padding with blanks and dropping extras. */
    public static List<KiluxCustomKeyboardKey> normalize(List<KiluxCustomKeyboardKey> keys) {
        List<KiluxCustomKeyboardKey> normalized = new ArrayList<>(KEY_COUNT);
        for (int i = 0; i < KEY_COUNT; i++) {
            KiluxCustomKeyboardKey key = keys != null && i < keys.size() ? keys.get(i) : null;
            normalized.add(key != null ? key : new KiluxCustomKeyboardKey("", "", false));
        }
        return normalized;
    }

    /** JSON matrix understood by {@link ExtraKeysInfo}, rows of 7 keys. */
    public static String buildExtraKeysJson(List<KiluxCustomKeyboardKey> keys) {
        List<KiluxCustomKeyboardKey> normalized = normalize(keys);
        JSONArray rows = new JSONArray();
        for (int row = 0; row < ROWS; row++) {
            JSONArray rowKeys = new JSONArray();
            for (int column = 0; column < COLUMNS; column++) {
                KiluxCustomKeyboardKey key = normalized.get(row * COLUMNS + column);
                JSONObject button = new JSONObject();
                try {
                    button.put(ExtraKeyButton.KEY_KEY_NAME, key.getTextToSend());
                    button.put(ExtraKeyButton.KEY_DISPLAY_NAME, key.getTitle());
                } catch (JSONException e) {
                    // JSONObject.put() with String values never fails; keep the button blank.
                    button = new JSONObject();
                }
                rowKeys.put(button);
            }
            rows.put(rowKeys);
        }
        return rows.toString();
    }

    /**
     * Builds the shared {@link ExtraKeysInfo} used by the page. Returns {@code null} if the matrix
     * cannot be built (should not happen).
     */
    public static ExtraKeysInfo buildExtraKeysInfo(List<KiluxCustomKeyboardKey> keys) {
        try {
            return new ExtraKeysInfo(buildExtraKeysJson(keys), EXTRA_KEYS_STYLE,
                new ExtraKeysConstants.ExtraKeyDisplayMap());
        } catch (JSONException e) {
            return null;
        }
    }

}
