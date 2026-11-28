package com.termux.app;

import android.app.AlertDialog;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.termux.R;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Agent 预设页（原生）：内置 / 自定义两节卡片，新建 / 编辑 / 删除 / 设为默认。
 *
 * <p>预设 = 一组能力 + 角色设定（persona）；新会话按默认预设组装，旧会话保留自己的
 * 记录（契约见 {@code docs/agent/composition-api.md}）。数据走
 * {@link KiluxClient} 的 `/v1/presets` 系列接口，能力多选从 `/v1/capabilities` 的
 * `session` 分组生成。
 *
 * <p>页面骨架、三态、配色照 {@link KiluxPluginsActivity}；卡片网格用
 * {@link GridLayoutManager}，宽度 ≥ 360dp 两列，更窄一列，卡片间距 12dp。
 */
final class KiluxPresetsPanel {

    private final AppCompatActivity host;
    private final View root;
    private final KiluxClient client;

    private boolean isFinishing() {
        return host.isFinishing();
    }

    private boolean isDestroyed() {
        return host.isDestroyed();
    }

    private void runOnUiThread(Runnable action) {
        host.runOnUiThread(action);
    }

    private void finish() {
        host.finish();
    }

    KiluxPresetsPanel(AppCompatActivity host, View root, KiluxClient client) {
        this.host = host;
        this.root = root;
        this.client = client;
    }


    private static final int TYPE_HEADER = 0;
    private static final int TYPE_CARD = 1;
    private static final int TYPE_EMPTY = 2;

    /** 模式说明弹层的最大高度：persona 再长也不至于把对话框顶出屏幕。 */
    private static final int GUIDE_MAX_HEIGHT_DP = 420;

    private RecyclerView list;
    private GridLayoutManager layoutManager;
    private PresetAdapter adapter;
    private View status;
    private ImageView statusIcon;
    private TextView statusTitle;
    private TextView statusHint;
    private TextView retry;

    private final List<KiluxClient.PresetInfo> presets = new ArrayList<>();
    /** 新建 / 编辑弹窗的能力多选来源：只取 session 分组。 */
    private final List<KiluxClient.BuiltinCapability> capabilities = new ArrayList<>();
    private boolean capabilitiesLoaded;

    void start() {

        list = root.findViewById(R.id.kilux_presets_list);
        status = root.findViewById(R.id.kilux_presets_status);
        statusIcon = root.findViewById(R.id.kilux_presets_status_icon);
        statusTitle = root.findViewById(R.id.kilux_presets_status_title);
        statusHint = root.findViewById(R.id.kilux_presets_status_hint);
        retry = root.findViewById(R.id.kilux_presets_retry);
        retry.setOnClickListener(view -> load());
        root.findViewById(R.id.kilux_presets_back).setOnClickListener(view -> host.finish());
        root.findViewById(R.id.kilux_presets_create).setOnClickListener(view -> openForm(null));

        int spanCount = columns();
        layoutManager = new GridLayoutManager(host, spanCount);
        layoutManager.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                return adapter.fullSpan(position) ? layoutManager.getSpanCount() : 1;
            }
        });
        list.setLayoutManager(layoutManager);
        adapter = new PresetAdapter();
        list.setAdapter(adapter);

        load();
    }


    // ── 数据 ────────────────────────────────────────────────────────────────

    /** 先拿令牌再请求预设列表；两者失败都落到同一个错误态，界面不白屏。 */
    private void load() {
        showLoading();
        client.loadToken(new KiluxClient.Callback<String>() {
            @Override
            public void onResult(String value) {
                fetchCapabilities();
                fetchPresets();
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) return;
                showError(message);
            }
        });
    }

    private void fetchPresets() {
        client.listPresets(new KiluxClient.Callback<List<KiluxClient.PresetInfo>>() {
            @Override
            public void onResult(List<KiluxClient.PresetInfo> rows) {
                if (isFinishing() || isDestroyed()) return;
                presets.clear();
                presets.addAll(rows);
                if (presets.isEmpty()) {
                    showEmpty();
                } else {
                    status.setVisibility(View.GONE);
                    list.setVisibility(View.VISIBLE);
                    adapter.submit(presets);
                }
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) return;
                showError(message);
            }
        });
    }

    /** 能力列表只用于表单多选；失败不影响列表，打开表单时会再试一次。 */
    private void fetchCapabilities() {
        client.listCapabilities(new KiluxClient.Callback<List<KiluxClient.BuiltinCapability>>() {
            @Override
            public void onResult(List<KiluxClient.BuiltinCapability> rows) {
                if (isFinishing() || isDestroyed()) return;
                capabilities.clear();
                capabilities.addAll(rows);
                capabilitiesLoaded = true;
            }

            @Override
            public void onError(String message) {
                // 忽略：列表页不需要能力数据。
            }
        });
    }

    /** 打开表单前确保能力列表可用，否则编辑时可能把已有挂载覆盖成空。 */
    private void openForm(final KiluxClient.PresetInfo editing) {
        if (capabilitiesLoaded) {
            showForm(editing);
            return;
        }
        toast("正在读取能力列表…");
        client.listCapabilities(new KiluxClient.Callback<List<KiluxClient.BuiltinCapability>>() {
            @Override
            public void onResult(List<KiluxClient.BuiltinCapability> rows) {
                if (isFinishing() || isDestroyed()) return;
                capabilities.clear();
                capabilities.addAll(rows);
                capabilitiesLoaded = true;
                showForm(editing);
            }

            @Override
            public void onError(String message) {
                toast("读取能力列表失败：" + readableError(message));
            }
        });
    }

    // ── 渲染 ────────────────────────────────────────────────────────────────

    private int columns() {
        return host.getResources().getConfiguration().screenWidthDp >= 360 ? 2 : 1;
    }

    private void showLoading() {
        list.setVisibility(View.GONE);
        status.setVisibility(View.VISIBLE);
        statusIcon.setVisibility(View.GONE);
        statusTitle.setText("正在加载预设…");
        statusTitle.setTextColor(host.getColor(R.color.kilux_text));
        statusHint.setVisibility(View.GONE);
        retry.setVisibility(View.GONE);
    }

    private void showEmpty() {
        list.setVisibility(View.GONE);
        status.setVisibility(View.VISIBLE);
        statusIcon.setVisibility(View.VISIBLE);
        statusIcon.setImageResource(R.drawable.ic_dsh_checklist_outline);
        statusTitle.setText("还没有预设");
        statusTitle.setTextColor(host.getColor(R.color.kilux_text));
        statusHint.setText("内核没有返回任何预设；可以点下面的「＋ 新建自定义预设」先建一个。");
        statusHint.setTextColor(host.getColor(R.color.kilux_tertiary));
        statusHint.setVisibility(View.VISIBLE);
        retry.setVisibility(View.GONE);
    }

    private void showError(String message) {
        list.setVisibility(View.GONE);
        status.setVisibility(View.VISIBLE);
        statusIcon.setVisibility(View.GONE);
        statusTitle.setText("加载失败");
        statusTitle.setTextColor(host.getColor(R.color.kilux_text));
        statusHint.setText(readableError(message));
        statusHint.setTextColor(host.getColor(R.color.kilux_error));
        statusHint.setVisibility(View.VISIBLE);
        retry.setVisibility(View.VISIBLE);
    }

    /** 底层 HTTP/连接错误翻成一句中文；内核还没上预设接口（404）是最常见的一种。 */
    private static String readableError(String message) {
        String text = message == null ? "" : message.trim();
        if (text.startsWith("HTTP 404")) {
            return "当前内核版本还没有预设接口（HTTP 404）。";
        }
        if (text.contains("Failed to connect") || text.contains("Connection refused")) {
            return "连不上 kilux-agent（127.0.0.1:7878），确认内核已启动后再试。";
        }
        return text;
    }

    // ── 卡片动作 ────────────────────────────────────────────────────────────

    private void showActions(final KiluxClient.PresetInfo preset) {
        final boolean custom = !preset.builtin();
        List<String> labels = new ArrayList<>();
        labels.add("查看配置");
        labels.add(preset.isDefault ? "设为新会话默认（当前）" : "设为新会话默认");
        if (custom) {
            labels.add("编辑");
            labels.add("删除");
        }
        new AlertDialog.Builder(host)
            .setTitle(preset.title)
            .setItems(labels.toArray(new String[0]), (dialog, which) -> {
                if (which == 0) {
                    showConfiguration(preset);
                } else if (which == 1) {
                    setDefault(preset);
                } else if (which == 2) {
                    openForm(preset);
                } else {
                    confirmDelete(preset);
                }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private void setDefault(final KiluxClient.PresetInfo preset) {
        if (preset.isDefault) {
            toast("它已经是新会话默认了");
            return;
        }
        client.setDefaultPreset(preset.id, new KiluxClient.Callback<Void>() {
            @Override
            public void onResult(Void value) {
                toast("已把「" + preset.title + "」设为新会话默认");
                // 徽章要刷新：重新取一次，让 isDefault 以内核为准。
                fetchPresets();
            }

            @Override
            public void onError(String message) {
                toast(readableError(message));
            }
        });
    }

    private void confirmDelete(final KiluxClient.PresetInfo preset) {
        new AlertDialog.Builder(host)
            .setTitle("删除「" + preset.title + "」？")
            .setMessage("只删除这个自定义预设；已经用它的会话保留自己的记录。"
                + "如果它是默认预设，默认会回退到工作模式。")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除", (dialog, which) -> deletePreset(preset))
            .show();
    }

    private void deletePreset(final KiluxClient.PresetInfo preset) {
        client.deletePreset(preset.id, new KiluxClient.Callback<Void>() {
            @Override
            public void onResult(Void value) {
                toast("已删除预设");
                fetchPresets();
            }

            @Override
            public void onError(String message) {
                toast(readableError(message));
            }
        });
    }

    /** 「模式说明」：完整描述 + persona 全文。 */
    private void showGuide(KiluxClient.PresetInfo preset) {
        LinearLayout body = new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(24), dp(4), dp(24), dp(4));

        body.addView(guideSectionTitle("说明"));
        TextView description = guideLine(13f, host.getColor(R.color.kilux_secondary));
        description.setText(preset.description.isEmpty()
            ? "这个预设没有额外说明。"
            : preset.description);
        description.setLineSpacing(dp(2), 1f);
        body.addView(description);

        body.addView(guideSectionTitle("角色设定"));
        TextView persona = guideLine(13f, host.getColor(R.color.kilux_secondary));
        persona.setText(preset.persona.isEmpty()
            ? "没有设置角色设定。"
            : preset.persona);
        persona.setLineSpacing(dp(2), 1f);
        body.addView(persona);

        showBodyDialog("模式说明 · " + preset.title, body);
    }

    /** 共用的可滚动弹窗：高度按内容测量，最高 GUIDE_MAX_HEIGHT_DP。 */
    private void showBodyDialog(String title, LinearLayout body) {
        ScrollView scroll = new ScrollView(host);
        scroll.addView(body);
        int width = Math.max(dp(200),
            host.getResources().getDisplayMetrics().widthPixels - dp(80));
        body.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int height = Math.min(body.getMeasuredHeight(), dp(GUIDE_MAX_HEIGHT_DP));
        FrameLayout frame = new FrameLayout(host);
        frame.addView(scroll, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, Math.max(height, dp(80))));

        new AlertDialog.Builder(host)
            .setTitle(title)
            .setView(frame)
            .setNegativeButton("关闭", null)
            .show();
    }

    /** DSH 的「查看配置」：只读展示内核返回的 preset 声明 YAML。 */
    private void showConfiguration(KiluxClient.PresetInfo preset) {
        LinearLayout body = new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(4), dp(16), dp(4));

        TextView code = new TextView(host);
        code.setText(preset.config.isEmpty()
            ? "当前内核没有返回这个预设的配置。"
            : preset.config);
        code.setTypeface(Typeface.MONOSPACE);
        code.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        code.setTextColor(host.getColor(R.color.kilux_secondary));
        code.setLineSpacing(dp(2), 1f);
        code.setTextIsSelectable(true);
        code.setHorizontallyScrolling(true);
        code.setPadding(dp(12), dp(12), dp(12), dp(12));
        GradientDrawable background = new GradientDrawable();
        background.setColor(host.getColor(R.color.kilux_code_bg));
        background.setCornerRadius(dp(8));
        background.setStroke(Math.max(1, dp(0.5f)), host.getColor(R.color.kilux_border_l4));
        code.setBackground(background);

        HorizontalScrollView horizontal = new HorizontalScrollView(host);
        horizontal.setHorizontalScrollBarEnabled(true);
        horizontal.addView(code, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        body.addView(horizontal, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        showBodyDialog("查看配置 · " + preset.title, body);
    }

    /** 「如何使用」：说明默认预设决定新会话的组装方式。 */
    private void showHowToUse(KiluxClient.PresetInfo preset) {
        String current = "";
        for (KiluxClient.PresetInfo item : presets) {
            if (item.isDefault) current = item.title;
        }
        new AlertDialog.Builder(host)
            .setTitle("如何使用")
            .setMessage("新建会话时使用默认预设；把某个预设设为默认即可。\n\n"
                + (current.isEmpty() ? "" : "当前新会话默认：「" + current + "」。\n\n")
                + "「" + preset.title + "」只影响之后新建的会话；已有会话保留创建时记下的预设。")
            .setPositiveButton("知道了", null)
            .show();
    }

    private TextView guideSectionTitle(String text) {
        TextView title = new TextView(host);
        title.setText(text);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setTextColor(host.getColor(R.color.kilux_secondary));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(14);
        params.bottomMargin = dp(2);
        title.setLayoutParams(params);
        return title;
    }

    private TextView guideLine(float sizeSp, int color) {
        TextView line = new TextView(host);
        line.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        line.setTextColor(color);
        return line;
    }

    // ── 新建 / 编辑表单 ─────────────────────────────────────────────────────

    private void showForm(final KiluxClient.PresetInfo editing) {
        final View form = host.getLayoutInflater().inflate(R.layout.dialog_kilux_preset, null);
        final EditText titleInput = form.findViewById(R.id.kilux_preset_dialog_title);
        final EditText descriptionInput = form.findViewById(R.id.kilux_preset_dialog_description);
        final EditText personaInput = form.findViewById(R.id.kilux_preset_dialog_persona);
        final LinearLayout capsContainer = form.findViewById(R.id.kilux_preset_dialog_caps);
        final TextView capsHint = form.findViewById(R.id.kilux_preset_dialog_caps_hint);

        // 新建默认全选（等价于从「工作模式」的能力集出发）；编辑按预设已有 mounts 回填。
        final Set<String> selected = new HashSet<>();
        if (editing != null) {
            selected.addAll(editing.mounts);
            titleInput.setText(editing.title);
            descriptionInput.setText(editing.description);
            personaInput.setText(editing.persona);
        } else {
            for (KiluxClient.BuiltinCapability capability : capabilities) {
                if (capability.sessionGroup()) selected.add(capability.id);
            }
        }

        int sessions = 0;
        for (KiluxClient.BuiltinCapability capability : capabilities) {
            if (!capability.sessionGroup()) continue;
            sessions += 1;
            CheckBox box = new CheckBox(host);
            box.setText(capability.title);
            box.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            box.setTextColor(host.getColor(R.color.kilux_text));
            box.setTag(capability.id);
            box.setChecked(selected.contains(capability.id));
            box.setPadding(0, dp(2), 0, dp(2));
            box.setOnCheckedChangeListener((button, checked) -> {
                if (checked) {
                    selected.add(capability.id);
                } else {
                    selected.remove(capability.id);
                }
            });
            capsContainer.addView(box, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        if (sessions == 0) {
            capsHint.setText("内核没有报告任何会话能力，保存后这个预设不会挂载任何东西。");
            capsHint.setTextColor(host.getColor(R.color.kilux_warn));
        }

        final AlertDialog dialog = new AlertDialog.Builder(host)
            .setTitle(editing == null ? "新建自定义预设" : "编辑「" + editing.title + "」")
            .setView(form)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
            .create();
        dialog.setOnShowListener(shown -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            .setOnClickListener(clicked -> {
                // 校验不过只 toast，弹窗和输入都留着；请求失败也留着让用户重试。
                String title = titleInput.getText().toString().trim();
                String description = descriptionInput.getText().toString().trim();
                String persona = personaInput.getText().toString().trim();
                if (title.isEmpty()) {
                    toast("请填写标题");
                    return;
                }
                if (title.length() > 40) {
                    toast("标题最多 40 个字");
                    return;
                }
                if (description.length() > 200) {
                    toast("描述最多 200 个字");
                    return;
                }
                // 按能力原始顺序提交，内核与界面看到的顺序一致。
                List<String> mounts = new ArrayList<>();
                for (KiluxClient.BuiltinCapability capability : capabilities) {
                    if (capability.sessionGroup() && selected.contains(capability.id)) {
                        mounts.add(capability.id);
                    }
                }
                if (capabilities.isEmpty() && editing != null) {
                    // 能力列表读不到时不能把已有挂载清空（见 openForm）。
                    mounts.addAll(editing.mounts);
                }
                KiluxClient.Callback<KiluxClient.PresetInfo> callback =
                    new KiluxClient.Callback<KiluxClient.PresetInfo>() {
                        @Override
                        public void onResult(KiluxClient.PresetInfo value) {
                            dialog.dismiss();
                            toast(editing == null ? "已创建预设" : "已保存预设");
                            fetchPresets();
                        }

                        @Override
                        public void onError(String message) {
                            toast(readableError(message));
                        }
                    };
                if (editing == null) {
                    client.createPreset(title, description, persona, mounts, callback);
                } else {
                    client.updatePreset(editing.id, title, description, persona, mounts, callback);
                }
            }));
        dialog.show();
    }

    private void toast(String message) {
        Toast.makeText(host, message, Toast.LENGTH_SHORT).show();
    }

    private int dp(float value) {
        return Math.max(1, Math.round(value * host.getResources().getDisplayMetrics().density));
    }

    // ── 列表 ────────────────────────────────────────────────────────────────

    /** 列表行：分节标题、预设卡片、自定义分节的空提示。 */
    private static final class Row {
        final int type;
        final KiluxClient.PresetInfo preset;
        final String title;
        final int count;

        private Row(int type, KiluxClient.PresetInfo preset, String title, int count) {
            this.type = type;
            this.preset = preset;
            this.title = title;
            this.count = count;
        }

        static Row header(String title, int count) {
            return new Row(TYPE_HEADER, null, title, count);
        }

        static Row card(KiluxClient.PresetInfo preset) {
            return new Row(TYPE_CARD, preset, null, 0);
        }

        static Row empty(String text) {
            return new Row(TYPE_EMPTY, null, text, 0);
        }
    }

    private final class PresetAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

        private final List<Row> rows = new ArrayList<>();

        void submit(List<KiluxClient.PresetInfo> source) {
            rows.clear();
            List<KiluxClient.PresetInfo> builtin = new ArrayList<>();
            List<KiluxClient.PresetInfo> custom = new ArrayList<>();
            for (KiluxClient.PresetInfo preset : source) {
                if (preset.builtin()) {
                    builtin.add(preset);
                } else {
                    custom.add(preset);
                }
            }
            if (!builtin.isEmpty()) {
                rows.add(Row.header("内置", builtin.size()));
                for (KiluxClient.PresetInfo preset : builtin) rows.add(Row.card(preset));
            }
            rows.add(Row.header("自定义", custom.size()));
            if (custom.isEmpty()) {
                rows.add(Row.empty("还没有自定义预设，点下面的按钮新建一个。"));
            } else {
                for (KiluxClient.PresetInfo preset : custom) rows.add(Row.card(preset));
            }
            notifyDataSetChanged();
        }

        boolean fullSpan(int position) {
            if (position < 0 || position >= rows.size()) return true;
            return rows.get(position).type != TYPE_CARD;
        }

        @Override
        public int getItemViewType(int position) {
            return rows.get(position).type;
        }

        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            if (viewType == TYPE_CARD) {
                return new CardHolder(host.getLayoutInflater().inflate(
                    R.layout.item_preset, parent, false));
            }
            if (viewType == TYPE_EMPTY) {
                TextView hint = new TextView(host);
                hint.setTextColor(host.getColor(R.color.kilux_tertiary));
                hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                hint.setPadding(dp(6), dp(4), dp(6), dp(14));
                return new TextHolder(hint);
            }
            return new TextHolder(createSectionHeader());
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
            Row row = rows.get(position);
            if (holder instanceof CardHolder) {
                bindCard((CardHolder) holder, row.preset);
            } else if (holder instanceof TextHolder) {
                ((TextHolder) holder).bind(row);
            }
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }

        private void bindCard(CardHolder holder, final KiluxClient.PresetInfo preset) {
            holder.title.setText(preset.title);
            holder.tag.setText(preset.tag);
            if (preset.isDefault) {
                holder.badge.setText("新任务默认");
                holder.badge.setBackgroundResource(R.drawable.kilux_bg_badge_highlight);
                holder.badge.setTextColor(host.getColor(R.color.kilux_page));
            } else if (preset.builtin()) {
                holder.badge.setText("内置");
                holder.badge.setBackgroundResource(R.drawable.kilux_bg_plugin_chip);
                holder.badge.setTextColor(host.getColor(R.color.kilux_secondary));
            } else {
                holder.badge.setText("自定义");
                holder.badge.setBackgroundResource(R.drawable.kilux_bg_plugin_chip);
                holder.badge.setTextColor(host.getColor(R.color.kilux_secondary));
            }
            if (preset.description.isEmpty()) {
                holder.description.setVisibility(View.GONE);
            } else {
                holder.description.setVisibility(View.VISIBLE);
                holder.description.setText(preset.description);
            }
            holder.itemView.setOnClickListener(view -> showActions(preset));
            holder.guide.setOnClickListener(view -> showGuide(preset));
            holder.usage.setOnClickListener(view -> showHowToUse(preset));
            holder.config.setOnClickListener(view -> showConfiguration(preset));
        }

        final class CardHolder extends RecyclerView.ViewHolder {
            final TextView title;
            final TextView tag;
            final TextView badge;
            final TextView description;
            final TextView guide;
            final TextView usage;
            final ImageButton config;

            CardHolder(View root) {
                super(root);
                title = root.findViewById(R.id.kilux_preset_title);
                tag = root.findViewById(R.id.kilux_preset_tag);
                badge = root.findViewById(R.id.kilux_preset_badge);
                description = root.findViewById(R.id.kilux_preset_description);
                guide = root.findViewById(R.id.kilux_preset_guide);
                usage = root.findViewById(R.id.kilux_preset_usage);
                config = root.findViewById(R.id.kilux_preset_config);
            }
        }

        final class TextHolder extends RecyclerView.ViewHolder {
            TextHolder(View root) {
                super(root);
            }

            void bind(Row row) {
                TextView text = (TextView) itemView;
                if (row.type == TYPE_EMPTY) {
                    text.setText(row.title);
                    text.setTextColor(host.getColor(R.color.kilux_tertiary));
                    text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                } else {
                    text.setText(row.title + "  " + row.count + " 个");
                }
            }
        }
    }

    /** 分节标题：标题 14sp medium + 数量 12sp tertiary；整行占满网格宽度。 */
    private TextView createSectionHeader() {
        TextView header = new TextView(host);
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        header.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        header.setTextColor(host.getColor(R.color.kilux_text));
        header.setPadding(dp(6), dp(18), dp(6), dp(8));
        return header;
    }
}
