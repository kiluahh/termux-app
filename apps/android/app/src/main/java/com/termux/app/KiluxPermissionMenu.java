package com.termux.app;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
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
 * 权限选择弹层：对齐 DSH 的 PermissionSelect 菜单 —— 每行是「盾牌 + 名称」，
 * 当前档右边一个勾，卡片 16dp 圆角 + 0.5dp 描边，绝对定位在触发器的上方。
 */
final class KiluxPermissionMenu {

    interface OnPick {
        void onPick(String preset);
    }

    private KiluxPermissionMenu() {
    }

    static void show(Context context, View anchor, List<String> values, List<String> labels,
                     String current, OnPick onPick) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(context, 6), dp(context, 6), dp(context, 6), dp(context, 6));
        GradientDrawable background = new GradientDrawable();
        background.setColor(context.getColor(R.color.kilux_bg_layer_1));
        background.setCornerRadius(dp(context, 16));
        background.setStroke(Math.max(1, dp(context, 0.5f)), context.getColor(R.color.kilux_border));
        card.setBackground(background);
        card.setElevation(dp(context, 8));

        PopupWindow popup = new PopupWindow(card,
            dp(context, 220), ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setOutsideTouchable(true);
        popup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));

        for (int index = 0; index < values.size(); index += 1) {
            String value = values.get(index);
            boolean selected = value.equals(current);
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(context, 10), dp(context, 10), dp(context, 10), dp(context, 10));

            ImageView icon = new ImageView(context);
            icon.setImageResource(iconOf(value));
            row.addView(icon, new LinearLayout.LayoutParams(dp(context, 16), dp(context, 16)));

            TextView label = new TextView(context);
            label.setText(labels.get(index));
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            label.setTextColor(context.getColor(R.color.kilux_text));
            label.setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
            LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            labelParams.leftMargin = dp(context, 10);
            row.addView(label, labelParams);

            if (selected) {
                TextView check = new TextView(context);
                check.setText("✓");
                check.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                check.setTextColor(context.getColor(R.color.kilux_text));
                LinearLayout.LayoutParams checkParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                checkParams.leftMargin = dp(context, 14);
                row.addView(check, checkParams);
            }

            row.setOnClickListener(view -> {
                // 先关菜单再提交，避免弹层停留在旧选项上（DSH 选完即收起）。
                popup.dismiss();
                onPick.onPick(value);
            });
            card.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        card.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int height = card.getMeasuredHeight();
        popup.showAsDropDown(anchor, 0, -anchor.getHeight() - height - dp(context, 8));
    }

    private static int iconOf(String preset) {
        switch (preset) {
            case "read-only":
                return R.drawable.ic_perm_read_only;
            case "danger-full-access":
                return R.drawable.ic_perm_full_access;
            default:
                return R.drawable.ic_perm_workspace_write;
        }
    }

    private static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
