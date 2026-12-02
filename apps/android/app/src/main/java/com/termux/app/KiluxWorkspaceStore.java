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
        List<String> out = new ArrayList<>();
        String raw = KiluxPrefs.get(context, KiluxPrefs.WORKSPACES, "[]");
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
        JSONArray array = new JSONArray();
        for (String workspace : workspaces) {
            if (workspace != null && !workspace.isEmpty() && !contains(array, workspace)) {
                array.put(workspace);
            }
        }
        KiluxPrefs.put(context, KiluxPrefs.WORKSPACES, array.toString());
    }

    static void add(Context context, String workspace) {
        if (workspace == null || workspace.isEmpty()) return;
        List<String> workspaces = load(context);
        if (workspaces.contains(workspace)) return;
        workspaces.add(workspace);
        save(context, workspaces);
    }

    static void remove(Context context, String workspace) {
        List<String> workspaces = load(context);
        if (!workspaces.remove(workspace)) return;
        save(context, workspaces);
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
