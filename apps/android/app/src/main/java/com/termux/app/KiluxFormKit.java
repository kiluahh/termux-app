package com.termux.app;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.termux.R;

/**
 * 模型设置里复用的一组表单控件，尺寸与配色照 DSH 的 settings 卡片：
 * 13/14sp 正文、12sp 字段标签、44dp 输入框、32dp 描边按钮。
 */
final class KiluxFormKit {

    private KiluxFormKit() {
    }

    static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static int color(Context context, int resource) {
        return context.getColor(resource);
    }

    static TextView text(Context context, String value, float size, int color, boolean medium) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        view.setTextColor(color);
        if (medium) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    static TextView title(Context context, String value) {
        return text(context, value, 16, color(context, R.color.kilux_text), true);
    }

    static TextView fieldLabel(Context context, String value) {
        TextView view = text(context, value, 12, color(context, R.color.kilux_secondary), true);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(context, 14);
        params.bottomMargin = dp(context, 6);
        view.setLayoutParams(params);
        return view;
    }

    static LinearLayout labelRow(Context context, String label, View trailing) {
        return labelRow(context, label, trailing, true);
    }

    /** 标签 + 紧跟其后的控件（如帮助圆点），不把控件推到行尾。 */
    static LinearLayout labelInline(Context context, String label, View trailing) {
        return labelRow(context, label, trailing, false);
    }

    private static LinearLayout labelRow(Context context, String label, View trailing, boolean pushEnd) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView view = text(context, label, 12, color(context, R.color.kilux_secondary), true);
        row.addView(view);
        if (pushEnd) {
            View spacer = new View(context);
            row.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        }
        if (trailing != null) row.addView(trailing);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(context, 14);
        params.bottomMargin = dp(context, 6);
        row.setLayoutParams(params);
        return row;
    }

    static TextView helpDot(Context context, String title, String body) {
        TextView help = text(context, "?", 10, color(context, R.color.kilux_secondary), false);
        help.setGravity(Gravity.CENTER);
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setStroke(Math.max(1, dp(context, 0.5f)), color(context, R.color.kilux_border_l3));
        help.setBackground(ring);
        help.setClickable(true);
        help.setFocusable(true);
        help.setContentDescription(title);
        help.setOnClickListener(view -> new android.app.AlertDialog.Builder(context)
            .setTitle(title)
            .setMessage(body)
            .setPositiveButton("知道了", null)
            .show());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(context, 14), dp(context, 14));
        params.leftMargin = dp(context, 4);
        help.setLayoutParams(params);
        return help;
    }

    static EditText input(Context context, String hint) {
        EditText input = new EditText(context);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        input.setTextColor(color(context, R.color.kilux_text));
        input.setHintTextColor(color(context, R.color.kilux_tertiary));
        input.setHint(hint);
        input.setSingleLine(true);
        input.setBackgroundResource(R.drawable.bg_settings_input);
        input.setPadding(dp(context, 12), 0, dp(context, 12), 0);
        input.setMinHeight(0);
        input.setMinimumHeight(0);
        input.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 44)));
        return input;
    }

    static TextView hint(Context context) {
        TextView view = text(context, "", 12, color(context, R.color.kilux_tertiary), false);
        view.setLineSpacing(dp(context, 3), 1f);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(context, 6);
        view.setLayoutParams(params);
        return view;
    }

    static TextView outlineButton(Context context, String label) {
        TextView button = text(context, label, 13, color(context, R.color.kilux_text), false);
        button.setGravity(Gravity.CENTER);
        button.setBackgroundResource(R.drawable.bg_settings_outline_button);
        button.setPadding(dp(context, 12), 0, dp(context, 12), 0);
        button.setClickable(true);
        button.setFocusable(true);
        return button;
    }

    static TextView primaryButton(Context context, String label) {
        TextView button = text(context, label, 13, color(context, R.color.kilux_page), false);
        button.setGravity(Gravity.CENTER);
        button.setBackgroundResource(R.drawable.bg_settings_primary_button);
        button.setPadding(dp(context, 12), 0, dp(context, 12), 0);
        button.setClickable(true);
        button.setFocusable(true);
        return button;
    }

    static TextView textButton(Context context, String label) {
        TextView button = text(context, label, 12, color(context, R.color.kilux_secondary), false);
        button.setGravity(Gravity.CENTER);
        button.setBackground(null);
        button.setPadding(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 4));
        button.setClickable(true);
        button.setFocusable(true);
        return button;
    }

    static ImageView icon(Context context, int drawable, int sizeDp, int tint) {
        ImageView view = new ImageView(context);
        view.setImageResource(drawable);
        view.setColorFilter(tint);
        view.setContentDescription(null);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            dp(context, sizeDp), dp(context, sizeDp));
        view.setLayoutParams(params);
        return view;
    }

    static LinearLayout card(Context context) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_settings_card);
        card.setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12));
        card.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return card;
    }

    static GradientDrawable roundRect(Context context, int fill, float radiusDp, int strokeColor) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(context, radiusDp));
        if (strokeColor != 0) {
            drawable.setStroke(Math.max(1, dp(context, 0.5f)), strokeColor);
        }
        return drawable;
    }

    static TextView dashedEmpty(Context context, String message) {
        TextView view = text(context, message, 12, color(context, R.color.kilux_tertiary), false);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(context, 16), dp(context, 18), dp(context, 16), dp(context, 18));
        GradientDrawable box = new GradientDrawable();
        box.setColor(color(context, R.color.kilux_bg_layer_1));
        box.setCornerRadius(dp(context, 8));
        box.setStroke(Math.max(1, dp(context, 1)), color(context, R.color.kilux_border_l3), dp(context, 5), dp(context, 4));
        view.setBackground(box);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(context, 8);
        view.setLayoutParams(params);
        return view;
    }

    static LinearLayout.LayoutParams margins(Context context, int left, int top, int right, int bottom) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(dp(context, left), dp(context, top), dp(context, right), dp(context, bottom));
        return params;
    }

    static void setMargins(View view, int left, int top, int right, int bottom) {
        ViewGroup.LayoutParams raw = view.getLayoutParams();
        if (!(raw instanceof LinearLayout.LayoutParams)) return;
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) raw;
        Context context = view.getContext();
        params.setMargins(dp(context, left), dp(context, top), dp(context, right), dp(context, bottom));
        view.setLayoutParams(params);
    }

    /**
     * 「自定义设置」折叠行：左侧 chevron，展开时旋转 90°（DSH 的 details summary）。
     * 折角与整行都可点。
     */
    static LinearLayout disclosure(Context context, String label) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(context, 10), 0, dp(context, 10));
        row.setClickable(true);
        row.setFocusable(true);
        ImageView chevron = icon(context, R.drawable.ic_dsh_chevron_right_outline, 14, color(context, R.color.kilux_secondary));
        row.addView(chevron);
        TextView text = text(context, label, 13, color(context, R.color.kilux_text), false);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        textParams.leftMargin = dp(context, 6);
        row.addView(text, textParams);
        row.setTag(chevron);
        return row;
    }

    static void setDisclosureOpen(LinearLayout row, boolean open) {
        Object tag = row.getTag();
        if (tag instanceof ImageView) {
            ((ImageView) tag).setRotation(open ? 90f : 0f);
        }
    }

    static TextView selectBox(Context context, String value) {
        TextView view = text(context, value, 14, color(context, R.color.kilux_text), false);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setSingleLine(true);
        view.setEllipsize(android.text.TextUtils.TruncateAt.END);
        view.setBackgroundResource(R.drawable.bg_settings_input);
        view.setPadding(dp(context, 12), 0, dp(context, 32), 0);
        view.setClickable(true);
        view.setFocusable(true);
        view.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 44)));
        return view;
    }

    /** 给 selectBox 叠一个右侧折角（用 FrameLayout 包一层）。 */
    static android.widget.FrameLayout selectBoxWithChevron(Context context, TextView box) {
        android.widget.FrameLayout frame = new android.widget.FrameLayout(context);
        frame.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 44)));
        frame.addView(box, new android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ImageView chevron = icon(context, R.drawable.ic_dsh_chevron_down_outline, 14, color(context, R.color.kilux_tertiary));
        android.widget.FrameLayout.LayoutParams params = new android.widget.FrameLayout.LayoutParams(
            dp(context, 14), dp(context, 14), Gravity.END | Gravity.CENTER_VERTICAL);
        params.rightMargin = dp(context, 12);
        frame.addView(chevron, params);
        chevron.setClickable(false);
        frame.setOnClickListener(view -> box.performClick());
        return frame;
    }

    static void fullWidth(View view) {
        view.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    static View spacer(Context context, int heightDp) {
        View view = new View(context);
        view.setLayoutParams(new LinearLayout.LayoutParams(1, dp(context, heightDp)));
        return view;
    }
}
