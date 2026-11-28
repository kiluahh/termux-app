package com.termux.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Persists the {@link KiluxCustomKeyboard#KEY_COUNT} custom keyboard keys in SharedPreferences.
 *
 * <p>The whole keyboard is stored as one JSON array. Loading is defensive: missing, corrupt or
 * out-of-range data falls back to blank keys, so a bad preference can never break the terminal
 * toolbar.
 */
public final class KiluxCustomKeyboardStore {

    public static final String PREFERENCES_NAME = "kilux_custom_keyboard";
    public static final String KEY_DEFINITIONS = "key_definitions";

    private static final String JSON_TITLE = "title";
    private static final String JSON_CONTENT = "content";
    private static final String JSON_AUTO_ENTER = "autoEnter";

    private KiluxCustomKeyboardStore() {
    }

    /** The saved keys, always exactly {@link KiluxCustomKeyboard#KEY_COUNT} entries. */
    public static List<KiluxCustomKeyboardKey> load(Context context) {
        SharedPreferences preferences = preferences(context);
        if (preferences == null) return KiluxCustomKeyboard.emptyKeys();
        return parse(preferences.getString(KEY_DEFINITIONS, null));
    }

    /** Replaces all keys. */
    public static void save(Context context, List<KiluxCustomKeyboardKey> keys) {
        SharedPreferences preferences = preferences(context);
        if (preferences == null) return;
        preferences.edit().putString(KEY_DEFINITIONS, serialize(keys)).apply();
    }

    /** Replaces a single key. Out of range indexes are ignored. */
    public static void saveKey(Context context, int index, KiluxCustomKeyboardKey key) {
        if (index < 0 || index >= KiluxCustomKeyboard.KEY_COUNT) return;
        List<KiluxCustomKeyboardKey> keys = load(context);
        keys.set(index, key != null ? key : new KiluxCustomKeyboardKey("", "", false));
        save(context, keys);
    }

    static List<KiluxCustomKeyboardKey> parse(String json) {
        if (json == null || json.trim().isEmpty()) return KiluxCustomKeyboard.emptyKeys();

        List<KiluxCustomKeyboardKey> keys = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.optJSONObject(i);
                if (object == null) {
                    keys.add(new KiluxCustomKeyboardKey("", "", false));
                    continue;
                }
                keys.add(new KiluxCustomKeyboardKey(
                    object.optString(JSON_TITLE, ""),
                    object.optString(JSON_CONTENT, ""),
                    object.optBoolean(JSON_AUTO_ENTER, false)));
            }
        } catch (JSONException e) {
            return KiluxCustomKeyboard.emptyKeys();
        }
        return KiluxCustomKeyboard.normalize(keys);
    }

    static String serialize(List<KiluxCustomKeyboardKey> keys) {
        List<KiluxCustomKeyboardKey> normalized = KiluxCustomKeyboard.normalize(keys);
        JSONArray array = new JSONArray();
        for (KiluxCustomKeyboardKey key : normalized) {
            JSONObject object = new JSONObject();
            try {
                object.put(JSON_TITLE, key.getTitle());
                object.put(JSON_CONTENT, key.getContent());
                object.put(JSON_AUTO_ENTER, key.isAutoEnter());
            } catch (JSONException e) {
                // String/boolean values never fail; keep an empty key.
                object = new JSONObject();
            }
            array.put(object);
        }
        return array.toString();
    }

    private static SharedPreferences preferences(Context context) {
        if (context == null) return null;
        return context.getApplicationContext()
            .getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE);
    }

}
