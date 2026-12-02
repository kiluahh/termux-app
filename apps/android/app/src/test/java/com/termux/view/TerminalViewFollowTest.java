package com.termux.view;

import static org.junit.Assert.assertEquals;

import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TerminalOutput;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.nio.charset.StandardCharsets;

/**
 * 终端刷新的跟随行为：贴底时跟随新输出，上划阅读历史时不移动视口。
 *
 * <p>与 {@code KiluxScrollController} 的不变量一致：following 时贴底，
 * 非 following 时内容增长不得移动阅读位置。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class TerminalViewFollowTest {

    private static final int ROWS = 6;
    private static final int COLUMNS = 20;

    private static final class FakeOutput extends TerminalOutput {
        @Override
        public void write(byte[] data, int offset, int count) {}

        @Override
        public void titleChanged(String oldTitle, String newTitle) {}

        @Override
        public void onCopyTextToClipboard(String text) {}

        @Override
        public void onPasteTextFromClipboard() {}

        @Override
        public void onBell() {}

        @Override
        public void onColorsChanged() {}
    }

    private static TerminalEmulator newEmulator() {
        return new TerminalEmulator(new FakeOutput(), COLUMNS, ROWS, 10, 20, 1000, null);
    }

    private static void printLines(TerminalEmulator emulator, int count) {
        StringBuilder text = new StringBuilder();
        for (int index = 0; index < count; index += 1) {
            text.append("line ").append(index).append("\r\n");
        }
        byte[] bytes = text.toString().getBytes(StandardCharsets.UTF_8);
        emulator.append(bytes, bytes.length);
    }

    private static TerminalView newView(TerminalEmulator emulator) {
        TerminalView view = new TerminalView(RuntimeEnvironment.getApplication(), null);
        view.mEmulator = emulator;
        // 真机上每次输出后都会刷新一次；先把建视图前的滚动计数消费掉，
        // 让后面的断言只观察本用例新追加的输出。
        view.onScreenUpdated();
        return view;
    }

    @Test
    public void scrolled_up_view_is_not_pulled_to_bottom_by_new_output() {
        TerminalEmulator emulator = newEmulator();
        printLines(emulator, 20);
        TerminalView view = newView(emulator);
        view.setTopRow(-5);

        printLines(emulator, 3);
        view.onScreenUpdated();

        // 新输出滚入 3 行，视口应停在原来的内容上（-5 - 3），而不是被拉回底部。
        assertEquals(-8, view.getTopRow());
    }

    @Test
    public void scrolled_to_history_start_clamps_at_oldest_row() {
        TerminalEmulator emulator = newEmulator();
        printLines(emulator, 20);
        TerminalView view = newView(emulator);
        int transcriptRows = emulator.getScreen().getActiveTranscriptRows();
        view.setTopRow(-transcriptRows);

        printLines(emulator, 40);
        view.onScreenUpdated();

        // 原内容已经被环形缓冲淘汰时，最多停在当前最老的一行。
        assertEquals(-emulator.getScreen().getActiveTranscriptRows(), view.getTopRow());
    }

    @Test
    public void at_bottom_keeps_following_new_output() {
        TerminalEmulator emulator = newEmulator();
        printLines(emulator, 20);
        TerminalView view = newView(emulator);

        printLines(emulator, 3);
        view.onScreenUpdated();

        assertEquals(0, view.getTopRow());
    }

    @Test
    public void scrolling_back_to_bottom_resumes_following() {
        TerminalEmulator emulator = newEmulator();
        printLines(emulator, 20);
        TerminalView view = newView(emulator);
        view.setTopRow(-5);

        printLines(emulator, 3);
        view.onScreenUpdated();
        assertEquals(-8, view.getTopRow());

        // 用户自己滚回底部后，下一批输出重新贴底。
        view.setTopRow(0);
        printLines(emulator, 2);
        view.onScreenUpdated();
        assertEquals(0, view.getTopRow());
    }
}
