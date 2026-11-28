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

import java.util.List;

/**
 * 输入卡「＋」弹出的命令菜单，分组与顺序照 DSH 的 command 字典：
 * 添加（文件 / 目标 / 计划 / 反馈）和指令（压缩 / 权限 / 模型 / 下载日志）。
 *
 * <p>行样式取自 {@code ui-commands/src/client/PopupSelectView.module.css}：
 * 行内边距 `5px 7px`、圆角 12、字号 12、图标 14、右侧说明 11sp tertiary。
 */
final class KiluxCommandMenu {

    interface OnPick {
        void onPick(String id);
    }

    /** 一行命令：id、中文名、拉丁名、右侧说明、图标。 */
    private static final class Entry {
        final String id;
        final String label;
        final String latin;
        final String detail;
        final int icon;

        Entry(String id, String label, String latin, String detail, int icon) {
            this.id = id;
            this.label = label;
            this.latin = latin;
            this.detail = detail;
            this.icon = icon;
        }
    }

    private static final List<Entry> ADD = List.of(
        new Entry("file", "文件", "file", "打开系统文件选择器", R.drawable.ic_dsh_file_outline),
        new Entry("goal", "目标", "goal", "设置或查看长期任务目标", R.drawable.ic_dsh_bullseye_outline),
        new Entry("plan", "计划", "plan", "进入或退出计划模式", R.drawable.ic_dsh_checklist_outline)
    );

    private static final List<Entry> COMMANDS = List.of(
        new Entry("copy-markdown", "复制会话为 Markdown", "", "复制到剪贴板",
            R.drawable.ic_dsh_copy_outline),
        new Entry("compact", "压缩", "compact", "压缩以上对话内容", R.drawable.ic_dsh_circle_outline),
        new Entry("permission", "权限", "permission", "切换权限预设（沙箱模式与审批策略）", R.drawable.ic_perm_workspace_write),
        new Entry("model", "模型", "model", "选择本会话使用的模型", R.drawable.ic_dsh_code_outline),
        new Entry("export", "下载日志", "export", "将当前会话内容导出为 ZIP", R.drawable.ic_dsh_download_outline)
    );

    private KiluxCommandMenu() {
    }

    static void show(Context context, View anchor, OnPick onPick) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(context, 6);
        card.setPadding(pad, pad, pad, pad);
        GradientDrawable background = new GradientDrawable();
        background.setColor(context.getColor(R.color.kilux_bg_layer_1));
        background.setCornerRadius(dp(context, 16));
        background.setStroke(Math.max(1, dp(context, 0.5f)), context.getColor(R.color.kilux_border));
        card.setBackground(background);
        card.setElevation(dp(context, 12));

        PopupWindow[] popup = new PopupWindow[1];
        OnPick pickAndClose = id -> {
            if (popup[0] != null) popup[0].dismiss();
            onPick.onPick(id);
        };
        addSection(context, card, "添加", ADD, pickAndClose);
        addSection(context, card, "指令", COMMANDS, pickAndClose);

        popup[0] = new PopupWindow(card,
            dp(context, 300), ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup[0].setOutsideTouchable(true);
        popup[0].setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        card.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int height = card.getMeasuredHeight();
        int[] location = new int[2];
        anchor.getLocationOnScreen(location);
        int x = Math.max(dp(context, 8), location[0] - dp(context, 6));
        int y = Math.max(dp(context, 8), location[1] - height - dp(context, 8));
        popup[0].showAtLocation(anchor, Gravity.NO_GRAVITY, x, y);
    }

    private static void addSection(Context context, LinearLayout card, String title,
                                   List<Entry> entries, OnPick onPick) {
        TextView header = new TextView(context);
        header.setText(title);
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        header.setTextColor(context.getColor(R.color.kilux_tertiary));
        header.setPadding(dp(context, 7), dp(context, 8), dp(context, 7), dp(context, 4));
        card.addView(header, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        for (Entry entry : entries) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(context, 7), dp(context, 5), dp(context, 7), dp(context, 5));

            ImageView icon = new ImageView(context);
            icon.setImageResource(entry.icon);
            row.addView(icon, new LinearLayout.LayoutParams(dp(context, 14), dp(context, 14)));

            TextView label = new TextView(context);
            label.setText(entry.label);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            label.setTextColor(context.getColor(R.color.kilux_text));
            LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            labelParams.leftMargin = dp(context, 6);
            row.addView(label, labelParams);

            if (!entry.latin.isEmpty()) {
                TextView latin = new TextView(context);
                latin.setText(entry.latin);
                latin.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                latin.setTextColor(context.getColor(R.color.kilux_tertiary));
                LinearLayout.LayoutParams latinParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                latinParams.leftMargin = dp(context, 4);
                row.addView(latin, latinParams);
            }

            TextView detail = new TextView(context);
            detail.setText(entry.detail);
            detail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            detail.setTextColor(context.getColor(R.color.kilux_tertiary));
            detail.setGravity(Gravity.END);
            detail.setMaxLines(1);
            detail.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams detailParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            detailParams.leftMargin = dp(context, 8);
            row.addView(detail, detailParams);

            row.setBackgroundResource(R.drawable.bg_menu_row);
            row.setOnClickListener(view -> {
                onPick.onPick(entry.id);
            });
            card.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    private static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
