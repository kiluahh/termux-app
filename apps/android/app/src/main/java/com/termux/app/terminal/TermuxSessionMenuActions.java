package com.termux.app.terminal;

/**
 * The items of the terminal session long-press menu, in the order the user sees them.
 *
 * <p>The drawer used to open the rename dialog directly on long-press; it now shows a small
 * context menu with Rename, Export transcript and End session.
 */
public final class TermuxSessionMenuActions {

    public static final int ACTION_NONE = -1;
    public static final int ACTION_RENAME = 0;
    public static final int ACTION_EXPORT_TRANSCRIPT = 1;
    public static final int ACTION_END_SESSION = 2;

    /** Number of entries in the long-press menu. */
    public static final int ITEM_COUNT = 3;

    private TermuxSessionMenuActions() {
    }

    /** Maps an {@code AlertDialog.setItems} index to its action, or {@link #ACTION_NONE}. */
    public static int actionAt(int itemIndex) {
        switch (itemIndex) {
            case 0:
                return ACTION_RENAME;
            case 1:
                return ACTION_EXPORT_TRANSCRIPT;
            case 2:
                return ACTION_END_SESSION;
            default:
                return ACTION_NONE;
        }
    }

    /**
     * Title of the session menu: the user given session name if there is one, otherwise the title
     * reported by the running program, otherwise the provided fallback.
     */
    public static String dialogTitle(String sessionName, String terminalTitle, String fallback) {
        if (!isBlank(sessionName)) return sessionName;
        if (!isBlank(terminalTitle)) return terminalTitle;
        return fallback;
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

}
