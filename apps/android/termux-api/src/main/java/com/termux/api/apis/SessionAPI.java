package com.termux.api.apis;

import android.content.Context;
import android.content.Intent;

import com.termux.api.TermuxApiReceiver;
import com.termux.api.util.ResultReturner;
import com.termux.shared.logger.Logger;
import com.termux.shared.shell.ShellUtils;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.shell.TermuxShellManager;
import com.termux.shared.termux.shell.command.runner.terminal.TermuxSession;
import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TerminalSession;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.util.List;

/**
 * 观察 Kilux 自己的终端会话，供 Agent 的 termux_sessions / termux_terminal 工具使用。
 *
 * <p>动作放在 extra {@code action} 里：
 * <ul>
 *   <li>{@code list}：一行一个 {@code 序号\t名字\t标题}，序号就是抽屉里的 {@code [N]}（从 1 起）；</li>
 *   <li>{@code content}：再读 {@code index}（序号）和 {@code lines}（最近多少条逻辑行），
 *       返回该会话的尾部正文。</li>
 * </ul>
 *
 * <p>会话列表和终端缓冲区都只在 App 的 UI 线程上安全读取，而广播的
 * {@code onReceive} 正好在 UI 线程，{@link ResultReturner} 的回写却在别的线程，
 * 所以先在这里取快照，再交给回写线程。
 */
public class SessionAPI {

    private static final String LOG_TAG = "SessionAPI";

    /** 不指定 lines 时取最近多少条逻辑行。 */
    static final int DEFAULT_LINES = 10;
    /** lines 的上限，和内核工具的描述保持一致。 */
    static final int MAX_LINES = 1000;

    public static void onReceive(TermuxApiReceiver apiReceiver, final Context context, Intent intent) {
        Logger.logDebug(LOG_TAG, "onReceive");

        String action = intent.getStringExtra("action");
        if ("content".equals(action)) {
            int index = intent.getIntExtra("index", -1);
            int lines = clampLines(intent.getIntExtra("lines", DEFAULT_LINES));
            final String text = content(index, lines);
            ResultReturner.returnData(apiReceiver, intent, out -> out.print(text));
            return;
        }
        if ("input".equals(action)) {
            final int index = intent.getIntExtra("index", -1);
            final Target target = resolve(index);
            // 文本走 stdin：广播 extra 会被命令行重新切分，空格和换行都不保真。
            ResultReturner.returnData(apiReceiver, intent, new ResultReturner.WithInput() {
                @Override
                public void writeResult(PrintWriter out) throws Exception {
                    out.print(input(target, index, in));
                }
            });
            return;
        }

        final String listing = list();
        ResultReturner.returnData(apiReceiver, intent, out -> out.print(listing));
    }

    /** 一行一个会话：{@code 序号\t名字\t标题}。 */
    private static String list() {
        List<TermuxSession> sessions = sessions();
        if (sessions == null) return "ERROR: terminal sessions are not available";

        StringBuilder text = new StringBuilder();
        for (int i = 0; i < sessions.size(); i++) {
            TerminalSession session = terminalSession(sessions.get(i));
            if (session == null) continue;
            String title = displayTitle(session.getTitle(), session.getCwd(), TermuxConstants.TERMUX_HOME_DIR_PATH);
            text.append(encodeRow(i + 1, session.mSessionName, title)).append('\n');
        }
        return text.toString();
    }

    /** 第 {@code index} 个会话最近 {@code lines} 条逻辑行的正文。 */
    private static String content(int index, int lines) {
        List<TermuxSession> sessions = sessions();
        if (sessions == null) return "ERROR: terminal sessions are not available";
        if (index < 1 || index > sessions.size()) {
            return "ERROR: no terminal session [" + index + "] (there are " + sessions.size() + ")";
        }

        TerminalSession session = terminalSession(sessions.get(index - 1));
        if (session == null) return "ERROR: terminal session [" + index + "] is not running";

        String text = ShellUtils.getTerminalSessionTranscriptTextTail(session, lines);
        return text == null ? "" : text;
    }

    /** 一个会话和它的屏幕；解析失败时 {@link #problem} 是给模型看的错误。 */
    private static final class Target {
        final TerminalSession session;
        final TerminalEmulator emulator;
        final String problem;

        Target(TerminalSession session, TerminalEmulator emulator, String problem) {
            this.session = session;
            this.emulator = emulator;
            this.problem = problem;
        }
    }

    /** 在 UI 线程上解析序号到会话；列表和终端都只在主线程安全读。 */
    private static Target resolve(int index) {
        List<TermuxSession> sessions = sessions();
        if (sessions == null) return new Target(null, null, "ERROR: terminal sessions are not available");
        if (index < 1 || index > sessions.size()) {
            return new Target(null, null,
                "ERROR: no terminal session [" + index + "] (there are " + sessions.size() + ")");
        }
        TerminalSession session = terminalSession(sessions.get(index - 1));
        if (session == null) {
            return new Target(null, null, "ERROR: terminal session [" + index + "] is not running");
        }
        TerminalEmulator emulator = session.getEmulator();
        if (emulator == null) {
            return new Target(null, null, "ERROR: terminal session [" + index + "] has no emulator");
        }
        return new Target(session, emulator, null);
    }

    /** 读 stdin 上的有序步骤，翻译后一次写进 pty。 */
    private static String input(Target target, int index, InputStream in) throws IOException {
        if (target.problem != null) return target.problem;

        byte[] body = readAll(in);
        String encoded;
        try {
            encoded = TerminalSteps.encode(body,
                target.emulator.isCursorKeysApplicationMode(), target.emulator.isKeypadApplicationMode());
        } catch (IllegalArgumentException error) {
            return "ERROR: " + error.getMessage();
        }
        if (encoded.isEmpty()) return "ERROR: nothing to send";

        target.session.write(encoded);
        return "sent " + encoded.length() + " characters to terminal [" + index + "]";
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int read;
        while ((read = in.read(chunk)) > 0) buffer.write(chunk, 0, read);
        return buffer.toByteArray();
    }

    /** 编码一条会话行；名字/标题里自带的制表符和换行会破坏逐行解析，压平成空格。 */
    static String encodeRow(int index, String name, String title) {
        return index + "\t" + flatten(name) + "\t" + flatten(title);
    }

    /**
     * 列表里的「标题」：优先用程序自己设的 OSC 标题（vim 之流），没有就用当前目录，
     * 免得普通 shell 会话只剩一个空标题、模型分不清哪个是哪个。
     */
    static String displayTitle(String oscTitle, String cwd, String home) {
        String title = flatten(oscTitle).trim();
        if (!title.isEmpty()) return title;
        return shortenCwd(cwd, home);
    }

    /** 把家目录缩成 {@code ~}，剩下的原样保留。 */
    static String shortenCwd(String cwd, String home) {
        if (cwd == null) return "";
        if (home != null && !home.isEmpty()) {
            if (cwd.equals(home)) return "~";
            if (cwd.startsWith(home + "/")) return "~" + cwd.substring(home.length());
        }
        return cwd;
    }

    static int clampLines(int lines) {
        if (lines < 1) return 1;
        return Math.min(lines, MAX_LINES);
    }

    private static String flatten(String value) {
        if (value == null) return "";
        return value.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    private static List<TermuxSession> sessions() {
        TermuxShellManager manager = TermuxShellManager.getShellManager();
        return manager == null ? null : manager.mTermuxSessions;
    }

    private static TerminalSession terminalSession(TermuxSession session) {
        return session == null ? null : session.getTerminalSession();
    }
}
