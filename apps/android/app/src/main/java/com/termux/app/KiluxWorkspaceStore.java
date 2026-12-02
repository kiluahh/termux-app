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
        List<String> workspaces = load(context);
        if (workspaces.contains(workspace)) return;
        workspaces.add(workspace);
        save(context, workspaces);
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
