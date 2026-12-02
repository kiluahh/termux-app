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

import com.termux.R;

/** 工作区行的「⋯」菜单，照 DSH 的 workspace context menu：置顶 / 复制路径 / 重命名 / 删除。 */
final class KiluxWorkspaceMenu {

    interface OnPick {
        void onPick(int action);
    }

    static final int ACTION_PIN = 0;
    static final int ACTION_COPY = 1;
    static final int ACTION_RENAME = 2;
    static final int ACTION_DELETE = 3;

    private KiluxWorkspaceMenu() {
    }

    static void show(Context context, View anchor, boolean pinned, OnPick onPick) {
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
        java.util.function.IntConsumer pick = action -> {
            if (popup[0] != null) popup[0].dismiss();
            onPick.onPick(action);
        };
        addRow(context, card, pinned ? "取消置顶" : "置顶工作区",
            pinned ? R.drawable.ic_dsh_pin_fill : R.drawable.ic_dsh_pin_outline,
            () -> pick.accept(ACTION_PIN), false);
        addRow(context, card, "复制工作区路径", R.drawable.ic_dsh_copy_outline,
            () -> pick.accept(ACTION_COPY), false);
        addRow(context, card, "重命名工作区", R.drawable.ic_dsh_edit,
            () -> pick.accept(ACTION_RENAME), false);
        addRow(context, card, "删除工作区", R.drawable.ic_dsh_trash,
            () -> pick.accept(ACTION_DELETE), true);

        popup[0] = new PopupWindow(card, dp(context, 210), ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup[0].setOutsideTouchable(true);
        popup[0].setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        card.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int height = card.getMeasuredHeight();
        int[] location = new int[2];
        anchor.getLocationOnScreen(location);
        int width = dp(context, 210);
        int x = Math.max(dp(context, 8), location[0] + anchor.getWidth() - width);
        int y = location[1] + anchor.getHeight() + dp(context, 4);
        popup[0].showAtLocation(anchor, Gravity.NO_GRAVITY, x, y);
    }

    private static void addRow(Context context, LinearLayout card, String label, int iconRes,
                               Runnable onPick, boolean danger) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(context, 10), dp(context, 10), dp(context, 10), dp(context, 10));

        ImageView icon = new ImageView(context);
        icon.setImageResource(iconRes);
        if (danger) icon.setColorFilter(context.getColor(R.color.kilux_error));
        row.addView(icon, new LinearLayout.LayoutParams(dp(context, 16), dp(context, 16)));

        TextView text = new TextView(context);
        text.setText(label);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        text.setTextColor(context.getColor(danger ? R.color.kilux_error : R.color.kilux_text));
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
