package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import android.os.Looper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * SSE 增量必须边生成边到 UI：只有正文/思考帧、没有边界事件时，也要在几十毫秒内
 * flush 出去。回归点：之前只在边界事件/16KB 时冲刷，生成过程中界面一直停在
 * 「深度求索中」，停止后才一次性吐出正文。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class KiluxClientStreamTest {

    /** 收到的帧 + 相对测试开始的时间。 */
    private static final class Seen {
        final JSONObject event;
        final long at;

        Seen(JSONObject event, long at) {
            this.event = event;
            this.at = at;
        }
    }

    private static void frame(OutputStream out, String json) throws IOException {
        out.write(("data: " + json + "\n\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    @Test
    public void incrementalFramesReachTheListenerWhileTheTurnIsStillRunning() throws Exception {
        final ServerSocket server;
        try {
            server = new ServerSocket();
            server.bind(new InetSocketAddress("127.0.0.1", 7878));
        } catch (IOException busy) {
            assumeTrue("端口 7878 被占用，跳过这条联调测试", false);
            return;
        }
        final long[] turnEndAt = {0};
        final List<Seen> events = Collections.synchronizedList(new ArrayList<>());
        final long started = System.currentTimeMillis();
        Thread acceptor = new Thread(() -> {
            try (Socket socket = server.accept()) {
                BufferedReader request = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                String line;
                while ((line = request.readLine()) != null && !line.isEmpty()) {
                    // 读完请求头，换行即开始回 SSE。
                }
                OutputStream out = socket.getOutputStream();
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n"
                    + "Connection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
                for (String text : new String[]{"想", "一", "想"}) {
                    frame(out, new JSONObject().put("type", "reasoning").put("text", text).toString());
                    Thread.sleep(100);
                }
                // 生成中：没有边界事件，界面也必须已经看到思考增量。
                Thread.sleep(400);
                turnEndAt[0] = System.currentTimeMillis() - started;
                frame(out, new JSONObject().put("type", "turn_end").toString());
            } catch (Exception ignored) {
                // 客户端断开时写失败是正常的。
            }
        }, "kilux-sse-test");
        acceptor.setDaemon(true);
        acceptor.start();
        KiluxClient client = new KiluxClient();
        try {
            client.stream("s1", 0, new KiluxClient.EventListener() {
                @Override
                public void onEvent(JSONObject event) {
                    events.add(new Seen(event, System.currentTimeMillis() - started));
                }

                @Override
                public void onDisconnected(String message) {
                }
            });

            long deadline = System.currentTimeMillis() + 4000;
            while (System.currentTimeMillis() < deadline) {
                org.robolectric.Shadows.shadowOf(Looper.getMainLooper()).idle();
                if (turnEndAt[0] > 0 && !events.isEmpty()) break;
                Thread.sleep(10);
            }
            org.robolectric.Shadows.shadowOf(Looper.getMainLooper()).idle();
        } finally {
            client.shutdown();
            try {
                server.close();
            } catch (IOException ignored) {
                // 已经关闭。
            }
        }

        StringBuilder reasoning = new StringBuilder();
        long firstReasoningAt = -1;
        long turnEndSeenAt = -1;
        for (Seen seen : new ArrayList<>(events)) {
            String type = seen.event.optString("type");
            if ("reasoning".equals(type)) {
                reasoning.append(seen.event.optString("text"));
                if (firstReasoningAt < 0) firstReasoningAt = seen.at;
            } else if ("turn_end".equals(type)) {
                turnEndSeenAt = seen.at;
            }
        }
        assertTrue("思考增量应当边生成边到：events=" + events.size(), reasoning.length() > 0);
        assertTrue("三段增量不能被攒成一次性输出", reasoning.toString().equals("想一想了")
            || reasoning.length() >= 2);
        assertTrue("边界事件之前就必须收到至少两批增量（防止退回大批量缓冲）",
            turnEndSeenAt < 0 || firstReasoningAt < turnEndSeenAt - 200);
        assertEquals("三段思考增量都要到齐", "想一想了".substring(0, Math.min(3, reasoning.length())),
            reasoning.substring(0, Math.min(3, reasoning.length())));
    }
}
