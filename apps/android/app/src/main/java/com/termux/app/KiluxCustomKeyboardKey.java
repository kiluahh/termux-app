package com.termux.app;

import java.util.Objects;

/**
 * One key of the 7×2 custom terminal keyboard.
 *
 * <p>The title is what is shown on the button and is trimmed and truncated to
 * {@link #MAX_TITLE_LENGTH} symbols because the toolbar buttons are narrow. The content is what is
 * written to the terminal and is never altered; with {@link #isAutoEnter()} enabled a carriage
 * return is appended when the key is pressed. A key with an empty content is inert.
 */
public final class KiluxCustomKeyboardKey {

    /** Maximum number of symbols shown on a key. */
    public static final int MAX_TITLE_LENGTH = 4;

    /** Carriage return appended when "Auto Enter" is enabled. */
    public static final String AUTO_ENTER = "\r";

    private final String title;
    private final String content;
    private final boolean autoEnter;

    public KiluxCustomKeyboardKey(String title, String content, boolean autoEnter) {
        this.title = truncateTitle(title);
        this.content = content == null ? "" : content;
        this.autoEnter = autoEnter;
    }

    public String getTitle() {
        return title;
    }

    public String getContent() {
        return content;
    }

    public boolean isAutoEnter() {
        return autoEnter;
    }

    /** Whether pressing this key writes nothing to the terminal. */
    public boolean isEmpty() {
        return content.isEmpty();
    }

    /** The exact text written to the terminal when the key is pressed ("" when inert). */
    public String getTextToSend() {
        if (content.isEmpty()) return "";
        return autoEnter ? content + AUTO_ENTER : content;
    }

    private static String truncateTitle(String title) {
        if (title == null) return "";
        String trimmed = title.trim();
        int codePoints = trimmed.codePointCount(0, trimmed.length());
        if (codePoints <= MAX_TITLE_LENGTH) return trimmed;
        return trimmed.substring(0, trimmed.offsetByCodePoints(0, MAX_TITLE_LENGTH));
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof KiluxCustomKeyboardKey)) return false;
        KiluxCustomKeyboardKey other = (KiluxCustomKeyboardKey) o;
        return autoEnter == other.autoEnter
            && title.equals(other.title)
            && content.equals(other.content);
    }

    @Override
    public int hashCode() {
        return Objects.hash(title, content, autoEnter);
    }

    @Override
    public String toString() {
        return "KiluxCustomKeyboardKey{title='" + title + "', content='" + content
            + "', autoEnter=" + autoEnter + '}';
    }

}
