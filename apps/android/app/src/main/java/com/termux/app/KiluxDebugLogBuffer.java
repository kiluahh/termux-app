package com.termux.app;

import java.util.ArrayDeque;

/** 固定容量的内存日志环，供调试上传使用。 */
final class KiluxDebugLogBuffer {

    private final int maxLines;
    private final ArrayDeque<String> lines;

    KiluxDebugLogBuffer(int maxLines) {
        this.maxLines = Math.max(1, maxLines);
        this.lines = new ArrayDeque<>(this.maxLines);
    }

    synchronized void add(String line) {
        if (line == null) return;
        while (lines.size() >= maxLines) lines.removeFirst();
        lines.addLast(line);
    }

    synchronized String snapshot() {
        StringBuilder out = new StringBuilder();
        for (String line : lines) out.append(line).append('\n');
        return out.toString();
    }

    synchronized int size() {
        return lines.size();
    }

    synchronized void clear() {
        lines.clear();
    }
}
