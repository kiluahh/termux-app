package com.termux.app;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;

import java.util.List;

import com.termux.R;

/**
 * 会话的右键菜单，按 DSH 侧栏的顺序与图标排：
 * 置顶会话 / 重命名 / 分叉会话 / 复制会话为 Markdown / 复制 Session ID / 在应用中打开 / 归档会话。
 *
 * <p>浮层是 16dp 圆角白卡 + 柔阴影，靠右对齐到被点的行（DSH 的菜单位置）。
 */
final class KiluxSessionMenu {

    interface OnPick {
        void onPick(int action);
    }

    static final int ACTION_PIN = 0;
    static final int ACTION_RENAME = 1;
    static final int ACTION_FORK = 2;
    static final int ACTION_COPY_ID = 3;
    static final int ACTION_OPEN_IN_APP = 4;
    static final int ACTION_ARCHIVE = 5;
    static final int ACTION_COPY_MARKDOWN = 6;

    private KiluxSessionMenu() {
    }

    static void show(Context context, View anchor, boolean pinned, boolean archived, OnPick onPick) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(context, 6);
        card.setPadding(pad, pad, pad, pad);
        GradientDrawable background = new GradientDrawable();
        background.setColor(context.getColor(R.color.kilux_bg_layer_1));
        background.setCornerRadius(dp(context, 16));
        background.setStroke(Math.max(1, dp(context, 0.5f)), context.getColor(R.color.kilux_border));
        card.setBackground(background);
        card.setElevation(dp(context, 10));

        PopupWindow[] popup = new PopupWindow[1];
        java.util.function.IntConsumer pickAndClose = action -> {
            if (popup[0] != null) popup[0].dismiss();
            onPick.onPick(action);
        };
        addRow(context, card, KiluxPin.actionLabel(pinned), KiluxPin.iconRes(pinned),
            () -> pickAndClose.accept(ACTION_PIN));
        addRow(context, card, "重命名", R.drawable.ic_dsh_edit,
            () -> pickAndClose.accept(ACTION_RENAME));
        addRow(context, card, "分叉会话", R.drawable.ic_dsh_branch_outline,
            () -> pickAndClose.accept(ACTION_FORK));
        addRow(context, card, "复制会话为 Markdown", R.drawable.ic_dsh_copy_outline,
            () -> pickAndClose.accept(ACTION_COPY_MARKDOWN));
        addRow(context, card, "复制 Session ID", R.drawable.ic_dsh_copy_outline,
            () -> pickAndClose.accept(ACTION_COPY_ID));
        addRow(context, card, "在应用中打开", R.drawable.ic_dsh_open_in_app,
            () -> pickAndClose.accept(ACTION_OPEN_IN_APP));
        addRow(context, card, archived ? "取消归档" : "归档会话", R.drawable.ic_dsh_archive,
            () -> pickAndClose.accept(ACTION_ARCHIVE));

        popup[0] = new PopupWindow(card,
            dp(context, 210), ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup[0].setOutsideTouchable(true);
        popup[0].setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        card.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int height = card.getMeasuredHeight();
        int[] location = new int[2];
        anchor.getLocationOnScreen(location);
        int width = dp(context, 210);
        int x = location[0] + anchor.getWidth() - width - dp(context, 8);
        int y = location[1] + anchor.getHeight() / 2 - height / 2;
        popup[0].showAtLocation(anchor, Gravity.NO_GRAVITY, Math.max(0, x), Math.max(0, y));
    }

    private static void addRow(Context context, LinearLayout card, String label, int iconRes,
                               Runnable onPick) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(context, 10), dp(context, 10), dp(context, 10), dp(context, 10));

        ImageView icon = new ImageView(context);
        icon.setImageResource(iconRes);
        row.addView(icon, new LinearLayout.LayoutParams(dp(context, 16), dp(context, 16)));

        TextView text = new TextView(context);
        text.setText(label);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        text.setTextColor(context.getColor(R.color.kilux_text));
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        textParams.leftMargin = dp(context, 10);
        row.addView(text, textParams);

        row.setOnClickListener(view -> onPick.run());
        card.addView(row, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
