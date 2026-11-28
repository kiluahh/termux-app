package com.termux.app;

import android.app.Activity;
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
import android.widget.Switch;
import android.widget.TextView;

import com.termux.R;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 输入框里的模型触发器，照 DSH 的 ModelSelect：
 * 点开后是「模型 / 推理等级」两行；模型行按提供商分组列出目录，
 * 推理等级行列出当前模型支持的档位（Off/Low/High/Max）。切换后立即写回内核。
 */
final class KiluxModelMenu {

    interface OnSelect {
        void onSelect(String provider, String model, String effort);
    }

    interface OnToggleSubagents {
        void onToggle(boolean enabled);
    }

    private final Activity host;
    private final View anchor;
    private final List<KiluxClient.ModelOption> models;
    private final String provider;
    private final String model;
    private final String reasoning;
    private final boolean subagents;
    private final OnSelect onSelect;
    private final OnToggleSubagents onSubagents;

    private PopupWindow popup;
    private LinearLayout card;
    private LinearLayout content;

    private KiluxModelMenu(Activity host, View anchor, List<KiluxClient.ModelOption> models,
                           String provider, String model, String reasoning, boolean subagents,
                           OnSelect onSelect, OnToggleSubagents onSubagents) {
        this.host = host;
        this.anchor = anchor;
        this.models = models == null ? new ArrayList<>() : models;
        this.provider = provider == null ? "" : provider;
        this.model = model == null ? "" : model;
        this.reasoning = reasoning == null ? "" : reasoning;
        this.subagents = subagents;
        this.onSelect = onSelect;
        this.onSubagents = onSubagents;
    }

    static void show(Activity host, View anchor, List<KiluxClient.ModelOption> models,
                     String provider, String model, String reasoning, boolean subagents,
                     OnSelect onSelect, OnToggleSubagents onSubagents) {
        new KiluxModelMenu(host, anchor, models, provider, model, reasoning, subagents,
            onSelect, onSubagents).open();
    }

    private void open() {
        int pad = KiluxFormKit.dp(host, 6);
        card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(pad, pad, pad, pad);
        GradientDrawable background = new GradientDrawable();
        background.setColor(KiluxFormKit.color(host, R.color.kilux_bg_layer_1));
        background.setCornerRadius(KiluxFormKit.dp(host, 16));
        background.setStroke(Math.max(1, KiluxFormKit.dp(host, 0.5f)),
            KiluxFormKit.color(host, R.color.kilux_border));
        card.setBackground(background);
        card.setElevation(KiluxFormKit.dp(host, 10));

        content = new LinearLayout(host);
        content.setOrientation(LinearLayout.VERTICAL);
        card.addView(content, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        popup = new PopupWindow(card, KiluxFormKit.dp(host, 280),
            ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setOutsideTouchable(true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        showRoot();
        card.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        layoutCard(card.getMeasuredHeight());
        popup.showAtLocation(anchor, Gravity.NO_GRAVITY, x(), y(card.getMeasuredHeight()));
    }

    private int x() {
        int[] location = new int[2];
        anchor.getLocationOnScreen(location);
        int width = KiluxFormKit.dp(host, 280);
        return Math.max(KiluxFormKit.dp(host, 8),
            location[0] + anchor.getWidth() - width);
    }

    private int y(int height) {
        int[] location = new int[2];
        anchor.getLocationOnScreen(location);
        return Math.max(KiluxFormKit.dp(host, 8), location[1] - height - KiluxFormKit.dp(host, 8));
    }

    private void layoutCard(int height) {
        if (popup == null) return;
        popup.update(x(), y(height), KiluxFormKit.dp(host, 280), height);
    }

    private void showRoot() {
        content.removeAllViews();
        content.addView(cell("模型", currentColor() == null ? "" : currentModelName(), () -> showModels()));
        content.addView(cell("推理等级", effortLabel(), () -> showEfforts()));
        content.addView(switchRow("启用智能体团队协作", subagents, enabled -> {
            if (onSubagents != null) onSubagents.onToggle(enabled);
            dismiss();
        }));
        resize();
    }

    private void showModels() {
        content.removeAllViews();
        content.addView(header("模型", this::showRoot));
        KiluxProviderDialog.MaxHeightScrollView scroll = new KiluxProviderDialog.MaxHeightScrollView(host);
        scroll.setMaxHeight(KiluxFormKit.dp(host, 380));
        LinearLayout list = new LinearLayout(host);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);

        Map<String, List<KiluxClient.ModelOption>> groups = new LinkedHashMap<>();
        for (KiluxClient.ModelOption option : models) {
            String key = option.providerName == null || option.providerName.isEmpty()
                ? option.provider : option.providerName;
            groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(option);
        }
        if (groups.isEmpty()) {
            TextView empty = KiluxFormKit.text(host, "模型选择器中将不显示任何模型；目录外 ID 仍可直接发送。",
                12, KiluxFormKit.color(host, R.color.kilux_tertiary), false);
            empty.setPadding(KiluxFormKit.dp(host, 12), KiluxFormKit.dp(host, 12),
                KiluxFormKit.dp(host, 12), KiluxFormKit.dp(host, 12));
            list.addView(empty);
        }
        for (Map.Entry<String, List<KiluxClient.ModelOption>> group : groups.entrySet()) {
            TextView heading = KiluxFormKit.text(host, group.getKey(), 11,
                KiluxFormKit.color(host, R.color.kilux_tertiary), true);
            heading.setPadding(KiluxFormKit.dp(host, 12), KiluxFormKit.dp(host, 8),
                KiluxFormKit.dp(host, 12), KiluxFormKit.dp(host, 4));
            list.addView(heading);
            for (KiluxClient.ModelOption option : group.getValue()) {
                boolean selected = option.provider.equals(provider) && option.id.equals(model);
                list.addView(optionRow(option.name == null || option.name.isEmpty()
                    ? displayModel(option.id) : option.name, selected, () -> {
                    if (onSelect != null) onSelect.onSelect(option.provider, option.id, null);
                    dismiss();
                }));
            }
        }
        content.addView(scroll, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        resize();
    }

    private void showEfforts() {
        content.removeAllViews();
        content.addView(header("推理等级", this::showRoot));
        KiluxClient.ModelOption current = findCurrent();
        List<KiluxClient.EffortInfo> efforts = current == null
            ? new ArrayList<>() : current.reasoning.efforts;
        if (efforts.isEmpty()) {
            TextView empty = KiluxFormKit.text(host, "当前模型未提供推理等级。",
                12, KiluxFormKit.color(host, R.color.kilux_tertiary), false);
            empty.setPadding(KiluxFormKit.dp(host, 12), KiluxFormKit.dp(host, 12),
                KiluxFormKit.dp(host, 12), KiluxFormKit.dp(host, 12));
            content.addView(empty);
        } else {
            String effective = effectiveEffort(current);
            for (KiluxClient.EffortInfo effort : efforts) {
                boolean selected = effort.id.equals(effective);
                View row = optionRow(effort.name == null || effort.name.isEmpty()
                    ? effort.id : effort.name, selected, () -> {
                    if (onSelect != null) {
                        onSelect.onSelect(provider, model,
                            effort.id.equals(current.reasoning.defaultEffort) ? null : effort.id);
                    }
                    dismiss();
                });
                content.addView(row);
            }
        }
        resize();
    }

    private KiluxClient.ModelOption findCurrent() {
        for (KiluxClient.ModelOption option : models) {
            if (option.provider.equals(provider) && option.id.equals(model)) return option;
        }
        return null;
    }

    private String currentModelName() {
        KiluxClient.ModelOption option = findCurrent();
        if (option == null) return model.isEmpty() ? "选择模型" : displayModel(model);
        return option.name == null || option.name.isEmpty() ? displayModel(option.id) : option.name;
    }

    private String currentColor() {
        return model;
    }

    private String effectiveEffort(KiluxClient.ModelOption option) {
        if (option == null) return reasoning;
        if (reasoning != null && !reasoning.isEmpty()) return reasoning;
        return option.reasoning.defaultEffort;
    }

    private String effortLabel() {
        KiluxClient.ModelOption current = findCurrent();
        if (current == null) return "";
        String id = effectiveEffort(current);
        if (id == null || id.isEmpty()) return "默认";
        for (KiluxClient.EffortInfo effort : current.reasoning.efforts) {
            if (effort.id.equals(id)) return effort.name == null || effort.name.isEmpty() ? id : effort.name;
        }
        return id;
    }

    private View header(String title, Runnable back) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(KiluxFormKit.dp(host, 6), KiluxFormKit.dp(host, 8),
            KiluxFormKit.dp(host, 6), KiluxFormKit.dp(host, 8));
        ImageView chevron = KiluxFormKit.icon(host, R.drawable.ic_dsh_chevron_right_outline,
            14, KiluxFormKit.color(host, R.color.kilux_secondary));
        chevron.setRotation(180f);
        chevron.setPadding(KiluxFormKit.dp(host, 3), KiluxFormKit.dp(host, 3),
            KiluxFormKit.dp(host, 3), KiluxFormKit.dp(host, 3));
        row.addView(chevron);
        TextView text = KiluxFormKit.text(host, title, 12,
            KiluxFormKit.color(host, R.color.kilux_secondary), true);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        textParams.leftMargin = KiluxFormKit.dp(host, 6);
        row.addView(text, textParams);
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(view -> back.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, KiluxFormKit.dp(host, 36));
        row.setLayoutParams(params);
        return row;
    }

    private View cell(String label, String value, Runnable onClick) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(KiluxFormKit.dp(host, 10), KiluxFormKit.dp(host, 10),
            KiluxFormKit.dp(host, 8), KiluxFormKit.dp(host, 10));
        TextView name = KiluxFormKit.text(host, label, 13,
            KiluxFormKit.color(host, R.color.kilux_text), false);
        row.addView(name);
        View spacer = new View(host);
        row.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        TextView current = KiluxFormKit.text(host, value, 12,
            KiluxFormKit.color(host, R.color.kilux_secondary), false);
        current.setSingleLine(true);
        current.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(current, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        ImageView chevron = KiluxFormKit.icon(host, R.drawable.ic_dsh_chevron_right_outline,
            14, KiluxFormKit.color(host, R.color.kilux_secondary));
        LinearLayout.LayoutParams chevronParams = new LinearLayout.LayoutParams(
            KiluxFormKit.dp(host, 14), KiluxFormKit.dp(host, 14));
        chevronParams.leftMargin = KiluxFormKit.dp(host, 6);
        row.addView(chevron, chevronParams);
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(view -> onClick.run());
        row.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, KiluxFormKit.dp(host, 40)));
        return row;
    }

    private View optionRow(String label, boolean selected, Runnable onClick) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(KiluxFormKit.dp(host, 12), 0, KiluxFormKit.dp(host, 12), 0);
        TextView text = KiluxFormKit.text(host, label, 13,
            KiluxFormKit.color(host, R.color.kilux_text), selected);
        text.setSingleLine(true);
        text.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (selected) {
            ImageView check = KiluxFormKit.icon(host, R.drawable.ic_dsh_check_outline,
                14, KiluxFormKit.color(host, R.color.kilux_text));
            row.addView(check);
        }
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(view -> onClick.run());
        row.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, KiluxFormKit.dp(host, 36)));
        return row;
    }

    private View switchRow(String label, boolean checked, OnToggleSubagents toggle) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(KiluxFormKit.dp(host, 10), KiluxFormKit.dp(host, 6),
            KiluxFormKit.dp(host, 6), KiluxFormKit.dp(host, 6));
        TextView name = KiluxFormKit.text(host, label, 13,
            KiluxFormKit.color(host, R.color.kilux_text), false);
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch control = new Switch(host);
        control.setChecked(checked);
        control.setOnCheckedChangeListener((button, enabled) -> toggle.onToggle(enabled));
        row.addView(control);
        row.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private void resize() {
        card.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        layoutCard(card.getMeasuredHeight());
    }

    private void dismiss() {
        if (popup != null) popup.dismiss();
    }

    /** `deepseek-v4.1-flash` → `DeepSeek-V4.1-Flash`（目录外 ID 的兜底展示）。 */
    static String displayModel(String model) {
        String trimmed = model == null ? "" : model.trim();
        if (trimmed.isEmpty()) return "";
        String[] parts = trimmed.split("-");
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            if (out.length() > 0) out.append('-');
            if (part.equalsIgnoreCase("deepseek")) {
                out.append("DeepSeek");
            } else if (part.equalsIgnoreCase("v4.1")) {
                out.append("V4.1");
            } else if (part.equalsIgnoreCase("flash")) {
                out.append("Flash");
            } else if (part.equalsIgnoreCase("reasoner")) {
                out.append("Reasoner");
            } else if (part.isEmpty()) {
                continue;
            } else {
                out.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
            }
        }
        return out.toString();
    }
}
