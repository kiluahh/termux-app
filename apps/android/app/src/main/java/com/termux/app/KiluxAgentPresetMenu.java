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
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

import com.termux.R;

/**
 * 新会话的 Agent 预设菜单，对齐 DSH 的预设下拉：标题 + 说明，当前项打勾。
 * 点选后先关菜单，再把预设写到当前会话。
 */
final class KiluxAgentPresetMenu {

    interface OnPick {
        void onPick(String id);
    }

    private KiluxAgentPresetMenu() {
    }

    static void show(Context context, View anchor, List<KiluxClient.PresetInfo> presets,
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

        PopupWindow[] popupHolder = new PopupWindow[1];
        for (KiluxClient.PresetInfo preset : presets) {
            boolean selected = preset.id.equals(current);
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10));

            LinearLayout titleRow = new LinearLayout(context);
            titleRow.setOrientation(LinearLayout.HORIZONTAL);
            titleRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView title = new TextView(context);
            title.setText(preset.title);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            title.setTextColor(context.getColor(R.color.kilux_text));
            title.setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
            titleRow.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (selected) {
                TextView check = new TextView(context);
                check.setText("✓");
                check.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                check.setTextColor(context.getColor(R.color.kilux_text));
                titleRow.addView(check);
            }
            row.addView(titleRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            if (!preset.description.isEmpty()) {
                TextView description = new TextView(context);
                description.setText(preset.description);
                description.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                description.setTextColor(context.getColor(R.color.kilux_tertiary));
                description.setLineSpacing(0, 1.25f);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                params.topMargin = dp(context, 3);
                row.addView(description, params);
            }

            row.setOnClickListener(view -> {
                if (popupHolder[0] != null) popupHolder[0].dismiss();
                onPick.onPick(preset.id);
            });
            card.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.addView(card, new ScrollView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        int width = dp(context, 300);
        int maxHeight = dp(context, 420);
        scroll.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST));
        int height = Math.min(scroll.getMeasuredHeight(), maxHeight);

        PopupWindow popup = new PopupWindow(scroll, width, height, true);
        popup.setOutsideTouchable(true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        popupHolder[0] = popup;
        popup.showAsDropDown(anchor, 0, dp(context, 6));
    }

    private static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
