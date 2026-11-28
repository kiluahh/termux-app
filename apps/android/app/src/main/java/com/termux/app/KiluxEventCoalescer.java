package com.termux.app;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * SSE 帧合并器：把连续的 `chunk` 正文帧、以及连续的 `reasoning` 思考帧攒成一个事件
 * 再交给主线程。
 *
 * <p>长回答如果每个 token 都 `main.post` 一次，主线程消息队列会先被几千个
 * runnable 塞满，哪怕 View 不做重绘也会明显卡顿。这里在 SSE 读线程上合并，
 * 遇到非增量事件（time/tool/turn_end/cancelled…）时按原顺序先 flush，
 * 再投递边界事件。正文和思考分别合并，两者交替时先 flush 前一种，
 * 保证转录里的先后顺序不变。单批上限避免一个超长回答无限占内存。
 */
final class KiluxEventCoalescer {

    interface Emit {
        void emit(JSONObject event);
    }

    static final int MAX_PENDING_CHARS = 16 * 1024;

    private final StringBuilder pending = new StringBuilder();
    /** 正在合并的事件类型：`chunk` 或 `reasoning`；空串表示没有待投递的增量。 */
    private String pendingType = "";

    synchronized void accept(JSONObject event, Emit emit) {
        if (event == null) return;
        String type = event.optString("type");
        if ("chunk".equals(type) || "reasoning".equals(type)) {
            if (!pendingType.isEmpty() && !pendingType.equals(type)) flush(emit);
            String text = event.optString("text");
            if (!text.isEmpty()) {
                pendingType = type;
                pending.append(text);
            }
            if (pending.length() >= MAX_PENDING_CHARS) flush(emit);
            return;
        }
        flush(emit);
        emit.emit(event);
    }

    /** 把攒下的增量合成一个事件；空缓冲不投递。 */
    synchronized void flush(Emit emit) {
        if (pending.length() == 0) return;
        JSONObject event = new JSONObject();
        try {
            event.put("type", pendingType);
            event.put("text", pending.toString());
        } catch (JSONException error) {
            throw new IllegalStateException(error);
        }
        pending.setLength(0);
        pendingType = "";
        emit.emit(event);
    }
}
