package com.termux.app;

import android.content.Context;
import android.os.Build;
import android.util.Log;

import com.termux.BuildConfig;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 临时调试日志上传（仅 debug 包生效）。
 *
 * <p>每 15 秒把内存环 + 本进程 logcat 快照 PUT 到 GNOME 用户共享
 * （WebDAV，端口 52594，目录 /home/kilua/公共）。同名文件覆盖为最新快照。
 * 换网络时只改 {@link #BASE_URLS}。
 */
final class KiluxDebugLog {

    private static final String TAG = "KiluxDebugLog";
    /** 临时地址：先试有线网卡，再试无线网卡（同一台机器的 GNOME 共享）。 */
    private static final String[] BASE_URLS = {
        "http://192.168.31.43:52594",
        "http://192.168.31.194:52594"
    };
    private static final long PERIOD_SECONDS = 15;
    private static final int MAX_PAYLOAD_CHARS = 240_000;

    private static final KiluxDebugLogBuffer BUFFER = new KiluxDebugLogBuffer(4000);
    private static final Object LOCK = new Object();
    private static final SimpleDateFormat LINE_TIME =
        new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US);

    private static Context appContext;
    private static ScheduledExecutorService executor;
    private static String session = "";
    private static String lastUploaded = "";
    private static String logcatCache = "";
    private static long logcatAt;
    private static boolean logcatFailed;

    private KiluxDebugLog() {
    }

    /** 在 Application.onCreate 调用；release 包直接返回。 */
    static void install(Context context) {
        if (!BuildConfig.DEBUG) return;
        if (Build.FINGERPRINT != null && Build.FINGERPRINT.contains("robolectric")) return;
        if (Build.VERSION.SDK_INT >= 28
            && !context.getPackageName().equals(android.app.Application.getProcessName())) {
            return;
        }
        synchronized (LOCK) {
            if (executor != null) return;
            appContext = context.getApplicationContext();
            session = new SimpleDateFormat("MMdd-HHmmss", Locale.US).format(new Date());
            Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
                log("crash", Log.getStackTraceString(throwable));
                // 进程马上要被系统收走，这里同步推一次，不能只排进队列。
                uploadOnce();
                if (previous != null) previous.uncaughtException(thread, throwable);
            });
            executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "kilux-debug-log");
                thread.setDaemon(true);
                return thread;
            });
            executor.scheduleWithFixedDelay(KiluxDebugLog::tick, 3, PERIOD_SECONDS,
                TimeUnit.SECONDS);
        }
        log("app", "debug log installed; upload=" + BASE_URLS[0] + "/" + fileName());
    }

    static void log(String tag, String message) {
        if (!BuildConfig.DEBUG) return;
        String line;
        synchronized (LOCK) {
            line = LINE_TIME.format(new Date()) + " [" + tag + "] " + message;
            BUFFER.add(line);
        }
        Log.d(TAG, line);
    }

    static void uploadNow() {
        if (!BuildConfig.DEBUG) return;
        ScheduledExecutorService current;
        synchronized (LOCK) {
            current = executor;
        }
        if (current != null) current.execute(KiluxDebugLog::uploadOnce);
    }

    private static void tick() {
        refreshLogcat();
        uploadOnce();
    }

    private static String payload() {
        String now = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
        String ring = BUFFER.snapshot();
        String logcat;
        synchronized (LOCK) {
            logcat = logcatCache;
        }
        String header = "=== kilux debug log ===\n"
            + "session=" + session + "\n"
            + "time=" + now + "\n"
            + "device=" + Build.MANUFACTURER + " " + Build.MODEL
            + " api=" + Build.VERSION.SDK_INT + "\n"
            + "version=" + BuildConfig.VERSION_NAME + "\n"
            + "--- ring ---\n";
        String body = header + ring + "--- logcat ---\n" + logcat + "\n";
        if (body.length() > MAX_PAYLOAD_CHARS) {
            body = body.substring(body.length() - MAX_PAYLOAD_CHARS);
        }
        return body;
    }

    private static void uploadOnce() {
        if (!BuildConfig.DEBUG || appContext == null) return;
        String body = payload();
        synchronized (LOCK) {
            if (body.equals(lastUploaded)) return;
        }
        for (String baseUrl : BASE_URLS) {
            if (put(baseUrl, body)) {
                synchronized (LOCK) {
                    lastUploaded = body;
                }
                return;
            }
        }
    }

    private static boolean put(String baseUrl, String body) {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(baseUrl + "/" + fileName());
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(3000);
            connection.setReadTimeout(3000);
            connection.setDoOutput(true);
            connection.setRequestMethod("PUT");
            connection.setRequestProperty("Content-Type", "text/plain; charset=utf-8");
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream stream = connection.getOutputStream()) {
                stream.write(bytes);
            }
            int code = connection.getResponseCode();
            if (code >= 200 && code < 300) return true;
            log("upload", "HTTP " + code + " " + baseUrl);
        } catch (Exception error) {
            log("upload", "failed: " + baseUrl + " " + error);
        } finally {
            if (connection != null) connection.disconnect();
        }
        return false;
    }

    private static void refreshLogcat() {
        long now = System.currentTimeMillis();
        synchronized (LOCK) {
            if (now - logcatAt < 5000) return;
            logcatAt = now;
        }
        StringBuilder text = new StringBuilder();
        try {
            Process process = new ProcessBuilder("logcat", "-d", "-t", "300",
                "--pid=" + android.os.Process.myPid(), "-v", "threadtime")
                .redirectErrorStream(true)
                .start();
            try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    text.append(line).append('\n');
                    if (text.length() > 120_000) break;
                }
            }
            process.waitFor(2, TimeUnit.SECONDS);
            synchronized (LOCK) {
                logcatCache = text.toString();
                logcatFailed = false;
            }
        } catch (Exception error) {
            if (!logcatFailed) {
                synchronized (LOCK) {
                    logcatFailed = true;
                }
                log("logcat", "unavailable: " + error);
            }
        }
    }

    private static String fileName() {
        return "kilux-" + safe(Build.MODEL) + "-" + session + ".log";
    }

    private static String safe(String value) {
        if (value == null) return "unknown";
        String cleaned = value.replaceAll("[^A-Za-z0-9._-]+", "_");
        return cleaned.isEmpty() ? "unknown" : cleaned;
    }
}
