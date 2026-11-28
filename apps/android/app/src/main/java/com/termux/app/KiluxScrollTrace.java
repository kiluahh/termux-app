package com.termux.app;

import com.termux.BuildConfig;

/** 滚动诊断日志：debug 包写入内存环并随 {@link KiluxDebugLog} 上传。 */
final class KiluxScrollTrace {

    private KiluxScrollTrace() {
    }

    static void log(String event, Object... pairs) {
        if (!BuildConfig.DEBUG) return;
        StringBuilder out = new StringBuilder(event);
        for (int index = 0; index + 1 < pairs.length; index += 2) {
            out.append(' ').append(pairs[index]).append('=').append(pairs[index + 1]);
        }
        if (pairs.length % 2 == 1) out.append(' ').append(pairs[pairs.length - 1]);
        KiluxDebugLog.log("scroll", out.toString());
    }
}
