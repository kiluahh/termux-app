package com.termux.app;

import com.termux.R;

/** 会话置顶动作的图标与文案：未置顶空心，已置顶实心。 */
final class KiluxPin {

    private KiluxPin() {
    }

    static int iconRes(boolean pinned) {
        return pinned ? R.drawable.ic_dsh_pin_fill : R.drawable.ic_dsh_pin_outline;
    }

    static String actionLabel(boolean pinned) {
        return pinned ? "取消置顶" : "置顶会话";
    }
}
