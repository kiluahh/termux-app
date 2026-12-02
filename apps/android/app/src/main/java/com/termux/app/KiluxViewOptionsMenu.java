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

import com.termux.R;

/**
 * 侧栏「视图选项」浮层，照 DSH `ui-workspace` 的 `ViewOptionsMenu`：
 * 分组方式（按工作区 / 按工作区树 / 单列表）、排序方式（最近更新 / 创建时间 / 名称）、
 * 筛选会话（隐藏已归档 / 全部对话 / 仅显示已归档）。
 *
 * <p>尺寸取自 `ui-primitives` 的 `Menu.module.css`（dense）：行高 30、行内边距 `4px 8px`、
 * 图标 14、字号 13/20、分组标题 11/16 500、分隔线 `0.5px` 且左右缩进 8。
 */
final class KiluxViewOptionsMenu {

    static final int GROUP_WORKSPACE = 0;
    static final int GROUP_TREE = 1;
    static final int GROUP_FLAT = 2;

    static final int ORDER_UPDATED = 1;
    static final int ORDER_CREATED = 2;
    static final int ORDER_ALPHA = 3;

    static final int ARCHIVE_HIDE = 0;
    static final int ARCHIVE_SHOW = 1;
    static final int ARCHIVE_ONLY = 2;

    interface OnPick {
        void onPick(String id);
    }

    private KiluxViewOptionsMenu() {
    }

    static void show(Context context, View anchor, int groupBy, int orderBy, int archive, OnPick onPick) {
        PopupWindow[] popup = new PopupWindow[1];
        OnPick pickAndClose = id -> {
            if (popup[0] != null) popup[0].dismiss();
            onPick.onPick(id);
        };

        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(context, 4);
        card.setPadding(pad, pad, pad, pad);
        GradientDrawable background = new GradientDrawable();
        background.setColor(context.getColor(R.color.kilux_bg_layer_1));
        background.setCornerRadius(dp(context, 14));
        background.setStroke(Math.max(1, dp(context, 0.5f)), context.getColor(R.color.kilux_border));
        card.setBackground(background);
        card.setElevation(dp(context, 12));

        addHeading(context, card, "分组方式");
        addRow(context, card, "group-workspace", "按工作区",
            R.drawable.ic_dsh_folder_close, groupBy == GROUP_WORKSPACE, pickAndClose);
        addRow(context, card, "group-tree", "按工作区树",
            R.drawable.ic_dsh_workspace_tree_outline, groupBy == GROUP_TREE, pickAndClose);
        addRow(context, card, "group-flat", "单列表",
            R.drawable.ic_dsh_flat_list_outline, groupBy == GROUP_FLAT, pickAndClose);

        addSeparator(context, card);

        addHeading(context, card, "排序方式");
        addRow(context, card, "order-updated", "最近更新",
            R.drawable.ic_dsh_clock_outline, orderBy == ORDER_UPDATED, pickAndClose);
        addRow(context, card, "order-created", "创建时间",
            R.drawable.ic_dsh_calendar_outline, orderBy == ORDER_CREATED, pickAndClose);
        addRow(context, card, "order-alpha", "名称",
            R.drawable.ic_dsh_flat_list_outline, orderBy == ORDER_ALPHA, pickAndClose);

        addSeparator(context, card);

        addHeading(context, card, "筛选会话");
        addRow(context, card, "archive-hide", "隐藏已归档",
            R.drawable.ic_dsh_archive_off_outline, archive == ARCHIVE_HIDE, pickAndClose);
        addRow(context, card, "archive-show", "全部对话（显示已归档）",
            R.drawable.ic_dsh_queue_outline, archive == ARCHIVE_SHOW, pickAndClose);
        addRow(context, card, "archive-only", "仅显示已归档",
            R.drawable.ic_dsh_archive_check_outline, archive == ARCHIVE_ONLY, pickAndClose);

        int width = dp(context, 232);
        popup[0] = new PopupWindow(card, width, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup[0].setOutsideTouchable(true);
        popup[0].setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        card.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int height = card.getMeasuredHeight();
        int[] location = new int[2];
        anchor.getLocationOnScreen(location);
        int screenWidth = context.getResources().getDisplayMetrics().widthPixels;
        int x = location[0] + anchor.getWidth() - width;
        x = Math.max(dp(context, 8), Math.min(x, screenWidth - width - dp(context, 8)));
        int y = location[1] + anchor.getHeight() + dp(context, 4);
        int screenHeight = context.getResources().getDisplayMetrics().heightPixels;
        if (y + height > screenHeight - dp(context, 8)) {
            y = Math.max(dp(context, 8), location[1] - height - dp(context, 4));
        }
        popup[0].showAtLocation(anchor, Gravity.NO_GRAVITY, x, y);
    }

    private static void addHeading(Context context, LinearLayout card, String text) {
        TextView heading = new TextView(context);
        heading.setText(text);
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        heading.setTextColor(context.getColor(R.color.kilux_tertiary));
        heading.setPadding(dp(context, 8), dp(context, 4), dp(context, 8), dp(context, 2));
        card.addView(heading, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private static void addSeparator(Context context, LinearLayout card) {
        View separator = new View(context);
        separator.setBackgroundColor(context.getColor(R.color.kilux_border_l2));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(context, 0.5f)));
        params.setMargins(dp(context, 8), dp(context, 3), dp(context, 8), dp(context, 3));
        card.addView(separator, params);
    }

    private static void addRow(Context context, LinearLayout card, String id, String label,
                               int iconRes, boolean selected, OnPick onPick) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(context, 30));
        row.setPadding(dp(context, 8), dp(context, 4), dp(context, 8), dp(context, 4));
        row.setBackgroundResource(R.drawable.bg_menu_row);
        row.setContentDescription(label);

        ImageView icon = new ImageView(context);
        icon.setImageResource(iconRes);
        row.addView(icon, new LinearLayout.LayoutParams(dp(context, 14), dp(context, 14)));

        TextView text = new TextView(context);
        text.setText(label);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        text.setTextColor(context.getColor(R.color.kilux_text));
        text.setMaxLines(1);
        text.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textParams.leftMargin = dp(context, 6);
        row.addView(text, textParams);

        if (selected) {
            ImageView check = new ImageView(context);
            check.setImageResource(R.drawable.ic_dsh_check_outline);
            check.setColorFilter(context.getColor(R.color.kilux_text));
            LinearLayout.LayoutParams checkParams = new LinearLayout.LayoutParams(
                dp(context, 14), dp(context, 14));
            checkParams.leftMargin = dp(context, 6);
            row.addView(check, checkParams);
        }

        row.setOnClickListener(view -> onPick.onPick(id));
        card.addView(row, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
