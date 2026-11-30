package com.termux.shared.termux.interact;

import android.util.TypedValue;
import android.widget.Button;

import androidx.appcompat.app.AlertDialog;

/**
 * 对话框按钮配色：取对话框自己内容区的文字色（{@code colorOnSurface}），不另造颜色。
 *
 * <p>Material 的按钮默认取基主题的 {@code colorPrimary}/{@code colorSecondary}，本项目
 * 继承的是浅色基主题，深色对话框上会画成近黑色。标题色不能直接借：白天模式下标题在
 * 深色标题栏上是白的，而按钮坐在白色内容区，照搬就变成白字白底。内容区的文字色由
 * {@code colorOnSurface} 决定（白天黑、夜晚白），按钮和正文同一层，用它最稳，
 * 也不需要硬编码任何色值。
 */
public final class AlertDialogUtils {

    private AlertDialogUtils() {
    }

    /** 把正/负/中性按钮的文字色设成对话框内容区的文字色。 */
    public static void tintButtonsLikeBody(AlertDialog dialog) {
        if (dialog == null) return;
        Integer color = bodyTextColor(dialog);
        if (color == null) return;
        for (int which : new int[]{
            AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL}) {
            Button button = dialog.getButton(which);
            if (button != null) button.setTextColor(color);
        }
    }

    private static Integer bodyTextColor(AlertDialog dialog) {
        TypedValue value = new TypedValue();
        boolean resolved = dialog.getContext().getTheme()
            .resolveAttribute(com.google.android.material.R.attr.colorOnSurface, value, true);
        if (resolved) return value.data;
        android.widget.TextView message = dialog.findViewById(android.R.id.message);
        return message == null ? null : message.getCurrentTextColor();
    }
}
