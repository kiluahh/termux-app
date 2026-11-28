package com.termux.app;

import android.app.Activity;
import android.content.Context;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.termux.R;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 模型目录编辑区：目录行、展开的模型选项、拖动排序、添加/删除、从提供商拉取可用模型。
 *
 * <p>照 DSH 的 ModelListEditor：一行是拖动手柄 + 模型 ID + 显示名称 + 展开折角 + 删除；
 * 展开后是上下文窗口、最大输出 token 数和输入类型。设置卡片与添加弹层共用这一块。
 */
final class KiluxModelCatalogEditor {

    /** 草稿里的模型行（还没保存）。 */
    static final class Draft {
        String id;
        String name;
        String contextWindow;
        String maxTokens;
        boolean text = true;
        boolean image;
        boolean expanded;

        Draft(String id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    /** 目录编辑区取草稿地址/密钥的入口。 */
    interface Source {
        String providerId();

        String protocol();

        String baseUrl();

        String apiKey();
    }

    private final Activity host;
    private final KiluxClient client;
    private final Source source;
    private final boolean showInheritedHint;
    private final List<KiluxClient.ProviderModel> defaultModels;
    private TextView reset;
    private final LinearLayout root;
    private final TextView fetch;
    private final TextView hint;
    private final LinearLayout rowsBox;
    private final List<Row> rows = new ArrayList<>();
    private boolean customized;
    private boolean fetching;
    private Runnable onChange;

    KiluxModelCatalogEditor(Activity host, KiluxClient client, List<KiluxClient.ProviderModel> initial,
                            List<KiluxClient.ProviderModel> defaultModels,
                            boolean customized, boolean showInheritedHint, Source source) {
        this.host = host;
        this.client = client;
        this.source = source;
        this.customized = customized;
        this.showInheritedHint = showInheritedHint;
        this.defaultModels = defaultModels == null ? new ArrayList<>() : defaultModels;
        Context context = host;

        root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        fetch = KiluxFormKit.textButton(context, "获取可用模型");
        fetch.setTextColor(KiluxFormKit.color(context, R.color.kilux_secondary));
        fetch.setOnClickListener(view -> fetchModels());
        root.addView(KiluxFormKit.labelRow(context, "模型目录", fetch));

        hint = KiluxFormKit.text(context, "", 12, KiluxFormKit.color(context, R.color.kilux_tertiary), false);
        hint.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(hint);

        rowsBox = new LinearLayout(context);
        rowsBox.setOrientation(LinearLayout.VERTICAL);
        rowsBox.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(rowsBox);

        reset = KiluxFormKit.textButton(context, "恢复默认模型");
        reset.setTextColor(KiluxFormKit.color(context, R.color.kilux_secondary));
        reset.setOnClickListener(view -> setModels(defaultModels, false));
        LinearLayout.LayoutParams resetParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        resetParams.topMargin = KiluxFormKit.dp(context, 4);
        root.addView(reset, resetParams);

        TextView add = KiluxFormKit.outlineButton(context, "＋  添加模型");
        LinearLayout.LayoutParams addParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, KiluxFormKit.dp(context, 32));
        addParams.topMargin = KiluxFormKit.dp(context, 10);
        root.addView(add, addParams);
        add.setOnClickListener(view -> {
            addRow(new Draft("", ""));
            this.customized = true;
            render();
            notifyChanged();
            if (!rows.isEmpty()) rows.get(rows.size() - 1).id.requestFocus();
        });

        setModels(initial, customized);
        notifyChanged();
    }

    View view() {
        return root;
    }

    /** 目录变化时通知宿主（用于刷新「创建提供商」按钮的启用状态）。 */
    void setOnChange(Runnable onChange) {
        this.onChange = onChange;
    }

    private void notifyChanged() {
        if (onChange != null) onChange.run();
    }

    void setModels(List<KiluxClient.ProviderModel> models, boolean customized) {
        this.customized = customized;
        rows.clear();
        if (models != null) {
            for (KiluxClient.ProviderModel model : models) {
                Draft draft = new Draft(model.id, model.name);
                draft.contextWindow = model.contextWindow > 0 ? String.valueOf(model.contextWindow) : "";
                draft.maxTokens = model.maxTokens > 0 ? String.valueOf(model.maxTokens) : "";
                draft.text = model.input.isEmpty() || model.input.contains("text");
                draft.image = model.input.contains("image");
                rows.add(new Row(draft));
            }
        }
        render();
    }

    boolean isCustomized() {
        return customized;
    }

    List<Draft> models() {
        List<Draft> out = new ArrayList<>();
        for (Row row : rows) {
            row.capture();
            if (row.draft.id.trim().isEmpty() && row.draft.name.trim().isEmpty()) continue;
            out.add(row.draft);
        }
        return out;
    }

    /** 校验并返回第一条错误；通过时返回 null。 */
    String validationError() {
        Set<String> seen = new HashSet<>();
        List<Draft> drafts = models();
        for (int index = 0; index < drafts.size(); index += 1) {
            Draft draft = drafts.get(index);
            if (draft.id.trim().isEmpty()) return "模型 " + (index + 1) + "：模型 ID 不能为空。";
            if (!seen.add(draft.id.trim())) return "模型 ID 不能重复：" + draft.id.trim();
            if (!draft.contextWindow.trim().isEmpty() && capacity(draft.contextWindow) <= 0) {
                return "模型 " + (index + 1) + "：上下文窗口必须是正数，例如 131072、256K 或 1M。";
            }
            if (!draft.maxTokens.trim().isEmpty() && capacity(draft.maxTokens) <= 0) {
                return "模型 " + (index + 1) + "：最大输出 token 数必须是正数，例如 8192、64K 或 1M。";
            }
        }
        return null;
    }

    /** 一行草稿的请求 JSON（模型选项一并写入）。 */
    static org.json.JSONObject toJson(Draft draft) throws org.json.JSONException {
        org.json.JSONObject item = new org.json.JSONObject();
        item.put("id", draft.id.trim());
        if (!draft.name.trim().isEmpty()) item.put("displayName", draft.name.trim());
        long context = capacity(draft.contextWindow);
        if (context > 0) item.put("contextWindow", context);
        long maxTokens = capacity(draft.maxTokens);
        if (maxTokens > 0) item.put("maxTokens", maxTokens);
        org.json.JSONArray input = new org.json.JSONArray();
        if (draft.text) input.put("text");
        if (draft.image) input.put("image");
        item.put("input", input);
        return item;
    }

    /** 容量文本：纯数字或带 K/M 后缀（1024 进制）；非法返回 -1。 */
    static long capacity(String value) {
        String text = value == null ? "" : value.trim();
        if (text.isEmpty()) return 0;
        long multiplier = 1;
        char last = Character.toLowerCase(text.charAt(text.length() - 1));
        if (last == 'k' || last == 'm') {
            multiplier = last == 'k' ? 1024L : 1024L * 1024L;
            text = text.substring(0, text.length() - 1).trim();
        }
        try {
            long number = Long.parseLong(text);
            return number > 0 ? number * multiplier : -1;
        } catch (NumberFormatException error) {
            return -1;
        }
    }

    void setFetching(boolean fetching) {
        this.fetching = fetching;
        fetch.setText(fetching ? "正在询问提供商…" : "获取可用模型");
        fetch.setEnabled(!fetching);
        fetch.setAlpha(fetching ? 0.5f : 1f);
    }

    private void fetchModels() {
        if (fetching) return;
        String baseUrl = source.baseUrl();
        if (baseUrl == null || baseUrl.trim().isEmpty()) {
            toast("请先填写 API 地址，再获取。");
            return;
        }
        String providerId = source.providerId();
        if (providerId == null || providerId.trim().isEmpty()) {
            toast("请先填写 Provider ID，再获取。");
            return;
        }
        setFetching(true);
        client.fetchProviderModels(providerId.trim(), source.protocol(), baseUrl, source.apiKey(),
            new KiluxClient.Callback<List<KiluxClient.ProviderModel>>() {
                @Override
                public void onResult(List<KiluxClient.ProviderModel> models) {
                    setFetching(false);
                    if (host.isFinishing()) return;
                    if (models.isEmpty()) {
                        toast("该提供商没有列出任何模型，请手动添加。");
                        return;
                    }
                    showAdoptDialog(models);
                }

                @Override
                public void onError(String message) {
                    setFetching(false);
                    if (!host.isFinishing()) toast("获取可用模型失败：" + message);
                }
            });
    }

    /** DSH 的「选择模型」：勾选的模型即新的目录。 */
    private void showAdoptDialog(List<KiluxClient.ProviderModel> fetched) {
        Set<String> current = new HashSet<>();
        for (Row row : rows) {
            row.capture();
            if (!row.draft.id.trim().isEmpty()) current.add(row.draft.id.trim());
        }
        String[] labels = new String[fetched.size()];
        boolean[] checked = new boolean[fetched.size()];
        for (int index = 0; index < fetched.size(); index += 1) {
            KiluxClient.ProviderModel model = fetched.get(index);
            labels[index] = model.name == null || model.name.isEmpty() || model.name.equals(model.id)
                ? model.id
                : model.name + "  " + model.id;
            checked[index] = current.isEmpty() || current.contains(model.id);
        }
        boolean[] selected = checked.clone();
        new android.app.AlertDialog.Builder(host)
            .setTitle("选择模型")
            .setMultiChoiceItems(labels, selected, (dialog, which, isChecked) -> selected[which] = isChecked)
            .setNegativeButton("取消", null)
            .setPositiveButton("更新列表", (dialog, which) -> {
                List<KiluxClient.ProviderModel> picked = new ArrayList<>();
                for (int index = 0; index < fetched.size(); index += 1) {
                    if (selected[index]) picked.add(fetched.get(index));
                }
                if (picked.isEmpty()) {
                    toast("请至少保留一个勾选的模型。");
                    return;
                }
                setModels(picked, true);
            })
            .show();
    }

    private void addRow(Draft draft) {
        rows.add(new Row(draft));
    }

    private void captureAll() {
        for (Row row : rows) row.capture();
    }

    private void render() {
        captureAll();
        Context context = host;
        rowsBox.removeAllViews();
        notifyChanged();
        reset.setVisibility(customized && !defaultModels.isEmpty()
            ? View.VISIBLE : View.GONE);
        if (customized && !rows.isEmpty()) {
            hint.setVisibility(View.VISIBLE);
            hint.setText("已自定义模型目录");
        } else if (showInheritedHint) {
            hint.setVisibility(View.VISIBLE);
            hint.setText("正在使用适配器默认模型");
        } else {
            hint.setVisibility(View.GONE);
        }

        if (rows.isEmpty()) {
            rowsBox.addView(KiluxFormKit.dashedEmpty(context,
                "模型选择器中将不显示任何模型；目录外 ID 仍可直接发送。"));
            return;
        }
        for (Row row : rows) {
            rowsBox.addView(rowView(row));
        }
    }

    private View rowView(Row row) {
        Context context = host;
        LinearLayout wrapper = new LinearLayout(context);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        wrapper.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (rows.indexOf(row) > 0) {
            wrapper.setPadding(0, KiluxFormKit.dp(context, 6), 0, 0);
        }

        LinearLayout line = new LinearLayout(context);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        wrapper.addView(line, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, KiluxFormKit.dp(context, 44)));

        ImageView handle = KiluxFormKit.icon(context, R.drawable.ic_dsh_drag_handle,
            16, KiluxFormKit.color(context, R.color.kilux_tertiary));
        handle.setPadding(KiluxFormKit.dp(context, 3), KiluxFormKit.dp(context, 3),
            KiluxFormKit.dp(context, 3), KiluxFormKit.dp(context, 3));
        handle.setContentDescription("调整模型顺序");
        handle.setClickable(true);
        handle.setFocusable(true);
        handle.setOnClickListener(view -> showReorderDialog(row));
        line.addView(handle);

        row.id = KiluxFormKit.input(context, "模型 ID");
        row.id.setText(row.draft.id);
        row.id.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        row.id.setPadding(KiluxFormKit.dp(context, 7), 0, KiluxFormKit.dp(context, 7), 0);
        markEdited(row.id);
        LinearLayout.LayoutParams idParams = new LinearLayout.LayoutParams(
            0, KiluxFormKit.dp(context, 40), 1f);
        idParams.leftMargin = KiluxFormKit.dp(context, 6);
        line.addView(row.id, idParams);

        row.name = KiluxFormKit.input(context, "显示名称");
        row.name.setText(row.draft.name);
        row.name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        row.name.setPadding(KiluxFormKit.dp(context, 7), 0, KiluxFormKit.dp(context, 7), 0);
        markEdited(row.name);
        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(
            0, KiluxFormKit.dp(context, 40), 1.15f);
        nameParams.leftMargin = KiluxFormKit.dp(context, 6);
        line.addView(row.name, nameParams);

        ImageView expand = KiluxFormKit.icon(context, R.drawable.ic_dsh_chevron_right_outline,
            16, KiluxFormKit.color(context, R.color.kilux_tertiary));
        expand.setPadding(KiluxFormKit.dp(context, 4), KiluxFormKit.dp(context, 4),
            KiluxFormKit.dp(context, 4), KiluxFormKit.dp(context, 4));
        expand.setRotation(row.draft.expanded ? 90f : 0f);
        expand.setContentDescription(row.draft.expanded ? "收起模型选项" : "展开模型选项");
        LinearLayout.LayoutParams expandParams = new LinearLayout.LayoutParams(
            KiluxFormKit.dp(context, 24), KiluxFormKit.dp(context, 24));
        expandParams.leftMargin = KiluxFormKit.dp(context, 2);
        line.addView(expand, expandParams);
        expand.setOnClickListener(view -> {
            row.capture();
            row.draft.expanded = !row.draft.expanded;
            render();
        });

        ImageView delete = KiluxFormKit.icon(context, R.drawable.ic_dsh_trash,
            16, KiluxFormKit.color(context, R.color.kilux_tertiary));
        delete.setPadding(KiluxFormKit.dp(context, 4), KiluxFormKit.dp(context, 4),
            KiluxFormKit.dp(context, 4), KiluxFormKit.dp(context, 4));
        delete.setContentDescription("删除模型");
        LinearLayout.LayoutParams deleteParams = new LinearLayout.LayoutParams(
            KiluxFormKit.dp(context, 24), KiluxFormKit.dp(context, 24));
        deleteParams.leftMargin = KiluxFormKit.dp(context, 2);
        line.addView(delete, deleteParams);
        delete.setOnClickListener(view -> {
            rows.remove(row);
            customized = true;
            render();
        });

        if (row.draft.expanded) {
            LinearLayout options = new LinearLayout(context);
            options.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams optionsParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            optionsParams.topMargin = KiluxFormKit.dp(context, 8);
            wrapper.addView(options, optionsParams);

            LinearLayout numbers = new LinearLayout(context);
            numbers.setOrientation(LinearLayout.HORIZONTAL);
            options.addView(numbers);

            LinearLayout contextColumn = optionColumn(context, "上下文窗口", "使用提供商默认值",
                row.draft.contextWindow, true);
            row.context = (EditText) contextColumn.getTag();
            markEdited(row.context);
            numbers.addView(contextColumn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            LinearLayout maxColumn = optionColumn(context, "最大输出 token 数", "256K",
                row.draft.maxTokens, true);
            row.maxTokens = (EditText) maxColumn.getTag();
            markEdited(row.maxTokens);
            LinearLayout.LayoutParams maxParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            maxParams.leftMargin = KiluxFormKit.dp(context, 8);
            numbers.addView(maxColumn, maxParams);

            options.addView(KiluxFormKit.fieldLabel(context, "输入类型"));
            LinearLayout inputs = new LinearLayout(context);
            inputs.setOrientation(LinearLayout.HORIZONTAL);
            options.addView(inputs);
            row.text = checkbox(context, "文本", row.draft.text);
            row.image = checkbox(context, "图片", row.draft.image);
            markEdited(row.text);
            markEdited(row.image);
            LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, KiluxFormKit.dp(context, 28));
            inputs.addView(row.text, textParams);
            LinearLayout.LayoutParams imageParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, KiluxFormKit.dp(context, 28));
            imageParams.leftMargin = KiluxFormKit.dp(context, 18);
            inputs.addView(row.image, imageParams);
        }
        return wrapper;
    }

    private void markEdited(EditText input) {
        if (input == null) return;
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                customized = true;
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
            }
        });
    }

    private void markEdited(CheckBox box) {
        if (box == null) return;
        box.setOnCheckedChangeListener((button, checked) -> customized = true);
    }

    private LinearLayout optionColumn(Context context, String label, String placeholder,
                                      String value, boolean numeric) {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        TextView text = KiluxFormKit.text(context, label, 12,
            KiluxFormKit.color(context, R.color.kilux_secondary), false);
        column.addView(text);
        EditText input = KiluxFormKit.input(context, placeholder);
        input.setText(value);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        if (numeric) input.setInputType(InputType.TYPE_CLASS_NUMBER);
        column.addView(input);
        column.setTag(input);
        return column;
    }

    private CheckBox checkbox(Context context, String label, boolean checked) {
        CheckBox box = new CheckBox(context);
        box.setText(label);
        box.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        box.setTextColor(KiluxFormKit.color(context, R.color.kilux_text));
        box.setChecked(checked);
        box.setButtonTintList(android.content.res.ColorStateList.valueOf(
            KiluxFormKit.color(context, R.color.kilux_text)));
        box.setPadding(0, 0, 0, 0);
        box.setMinWidth(0);
        box.setMinimumWidth(0);
        box.setMinHeight(0);
        box.setMinimumHeight(0);
        return box;
    }

    private void showReorderDialog(Row row) {
        int index = rows.indexOf(row);
        if (index < 0) return;
        List<String> actions = new ArrayList<>();
        if (index > 0) actions.add("上移");
        if (index < rows.size() - 1) actions.add("下移");
        if (actions.isEmpty()) return;
        new android.app.AlertDialog.Builder(host)
            .setTitle("调整模型顺序")
            .setItems(actions.toArray(new String[0]), (dialog, which) -> {
                int target = index + ("上移".equals(actions.get(which)) ? -1 : 1);
                if (target < 0 || target >= rows.size()) return;
                Row moved = rows.remove(index);
                rows.add(target, moved);
                customized = true;
                render();
            })
            .show();
    }

    private void toast(String message) {
        android.widget.Toast.makeText(host, message, android.widget.Toast.LENGTH_SHORT).show();
    }

    /** 一行目录：草稿 + 输入框（重建时用来回填）。 */
    private static final class Row {
        final Draft draft;
        EditText id;
        EditText name;
        EditText context;
        EditText maxTokens;
        CheckBox text;
        CheckBox image;

        Row(Draft draft) {
            this.draft = draft;
        }

        void capture() {
            if (id != null) draft.id = id.getText().toString();
            if (name != null) draft.name = name.getText().toString();
            if (context != null) draft.contextWindow = context.getText().toString();
            if (maxTokens != null) draft.maxTokens = maxTokens.getText().toString();
            if (text != null) draft.text = text.isChecked();
            if (image != null) draft.image = image.isChecked();
        }
    }
}
