package com.termux.api.apis;

import android.view.KeyEvent;

import com.termux.terminal.KeyHandler;

import java.util.Locale;

/**
 * 把 Agent 要注入的文本和按键翻译成写进 pty 的字符串。
 *
 * <p>按键写法是 {@code ctrl+c}、{@code alt+shift+up}、{@code f5}、{@code esc}：
 * 修饰符可以叠，大小写不限。普通字符走 {@code text}；这里是给控制键和功能键用的。
 *
 * <p>功能键的序列交给 Termux 自己的 {@link KeyHandler}，所以 vim 这类会切换
 * 「应用光标键模式」的程序收到的序列和手敲键盘时完全一致。
 */
public final class TerminalInput {

    private TerminalInput() {}

    /** text 原样追加，keys 按顺序翻译后追加。 */
    public static String encode(String text, String[] keys, boolean cursorApp, boolean keypadApp) {
        StringBuilder out = new StringBuilder();
        if (text != null) out.append(text);
        if (keys != null) {
            for (String spec : keys) out.append(key(spec, cursorApp, keypadApp));
        }
        return out.toString();
    }

    /** 翻译一个组合键，例如 {@code ctrl+c}。 */
    static String key(String spec, boolean cursorApp, boolean keypadApp) {
        if (spec == null) throw new IllegalArgumentException("empty key");
        String normalized = spec.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) throw new IllegalArgumentException("empty key");

        String[] parts = normalized.split("\\+", -1);
        int mods = 0;
        for (int i = 0; i < parts.length - 1; i++) {
            switch (parts[i].trim()) {
                case "ctrl":
                    mods |= KeyHandler.KEYMOD_CTRL;
                    break;
                case "alt":
                    mods |= KeyHandler.KEYMOD_ALT;
                    break;
                case "shift":
                    mods |= KeyHandler.KEYMOD_SHIFT;
                    break;
                default:
                    throw new IllegalArgumentException(
                        "unknown modifier `" + parts[i].trim() + "` in `" + spec + "`");
            }
        }

        String name = parts[parts.length - 1].trim();
        int code = keyCode(name);
        if (code < 0) throw new IllegalArgumentException("unknown key `" + name + "` in `" + spec + "`");
        if (isTypingKey(code)) return typingKey(code, mods, spec);

        String sequence = KeyHandler.getCode(code, mods, cursorApp, keypadApp);
        if (sequence == null) {
            throw new IllegalArgumentException("unsupported key combination `" + spec + "`");
        }
        return sequence;
    }

    private static boolean isTypingKey(int code) {
        return (code >= KeyEvent.KEYCODE_A && code <= KeyEvent.KEYCODE_Z)
            || (code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9)
            || code == KeyEvent.KEYCODE_SPACE;
    }

    /** 字母/数字/空格：KeyHandler 不管这些，按终端惯例自己算。 */
    private static String typingKey(int code, int mods, String spec) {
        char base;
        if (code >= KeyEvent.KEYCODE_A && code <= KeyEvent.KEYCODE_Z) {
            base = (char) ('a' + (code - KeyEvent.KEYCODE_A));
        } else if (code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9) {
            base = (char) ('0' + (code - KeyEvent.KEYCODE_0));
        } else {
            base = ' ';
        }

        boolean ctrl = (mods & KeyHandler.KEYMOD_CTRL) != 0;
        boolean alt = (mods & KeyHandler.KEYMOD_ALT) != 0;
        boolean shift = (mods & KeyHandler.KEYMOD_SHIFT) != 0;
        String escape = alt ? "\u001b" : "";

        if (ctrl) {
            int control;
            if (base >= 'a' && base <= 'z') {
                control = base - 'a' + 1;
            } else if (base == ' ') {
                control = 0;
            } else {
                throw new IllegalArgumentException("`" + spec + "` has no control code");
            }
            return escape + (char) control;
        }

        if (shift) {
            char shifted = Character.toUpperCase(base);
            if (shifted == base && base != ' ') {
                throw new IllegalArgumentException("`" + spec + "` has no shifted form");
            }
            return escape + shifted;
        }
        return escape + base;
    }

    /** 键名到 Android keycode；不认识的返回 -1。 */
    private static int keyCode(String name) {
        if (name.length() == 1) {
            char c = name.charAt(0);
            if (c >= 'a' && c <= 'z') return KeyEvent.KEYCODE_A + (c - 'a');
            if (c >= '0' && c <= '9') return KeyEvent.KEYCODE_0 + (c - '0');
        }
        switch (name) {
            case "space":
                return KeyEvent.KEYCODE_SPACE;
            case "tab":
                return KeyEvent.KEYCODE_TAB;
            case "esc":
            case "escape":
                return KeyEvent.KEYCODE_ESCAPE;
            case "enter":
            case "return":
                return KeyEvent.KEYCODE_ENTER;
            case "backspace":
                return KeyEvent.KEYCODE_DEL;
            case "delete":
            case "del":
                return KeyEvent.KEYCODE_FORWARD_DEL;
            case "insert":
            case "ins":
                return KeyEvent.KEYCODE_INSERT;
            case "home":
                return KeyEvent.KEYCODE_MOVE_HOME;
            case "end":
                return KeyEvent.KEYCODE_MOVE_END;
            case "pageup":
            case "pgup":
            case "page_up":
                return KeyEvent.KEYCODE_PAGE_UP;
            case "pagedown":
            case "pgdn":
            case "page_down":
                return KeyEvent.KEYCODE_PAGE_DOWN;
            case "up":
                return KeyEvent.KEYCODE_DPAD_UP;
            case "down":
                return KeyEvent.KEYCODE_DPAD_DOWN;
            case "left":
                return KeyEvent.KEYCODE_DPAD_LEFT;
            case "right":
                return KeyEvent.KEYCODE_DPAD_RIGHT;
            default:
                break;
        }
        if (name.length() >= 2 && name.charAt(0) == 'f') {
            try {
                int n = Integer.parseInt(name.substring(1));
                if (n >= 1 && n <= 12) return KeyEvent.KEYCODE_F1 + (n - 1);
            } catch (NumberFormatException ignored) {
                // fall through to -1
            }
        }
        return -1;
    }
}
