package com.termux.app;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 设置界面对话界面留下的本地偏好（DSH 通用设置里不需要服务端的那几行）。
 *
 * <p>值全部是字符串，键与 DSH 的设置项一一对应；界面与对话渲染都从这里读，
 * 这样设置页改完回到对话就能立刻生效。
 */
final class KiluxPrefs {

    private static final String FILE = "kilux_settings";

    /** 会话内容字号（px），DSH 的 font-size.text：10..22，默认 14。 */
    static final String FONT_SIZE = "font_size";
    /** light / dark / system，DSH 的 appearance。 */
    static final String APPEARANCE = "appearance";
    /** compact / standard / detailed / verbose，DSH 的 transcript view。 */
    static final String TRANSCRIPT = "transcript";
    /** completion / next-input，工作步骤收起时机。 */
    static final String COLLAPSE = "collapse";
    /** all / final，收起后显示的回复。 */
    static final String FOLDED = "folded";
    /** queue / steer，繁忙时的发送行为（当前固定排队，保留键位兼容旧值）。 */
    static final String BUSY_SEND = "busy_send";
    /** compact / detailed / off，性能与用量详细程度；off 时输入框底部不显示数据。 */
    static final String PERF = "perf";
    static final String PERF_OFF = "off";
    /** 侧栏分组：0 按工作区 / 1 按工作区树 / 2 单列表（DSH 的 groupBy）。 */
    static final String SIDEBAR_GROUP = "sidebar_group";
    /** 侧栏排序：0 手动 / 1 最近更新（DSH 的 orderBy）。 */
    static final String SIDEBAR_ORDER = "sidebar_order";
    /** 侧栏归档筛选：0 隐藏 / 1 全部 / 2 仅归档（DSH 的 archivedFilter）。 */
    static final String SIDEBAR_ARCHIVED = "sidebar_archived";
    /** 工作区显示名别名：JSON 对象 path → name。 */
    static final String WORKSPACE_ALIASES = "workspace_aliases";
    /** 侧栏的工作区列表：JSON 数组，手动添加、手动删除，不随会话消失。 */
    static final String WORKSPACES = "workspaces";
    /** 置顶的工作区：JSON 数组，顺序即置顶顺序。 */
    static final String WORKSPACE_PINS = "workspace_pins";
    /** 工作区的加入时间：JSON 对象 path → 毫秒时间戳，供「按创建时间」排序。 */
    static final String WORKSPACE_CREATED = "workspace_created";

    static final int FONT_MIN = 10;
    static final int FONT_MAX = 22;

    private KiluxPrefs() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    static String get(Context context, String key, String fallback) {
        return prefs(context).getString(key, fallback);
    }

    static void put(Context context, String key, String value) {
        prefs(context).edit().putString(key, value).apply();
    }

    /** 会话内容字号，夹在 DSH 的合法区间里。 */
    static int fontSize(Context context) {
        String raw = get(context, FONT_SIZE, "14");
        try {
            int size = Integer.parseInt(raw);
            return Math.max(FONT_MIN, Math.min(FONT_MAX, size));
        } catch (NumberFormatException error) {
            return 14;
        }
    }

    static void setFontSize(Context context, int size) {
        put(context, FONT_SIZE, String.valueOf(Math.max(FONT_MIN, Math.min(FONT_MAX, size))));
    }

    /** 性能与用量是否被用户关闭；关闭后输入框底部不显示任何统计。 */
    static boolean isPerfHidden(Context context) {
        return PERF_OFF.equals(get(context, PERF, "detailed"));
    }
}
