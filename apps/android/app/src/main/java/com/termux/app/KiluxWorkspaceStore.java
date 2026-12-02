package com.termux.app;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;

/**
 * 侧栏的工作区列表，存在本地偏好里。
 *
 * <p>工作区不跟着会话走：内核隐藏空会话，若只从会话推导，删掉最后一个会话后
 * 工作区会自己消失；DSH 的做法是工作区手动删除。这里只存路径，别名另存。
 */
final class KiluxWorkspaceStore {

    private KiluxWorkspaceStore() {
    }

    static List<String> load(Context context) {
        return read(context, KiluxPrefs.WORKSPACES);
    }

    private static List<String> read(Context context, String key) {
        List<String> out = new ArrayList<>();
        String raw = KiluxPrefs.get(context, key, "[]");
        try {
            JSONArray array = new JSONArray(raw);
            for (int index = 0; index < array.length(); index += 1) {
                String path = array.optString(index, "");
                if (!path.isEmpty() && !out.contains(path)) out.add(path);
            }
        } catch (JSONException error) {
            // 坏数据当空列表处理，用户还能重新添加。
        }
        return out;
    }

    static void save(Context context, List<String> workspaces) {
        write(context, KiluxPrefs.WORKSPACES, workspaces);
    }

    private static void write(Context context, String key, List<String> values) {
        JSONArray array = new JSONArray();
        for (String workspace : values) {
            if (workspace != null && !workspace.isEmpty() && !contains(array, workspace)) {
                array.put(workspace);
            }
        }
        KiluxPrefs.put(context, key, array.toString());
    }

    static void add(Context context, String workspace) {
        if (workspace == null || workspace.isEmpty()) return;
        rememberCreated(context, workspace);
        List<String> workspaces = load(context);
        if (workspaces.contains(workspace)) return;
        workspaces.add(workspace);
        save(context, workspaces);
    }

    /** 工作区的加入时间：排序方式「按创建时间」用它。 */
    static java.util.Map<String, Long> created(Context context) {
        java.util.Map<String, Long> out = new java.util.LinkedHashMap<>();
        try {
            org.json.JSONObject object = new org.json.JSONObject(
                KiluxPrefs.get(context, KiluxPrefs.WORKSPACE_CREATED, "{}"));
            java.util.Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                out.put(key, object.optLong(key, 0));
            }
        } catch (JSONException error) {
            // 坏数据当空表处理，下次加入时会重新记时间。
        }
        return out;
    }

    /** 只在第一次见到这个工作区时记时间，重复添加不覆盖；同一毫秒内也要拉开先后。 */
    static void rememberCreated(Context context, String workspace) {
        if (workspace == null || workspace.isEmpty()) return;
        java.util.Map<String, Long> created = created(context);
        if (created.containsKey(workspace)) return;
        long value = System.currentTimeMillis();
        for (long existing : created.values()) {
            if (value <= existing) value = existing + 1;
        }
        created.put(workspace, value);
        saveCreated(context, created);
    }

    /**
     * 刷新时修一遍创建时间：老版本可能在同一毫秒里把一批工作区都记上，
     * 时间全等时排序看不出变化，这里按列表顺序重新拉开。
     */
    static void normalizeCreated(Context context, List<String> workspaces) {
        java.util.Map<String, Long> created = created(context);
        boolean changed = false;
        long last = Long.MIN_VALUE;
        for (String workspace : workspaces) {
            if (workspace == null || workspace.isEmpty()) continue;
            Long value = created.get(workspace);
            if (value == null || value <= last) {
                value = last == Long.MIN_VALUE ? System.currentTimeMillis() : last + 1;
                created.put(workspace, value);
                changed = true;
            }
            last = value;
        }
        if (changed) saveCreated(context, created);
    }

    private static void saveCreated(Context context, java.util.Map<String, Long> created) {
        org.json.JSONObject object = new org.json.JSONObject();
        try {
            for (java.util.Map.Entry<String, Long> entry : created.entrySet()) {
                object.put(entry.getKey(), entry.getValue());
            }
        } catch (JSONException error) {
            return;
        }
        KiluxPrefs.put(context, KiluxPrefs.WORKSPACE_CREATED, object.toString());
    }

    static void remove(Context context, String workspace) {
        unpin(context, workspace);
        List<String> workspaces = load(context);
        if (!workspaces.remove(workspace)) return;
        save(context, workspaces);
    }

    /** 置顶的工作区：侧栏里排在最前，顺序按置顶的先后。 */
    static List<String> pinned(Context context) {
        return read(context, KiluxPrefs.WORKSPACE_PINS);
    }

    static void pin(Context context, String workspace) {
        if (workspace == null || workspace.isEmpty()) return;
        List<String> pinned = pinned(context);
        if (pinned.contains(workspace)) return;
        pinned.add(workspace);
        write(context, KiluxPrefs.WORKSPACE_PINS, pinned);
    }

    static void unpin(Context context, String workspace) {
        List<String> pinned = pinned(context);
        if (!pinned.remove(workspace)) return;
        write(context, KiluxPrefs.WORKSPACE_PINS, pinned);
    }

    static void clear(Context context) {
        save(context, new ArrayList<>());
    }

    private static boolean contains(JSONArray array, String value) {
        for (int index = 0; index < array.length(); index += 1) {
            if (value.equals(array.optString(index, ""))) return true;
        }
        return false;
    }
}
