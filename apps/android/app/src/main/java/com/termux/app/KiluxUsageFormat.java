package com.termux.app;

import java.util.Locale;

/** 输入框下方用量读数的格式化；和 DSH 的 StatsPills 一样，缓存显示为命中率。 */
final class KiluxUsageFormat {

    private KiluxUsageFormat() {
    }

    /**
     * 缓存命中率：cacheHit 是命中缓存的 prompt token，used 是 prompt 总量。
     * 返回不带百分号的数字；没有 prompt 用量时返回空串。
     * 部分命中不四舍五入成 100%，最多显示 99.9%。
     */
    static String cacheHitPercent(int cacheHit, int used) {
        if (used <= 0) return "";
        if (cacheHit >= used) return "100";
        double percent = cacheHit * 100.0 / used;
        if (percent >= 99.95) return "99.9";
        long rounded = Math.round(percent);
        // 99.5 四舍五入会变成 100，但这是部分命中；保留一位小数显示 99.5。
        if (rounded >= 100) return String.format(Locale.ROOT, "%.1f", percent);
        return String.valueOf(rounded);
    }

    /** 上下文占用率；window 为 0 或负数时没有意义，按 0 处理。 */
    static int contextPercent(int used, int window) {
        if (window <= 0 || used <= 0) return 0;
        return Math.min(100, Math.round(used * 100f / window));
    }

    /** 统计条里的「 · 3164 tok（缓存命中 32%）」。 */
    static String cacheHitSuffix(int cacheHit, int used) {
        String percent = cacheHitPercent(cacheHit, used);
        if (percent.isEmpty()) return "";
        return "（缓存命中 " + percent + "%）";
    }
}
