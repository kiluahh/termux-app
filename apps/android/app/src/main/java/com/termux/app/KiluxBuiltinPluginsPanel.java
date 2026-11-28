package com.termux.app;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import com.termux.R;
import com.termux.app.KiluxClient;
import com.termux.app.KiluxSwitchView;
import com.termux.app.KiluxTheme;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 内置插件页（原生）：把 kilux-agent 的内置能力按「会话插件 / 全局插件」两组列出来。
 *
 * <p>设置页与插件页共用这一份面板；宿主只负责提供 root 与 client。
 * 能力是否装配由 Agent 预设决定，页面不再提供内建能力开关；预设药丸走 `/v1/presets`。
 */
final class KiluxBuiltinPluginsPanel {

    private final AppCompatActivity host;
    private final View root;
    private final KiluxClient client;

    KiluxBuiltinPluginsPanel(AppCompatActivity host, View root, KiluxClient client) {
        this.host = host;
        this.root = root;
        this.client = client;
    }

    private int getColor(int id) {
        return host.getColor(id);
    }

    private android.content.res.Resources getResources() {
        return host.getResources();
    }

    private android.view.LayoutInflater getLayoutInflater() {
        return host.getLayoutInflater();
    }

    private void runOnUiThread(Runnable action) {
        host.runOnUiThread(action);
    }

    private boolean isFinishing() {
        return host.isFinishing();
    }

    private boolean isDestroyed() {
        return host.isDestroyed();
    }

    private void finish() {
        host.finish();
    }

    private void startActivity(android.content.Intent intent) {
        host.startActivity(intent);
    }

    private static final int DETAIL_MAX_HEIGHT_DP = 380;
    private ScrollView scroll;
    private LinearLayout content;
    private View status;
    private ImageView statusIcon;
    private TextView statusTitle;
    private TextView statusHint;
    private TextView retry;
    private EditText search;
    private ImageButton clearSearch;
    private TextView presetLabel;
    private final List<KiluxClient.BuiltinCapability> capabilities = new ArrayList<KiluxClient.BuiltinCapability>();
    private final List<KiluxClient.PresetInfo> presets = new ArrayList<KiluxClient.PresetInfo>();
    private final Map<String, String> presetTitles = new HashMap<String, String>();
    private String defaultPresetId = "";
    /** 右上角胶囊：当前正在查看哪个预设的会话插件，不改变新会话默认。 */
    private String selectedPresetId = "";
    private String selectedPresetTitle = "";
    private boolean sessionCollapsed;
    private boolean globalCollapsed;
    private String query = "";

    void start() {
        this.scroll = (ScrollView)root.findViewById(R.id.kilux_builtin_scroll);
        this.content = (LinearLayout)root.findViewById(R.id.kilux_builtin_content);
        this.status = root.findViewById(R.id.kilux_builtin_status);
        this.statusIcon = (ImageView)root.findViewById(R.id.kilux_builtin_status_icon);
        this.statusTitle = (TextView)root.findViewById(R.id.kilux_builtin_status_title);
        this.statusHint = (TextView)root.findViewById(R.id.kilux_builtin_status_hint);
        this.retry = (TextView)root.findViewById(R.id.kilux_builtin_retry);
        this.search = (EditText)root.findViewById(R.id.kilux_builtin_search);
        this.clearSearch = (ImageButton)root.findViewById(R.id.kilux_builtin_search_clear);
        this.presetLabel = (TextView)root.findViewById(R.id.kilux_builtin_preset_label);
        root.findViewById(R.id.kilux_builtin_back).setOnClickListener(view -> finish());
        root.findViewById(R.id.kilux_builtin_preset).setOnClickListener(view -> this.showPresetMenu());
        this.retry.setOnClickListener(view -> this.load());
        this.search.addTextChangedListener(new TextWatcher(){

            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            public void afterTextChanged(Editable s) {
                KiluxBuiltinPluginsPanel.this.query = s.toString().trim();
                KiluxBuiltinPluginsPanel.this.clearSearch.setVisibility(KiluxBuiltinPluginsPanel.this.query.isEmpty() ? 8 : 0);
                KiluxBuiltinPluginsPanel.this.render();
            }
        });
        this.clearSearch.setOnClickListener(view -> {
            this.search.setText((CharSequence)"");
            this.search.clearFocus();
        });
        this.load();
    }



    private void load() {
        this.showLoading();
        this.client.loadToken(new KiluxClient.Callback<String>(){

            @Override
            public void onResult(String value) {
                KiluxBuiltinPluginsPanel.this.fetchCapabilities();
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                KiluxBuiltinPluginsPanel.this.showError(message);
            }
        });
    }

    private void fetchCapabilities() {
        this.client.listCapabilities(new KiluxClient.Callback<List<KiluxClient.BuiltinCapability>>(){

            @Override
            public void onResult(List<KiluxClient.BuiltinCapability> rows) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                KiluxBuiltinPluginsPanel.this.capabilities.clear();
                KiluxBuiltinPluginsPanel.this.capabilities.addAll(rows);
                KiluxBuiltinPluginsPanel.this.fetchPresets();
                KiluxBuiltinPluginsPanel.this.render();
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                KiluxBuiltinPluginsPanel.this.showError(message);
            }
        });
    }

    private void fetchPresets() {
        this.client.listPresets(new KiluxClient.Callback<List<KiluxClient.PresetInfo>>(){

            @Override
            public void onResult(List<KiluxClient.PresetInfo> rows) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                KiluxBuiltinPluginsPanel.this.presets.clear();
                KiluxBuiltinPluginsPanel.this.presets.addAll(rows);
                KiluxBuiltinPluginsPanel.this.presetTitles.clear();
                KiluxBuiltinPluginsPanel.this.defaultPresetId = "";
                String previous = KiluxBuiltinPluginsPanel.this.selectedPresetId;
                for (KiluxClient.PresetInfo preset : KiluxBuiltinPluginsPanel.this.presets) {
                    KiluxBuiltinPluginsPanel.this.presetTitles.put(preset.id, preset.title);
                    if (preset.isDefault) {
                        KiluxBuiltinPluginsPanel.this.defaultPresetId = preset.id;
                    }
                }
                // 刷新后保留用户正在查看的预设；它被删掉时回到默认预设。
                if (previous.isEmpty() || !KiluxBuiltinPluginsPanel.this.presetTitles.containsKey(previous)) {
                    previous = KiluxBuiltinPluginsPanel.this.defaultPresetId;
                }
                KiluxBuiltinPluginsPanel.this.selectPreset(previous);
                // 能力列表加载完成后会 render；这里只同步胶囊，避免并行请求时闪空态。
            }

            @Override
            public void onError(String message) {
            }
        });
    }

    private void selectPreset(String id) {
        this.selectedPresetId = id == null ? "" : id;
        String title = this.presetTitles.get(this.selectedPresetId);
        this.selectedPresetTitle = title == null ? "" : title;
        this.applyPresetPill();
    }

    private void applyPresetPill() {
        if (this.presetLabel == null) {
            return;
        }
        if (this.selectedPresetTitle.isEmpty()) {
            this.presetLabel.setText((CharSequence)"\u9009\u62e9\u9884\u8bbe");
            return;
        }
        boolean isDefault = this.selectedPresetId.equals(this.defaultPresetId);
        this.presetLabel.setText((CharSequence)(this.selectedPresetTitle + (isDefault ? "\uff08\u9ed8\u8ba4\uff09" : "")));
    }

    private void render() {
        boolean searching;
        if (this.content == null) {
            return;
        }
        this.content.removeAllViews();
        if (this.capabilities.isEmpty()) {
            this.showEmpty();
            return;
        }
        this.status.setVisibility(8);
        this.scroll.setVisibility(0);
        List<KiluxClient.BuiltinCapability> session = this.filter("session");
        List<KiluxClient.BuiltinCapability> global = this.filter("global");
        if (session.isEmpty() && global.isEmpty()) {
            this.showNoMatch();
            return;
        }
        boolean bl = searching = !this.query.isEmpty();
        if (!session.isEmpty()) {
            this.content.addView(this.groupHeader("\u4f1a\u8bdd\u63d2\u4ef6", "\u7531 Agent \u9884\u8bbe\u6309\u4f1a\u8bdd\u7ec4\u6210", session.size(), this.sessionCollapsed, () -> {
                this.sessionCollapsed = !this.sessionCollapsed;
                this.render();
            }));
            if (searching || !this.sessionCollapsed) {
                this.content.addView(this.grid(session));
            }
        }
        if (!global.isEmpty()) {
            this.content.addView(this.groupHeader("\u5168\u5c40\u63d2\u4ef6", "\u7cfb\u7edf\u4e0e\u6240\u6709\u4f1a\u8bdd\u5171\u7528", global.size(), this.globalCollapsed, () -> {
                this.globalCollapsed = !this.globalCollapsed;
                this.render();
            }));
            if (searching || !this.globalCollapsed) {
                this.content.addView(this.grid(global));
            }
        }
    }

    private View groupHeader(String title, String subtitle, int count, boolean collapsed, Runnable onToggle) {
        LinearLayout header = new LinearLayout(host);
        header.setOrientation(1);
        header.setPadding(0, this.dp(10.0f), 0, this.dp(8.0f));
        header.setClickable(true);
        header.setFocusable(true);
        LinearLayout titleRow = new LinearLayout(host);
        titleRow.setOrientation(0);
        titleRow.setGravity(16);
        ImageView arrow = new ImageView(host);
        arrow.setImageResource(R.drawable.ic_dsh_chevron_down_outline);
        arrow.setColorFilter(getColor(R.color.kilux_secondary));
        arrow.setRotation(collapsed ? -90.0f : 0.0f);
        titleRow.addView((View)arrow, (ViewGroup.LayoutParams)new LinearLayout.LayoutParams(this.dp(14.0f), this.dp(14.0f)));
        TextView titleView = new TextView(host);
        titleView.setText((CharSequence)title);
        titleView.setTextSize(2, 14.0f);
        titleView.setTypeface(Typeface.create((String)"sans-serif-medium", (int)0));
        titleView.setTextColor(getColor(R.color.kilux_text));
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-2, -2);
        titleParams.leftMargin = this.dp(6.0f);
        titleRow.addView((View)titleView, (ViewGroup.LayoutParams)titleParams);
        TextView countView = new TextView(host);
        countView.setText((CharSequence)(count + " \u4e2a"));
        countView.setTextSize(2, 12.0f);
        countView.setTextColor(getColor(R.color.kilux_tertiary));
        LinearLayout.LayoutParams countParams = new LinearLayout.LayoutParams(-2, -2);
        countParams.leftMargin = this.dp(8.0f);
        titleRow.addView((View)countView, (ViewGroup.LayoutParams)countParams);
        header.addView((View)titleRow);
        TextView subtitleView = new TextView(host);
        subtitleView.setText((CharSequence)subtitle);
        subtitleView.setTextSize(2, 12.0f);
        subtitleView.setTextColor(getColor(R.color.kilux_tertiary));
        LinearLayout.LayoutParams subtitleParams = new LinearLayout.LayoutParams(-2, -2);
        subtitleParams.leftMargin = this.dp(20.0f);
        subtitleParams.topMargin = this.dp(2.0f);
        header.addView((View)subtitleView, (ViewGroup.LayoutParams)subtitleParams);
        header.setOnClickListener(view -> onToggle.run());
        return header;
    }

    private int columns() {
        return getResources().getConfiguration().screenWidthDp >= 360 ? 2 : 1;
    }

    private View grid(List<KiluxClient.BuiltinCapability> rows) {
        LinearLayout grid = new LinearLayout(host);
        grid.setOrientation(1);
        int columns = this.columns();
        for (int start = 0; start < rows.size(); start += columns) {
            LinearLayout row = new LinearLayout(host);
            row.setOrientation(0);
            for (int offset = 0; offset < columns; ++offset) {
                LinearLayout.LayoutParams params;
                int index = start + offset;
                if (index < rows.size()) {
                    View card = this.createCard(rows.get(index));
                    params = new LinearLayout.LayoutParams(0, -2, 1.0f);
                    if (offset > 0) {
                        params.leftMargin = this.dp(10.0f);
                    }
                    row.addView(card, (ViewGroup.LayoutParams)params);
                    continue;
                }
                View filler = new View(host);
                params = new LinearLayout.LayoutParams(0, 1, 1.0f);
                if (offset > 0) {
                    params.leftMargin = this.dp(10.0f);
                }
                row.addView(filler, (ViewGroup.LayoutParams)params);
            }
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
            rowParams.bottomMargin = this.dp(10.0f);
            grid.addView((View)row, (ViewGroup.LayoutParams)rowParams);
        }
        return grid;
    }

    private View createCard(KiluxClient.BuiltinCapability capability) {
        View card = getLayoutInflater().inflate(R.layout.item_capability, (ViewGroup)this.content, false);
        TextView title = (TextView)card.findViewById(R.id.kilux_capability_title);
        TextView description = (TextView)card.findViewById(R.id.kilux_capability_description);
        TextView tag = (TextView)card.findViewById(R.id.kilux_capability_tag);
        title.setText((CharSequence)capability.title);
        if (capability.description.isEmpty()) {
            description.setVisibility(8);
        } else {
            description.setVisibility(0);
            description.setText((CharSequence)capability.description);
        }
        tag.setText((CharSequence)capability.tag);
        card.setOnClickListener(view -> this.showDetails(capability));
        return card;
    }

    private List<KiluxClient.BuiltinCapability> filter(String group) {
        ArrayList<KiluxClient.BuiltinCapability> rows = new ArrayList<KiluxClient.BuiltinCapability>();
        String needle = this.query.toLowerCase(Locale.ROOT);
        for (KiluxClient.BuiltinCapability capability : visibleForPreset(
            this.capabilities, group, this.selectedPresetId)) {
            if (!needle.isEmpty() && !matches(capability, needle)) continue;
            rows.add(capability);
        }
        return rows;
    }

    /**
     * 右上角胶囊选中的预设决定「会话插件」看到哪些行：只看该预设 mounts 里的能力。
     * 全局插件与预设无关，始终显示；没有选中预设时退回显示全部会话能力。
     */
    static List<KiluxClient.BuiltinCapability> visibleForPreset(
        List<KiluxClient.BuiltinCapability> rows, String group, String presetId) {
        ArrayList<KiluxClient.BuiltinCapability> visible = new ArrayList<KiluxClient.BuiltinCapability>();
        for (KiluxClient.BuiltinCapability capability : rows) {
            if (!group.equals(capability.group)) continue;
            if ("session".equals(group) && !presetId.isEmpty()
                && !capability.mountedBy.contains(presetId)) continue;
            visible.add(capability);
        }
        return visible;
    }

    private static boolean matches(KiluxClient.BuiltinCapability capability, String needle) {
        return capability.title.toLowerCase(Locale.ROOT).contains(needle) || capability.description.toLowerCase(Locale.ROOT).contains(needle) || capability.tag.toLowerCase(Locale.ROOT).contains(needle);
    }

    private void showLoading() {
        this.scroll.setVisibility(8);
        this.status.setVisibility(0);
        this.statusIcon.setVisibility(8);
        this.statusTitle.setText((CharSequence)"\u6b63\u5728\u52a0\u8f7d\u5185\u7f6e\u63d2\u4ef6\u2026");
        this.statusTitle.setTextColor(getColor(R.color.kilux_text));
        this.statusHint.setVisibility(8);
        this.retry.setVisibility(8);
    }

    private void showEmpty() {
        this.scroll.setVisibility(8);
        this.status.setVisibility(0);
        this.statusIcon.setVisibility(0);
        this.statusIcon.setImageResource(R.drawable.ic_dsh_plugin_pinwheel_outline);
        this.statusTitle.setText((CharSequence)"\u8fd8\u6ca1\u6709\u5185\u7f6e\u63d2\u4ef6");
        this.statusTitle.setTextColor(getColor(R.color.kilux_text));
        this.statusHint.setText((CharSequence)"\u5185\u6838\u6ca1\u6709\u62a5\u544a\u4efb\u4f55\u5185\u7f6e\u80fd\u529b\uff1b\u5347\u7ea7 kilux-agent \u540e\u518d\u6765\u770b\u3002");
        this.statusHint.setTextColor(getColor(R.color.kilux_tertiary));
        this.statusHint.setVisibility(0);
        this.retry.setVisibility(8);
    }

    private void showNoMatch() {
        this.scroll.setVisibility(8);
        this.status.setVisibility(0);
        this.statusIcon.setVisibility(0);
        this.statusIcon.setImageResource(R.drawable.ic_dsh_search_outline);
        this.statusTitle.setText((CharSequence)"\u6ca1\u6709\u5339\u914d\u7684\u63d2\u4ef6");
        this.statusTitle.setTextColor(getColor(R.color.kilux_text));
        this.statusHint.setText((CharSequence)"\u6362\u4e2a\u5173\u952e\u8bcd\uff0c\u6216\u70b9\u641c\u7d22\u6846\u53f3\u4fa7\u7684 \u00d7 \u6e05\u9664\u3002");
        this.statusHint.setTextColor(getColor(R.color.kilux_tertiary));
        this.statusHint.setVisibility(0);
        this.retry.setVisibility(8);
    }

    private void showError(String message) {
        this.scroll.setVisibility(8);
        this.status.setVisibility(0);
        this.statusIcon.setVisibility(8);
        this.statusTitle.setText((CharSequence)"\u52a0\u8f7d\u5931\u8d25");
        this.statusTitle.setTextColor(getColor(R.color.kilux_text));
        this.statusHint.setText((CharSequence)readableError(message));
        this.statusHint.setTextColor(getColor(R.color.kilux_error));
        this.statusHint.setVisibility(0);
        this.retry.setVisibility(0);
    }

    private static String readableError(String message) {
        String text;
        String string = text = message == null ? "" : message.trim();
        if (text.startsWith("HTTP 404")) {
            return "\u5f53\u524d\u5185\u6838\u7248\u672c\u8fd8\u6ca1\u6709\u5185\u7f6e\u80fd\u529b\u63a5\u53e3\uff08HTTP 404\uff09\u3002";
        }
        if (text.contains("Failed to connect") || text.contains("Connection refused")) {
            return "\u8fde\u4e0d\u4e0a kilux-agent\uff08127.0.0.1:7878\uff09\uff0c\u786e\u8ba4\u5185\u6838\u5df2\u542f\u52a8\u540e\u518d\u8bd5\u3002";
        }
        return text;
    }

    /** 只切换「正在查看」的预设；新会话默认仍在 Agent 预设页设置。 */
    private void showPresetMenu() {
        if (this.presets.isEmpty()) {
            this.toast("\u9884\u8bbe\u5217\u8868\u8fd8\u6ca1\u52a0\u8f7d\u597d\uff0c\u7a0d\u540e\u518d\u8bd5");
            return;
        }
        LinearLayout body = new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(this.dp(8.0f), this.dp(4.0f), this.dp(8.0f), this.dp(4.0f));

        TextView hint = new TextView(host);
        hint.setText((CharSequence)"\u53ea\u5207\u6362\u4e0b\u9762\u5217\u8868\u770b\u5230\u7684\u4f1a\u8bdd\u63d2\u4ef6\uff0c\u4e0d\u6539\u53d8\u65b0\u4f1a\u8bdd\u9ed8\u8ba4\u3002");
        hint.setTextSize(2, 12.0f);
        hint.setTextColor(getColor(R.color.kilux_tertiary));
        hint.setPadding(this.dp(16.0f), this.dp(2.0f), this.dp(16.0f), this.dp(6.0f));
        body.addView((View)hint);
        final AlertDialog dialog = new AlertDialog.Builder(host)
            .setTitle((CharSequence)"\u9009\u62e9\u8981\u67e5\u770b\u7684\u9884\u8bbe")
            .setView((View)body)
            .setNegativeButton((CharSequence)"\u53d6\u6d88", null)
            .create();

        for (KiluxClient.PresetInfo preset : this.presets) {
            String label = preset.title + (preset.isDefault ? "\uff08\u9ed8\u8ba4\uff09" : "");
            if (preset.id.equals(this.selectedPresetId)) label = "\u2713  " + label;
            TextView row = new TextView(host);
            row.setText((CharSequence)label);
            row.setTextSize(2, 15.0f);
            row.setTextColor(getColor(R.color.kilux_text));
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinHeight(this.dp(48.0f));
            row.setPadding(this.dp(16.0f), 0, this.dp(16.0f), 0);
            row.setBackgroundResource(android.R.drawable.list_selector_background);
            row.setOnClickListener(view -> {
                dialog.dismiss();
                this.selectPreset(preset.id);
                this.render();
            });
            body.addView((View)row, (ViewGroup.LayoutParams)new LinearLayout.LayoutParams(-1, -2));
        }
        dialog.show();
    }

    private void showDetails(KiluxClient.BuiltinCapability capability) {
        TextView line;
        LinearLayout body = new LinearLayout(host);
        body.setOrientation(1);
        body.setPadding(this.dp(24.0f), this.dp(4.0f), this.dp(24.0f), this.dp(4.0f));
        TextView description = new TextView(host);
        description.setText((CharSequence)capability.description);
        description.setTextSize(2, 13.0f);
        description.setTextColor(getColor(R.color.kilux_secondary));
        description.setLineSpacing((float)this.dp(2.0f), 1.0f);
        body.addView((View)description);
        body.addView((View)this.sectionTitle("\u53c2\u4e0e\u9884\u8bbe"));
        if (!capability.sessionGroup()) {
            line = this.detailLine(12.5f, getColor(R.color.kilux_secondary));
            line.setText((CharSequence)"\u5168\u5c40 \u00b7 \u7cfb\u7edf\u4e0e\u6240\u6709\u4f1a\u8bdd\u5171\u7528\uff0c\u4e0d\u53c2\u4e0e\u9884\u8bbe\u7ec4\u6210\u3002");
            body.addView((View)line, (ViewGroup.LayoutParams)this.detailParams(4));
        } else if (capability.mountedBy.isEmpty()) {
            line = this.detailLine(12.5f, getColor(R.color.kilux_tertiary));
            line.setText((CharSequence)"\u8fd9\u4e2a\u80fd\u529b\u6ca1\u6709\u88ab\u4efb\u4f55\u9884\u8bbe\u6302\u8f7d\u3002");
            body.addView((View)line, (ViewGroup.LayoutParams)this.detailParams(4));
        } else {
            for (String presetId : capability.mountedBy) {
                String title = this.presetTitles.get(presetId);
                TextView line2 = this.detailLine(12.5f, getColor(R.color.kilux_secondary));
                line2.setText((CharSequence)("\u00b7 " + (title == null || title.isEmpty() ? presetId : title)));
                body.addView((View)line2, (ViewGroup.LayoutParams)this.detailParams(4));
            }
        }
        body.addView((View)this.sectionTitle("\u88c5\u914d\u65b9\u5f0f"));
        TextView note = this.detailLine(12.5f, getColor(R.color.kilux_secondary));
        note.setText((CharSequence)"\u5185\u7f6e\u63d2\u4ef6\u6ca1\u6709\u5355\u72ec\u5f00\u5173\uff1a\u65b0\u5efa\u4f1a\u8bdd\u65f6\u7531\u9009\u4e2d\u7684 Agent \u9884\u8bbe\u51b3\u5b9a\u6302\u8f7d\u54ea\u4e9b\u80fd\u529b\u3002");
        note.setLineSpacing((float)this.dp(2.0f), 1.0f);
        body.addView((View)note, (ViewGroup.LayoutParams)this.detailParams(4));
        ScrollView scrollView = new ScrollView(host);
        scrollView.addView((View)body);
        int width = Math.max(this.dp(200.0f), getResources().getDisplayMetrics().widthPixels - this.dp(80.0f));
        body.measure(View.MeasureSpec.makeMeasureSpec((int)width, (int)Integer.MIN_VALUE), View.MeasureSpec.makeMeasureSpec((int)0, (int)0));
        int height = Math.min(body.getMeasuredHeight(), this.dp(380.0f));
        FrameLayout frame = new FrameLayout(host);
        frame.addView((View)scrollView, (ViewGroup.LayoutParams)new FrameLayout.LayoutParams(-1, Math.max(height, this.dp(80.0f))));
        new AlertDialog.Builder(host).setTitle((CharSequence)capability.title).setView((View)frame).setNegativeButton((CharSequence)"\u5173\u95ed", null).show();
    }

    private TextView sectionTitle(String text) {
        TextView title = new TextView(host);
        title.setText((CharSequence)text);
        title.setTextSize(2, 12.0f);
        title.setTypeface(Typeface.create((String)"sans-serif-medium", (int)0));
        title.setTextColor(getColor(R.color.kilux_secondary));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.topMargin = this.dp(14.0f);
        params.bottomMargin = this.dp(2.0f);
        title.setLayoutParams((ViewGroup.LayoutParams)params);
        return title;
    }

    private TextView detailLine(float sizeSp, int color2) {
        TextView line = new TextView(host);
        line.setTextSize(2, sizeSp);
        line.setTextColor(color2);
        return line;
    }

    private LinearLayout.LayoutParams detailParams(int topMarginDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = this.dp(topMarginDp);
        return params;
    }

    private void toast(String message) {
        Toast.makeText(host, (CharSequence)message, (int)0).show();
    }

    private int dp(float value) {
        return Math.max(1, Math.round(value * getResources().getDisplayMetrics().density));
    }
}
