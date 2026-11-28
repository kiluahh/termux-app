package com.termux.app;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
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
 * 新会话界面的工作区下拉：只列**已有工作区**，和 DSH 的新会话工作区选择一致。
 * 不负责侧栏的工作区过滤/分组，也不是文件系统目录选择器。
 */
final class KiluxWorkspacePickerMenu {

    interface OnPick {
        void onPick(String path);
    }

    private KiluxWorkspacePickerMenu() {
    }

    static void show(Context context, View anchor, List<String> paths, List<String> labels,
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

        PopupWindow[] holder = new PopupWindow[1];
        for (int index = 0; index < paths.size(); index += 1) {
            String path = paths.get(index);
            String label = labels.get(index);
            boolean selected = path.equals(current);
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10));

            ImageView icon = new ImageView(context);
            icon.setImageResource(R.drawable.ic_dsh_folder_close);
            row.addView(icon, new LinearLayout.LayoutParams(dp(context, 16), dp(context, 16)));

            LinearLayout texts = new LinearLayout(context);
            texts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            textParams.leftMargin = dp(context, 10);
            row.addView(texts, textParams);

            TextView title = new TextView(context);
            title.setText(label);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            title.setTextColor(context.getColor(R.color.kilux_text));
            title.setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
            texts.addView(title);

            TextView detail = new TextView(context);
            detail.setText(path);
            detail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            detail.setTextColor(context.getColor(R.color.kilux_tertiary));
            detail.setSingleLine(true);
            detail.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            LinearLayout.LayoutParams detailParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            detailParams.topMargin = dp(context, 1);
            texts.addView(detail, detailParams);

            if (selected) {
                TextView check = new TextView(context);
                check.setText("✓");
                check.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                check.setTextColor(context.getColor(R.color.kilux_text));
                LinearLayout.LayoutParams checkParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                checkParams.leftMargin = dp(context, 8);
                row.addView(check, checkParams);
            }

            row.setOnClickListener(view -> {
                if (holder[0] != null) holder[0].dismiss();
                onPick.onPick(path);
            });
            card.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        int width = dp(context, 300);
        card.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.UNSPECIFIED);
        PopupWindow popup = new PopupWindow(card, width, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setOutsideTouchable(true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        holder[0] = popup;
        popup.showAsDropDown(anchor, 0, dp(context, 6));
    }

    private static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
