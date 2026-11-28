package com.termux.app;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.termux.BuildConfig;
import com.termux.R;

import java.util.ArrayList;
import java.util.List;

/**
 * Kilux 设置界面（原生），照 DSH 的设置面板复刻：
 *
 * <ul>
 *   <li>面板骨架取自 {@code SettingsRoot.module.css} 的窄屏布局：标题行 + 关闭、
 *       横向的侧栏条目、可滚动的选项列；</li>
 *   <li>「通用设置」的行取自 ui-theme / ui-chat / ui-settings-general 的
 *       {@code settings.general.item} 贡献，行距 16dp、底部 0.5dp hairline；</li>
 *   <li>「模型」页取自 {@code ModelsSection.tsx}：标题 + 说明、提供商卡片、
 *       编辑卡片与虚线「添加模型提供商」。</li>
 * </ul>
 */
public final class KiluxSettingsActivity extends AppCompatActivity {

    private static final String SECTION_GENERAL = "general";
    private static final String SECTION_MODELS = "models";
    private static final String SECTION_PRESETS = "presets";
    private static final String SECTION_PLUGINS = "plugins";

    private LinearLayout nav;
    private LinearLayout options;
    private ScrollView optionsScroll;
    private android.widget.FrameLayout pageHost;
    private View presetsPage;
    private View pluginsPage;
    private KiluxPresetsPanel presetsPanel;
    private KiluxBuiltinPluginsPanel pluginsPanel;
    private final List<View> navCells = new ArrayList<>();

    private KiluxClient client;
    private KiluxClient.RuntimeConfig runtime = new KiluxClient.RuntimeConfig();
    private String section = SECTION_GENERAL;
    private String presetLabel = "工作区内修改";

    private LinearLayout generalView;
    private LinearLayout modelsView;
    private KiluxModelsPanel modelsPanel;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        KiluxTheme.apply(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_kilux_settings);
        client = new KiluxClient();

        nav = findViewById(R.id.kilux_settings_nav);
        options = findViewById(R.id.kilux_settings_options);
        optionsScroll = findViewById(R.id.kilux_settings_scroll);
        pageHost = findViewById(R.id.kilux_settings_page);
        findViewById(R.id.kilux_settings_close).setOnClickListener(view -> finish());
        findViewById(R.id.kilux_settings_open_config)
            .setOnClickListener(view -> showConfigFileDialog());

        buildNav();
        reloadConfig();
        showSection(SECTION_GENERAL);
    }

    @Override
    protected void onDestroy() {
        if (client != null) client.shutdown();
        super.onDestroy();
    }

    // ── 骨架 ────────────────────────────────────────────────────────────────

    private void buildNav() {
        nav.removeAllViews();
        navCells.clear();
        nav.addView(navCell("通用设置", R.drawable.ic_dsh_settings_outline, SECTION_GENERAL));
        nav.addView(navCell("模型", R.drawable.ic_dsh_data_outline, SECTION_MODELS));
        // 四个入口统一是页内 section：预设与内置插件共用各自面板，只是换内容区。
        nav.addView(navCell("Agent 预设", R.drawable.ic_dsh_sliders_two_outline, SECTION_PRESETS));
        nav.addView(navCell("内置插件", R.drawable.ic_dsh_plugin_pinwheel_outline, SECTION_PLUGINS));
        applyNavState();
    }

    /** 设置侧栏里的「跳转页」条目：样式与 section 条目一致，但点击打开新页面、不参与高亮。 */
    private View jumpCell(String label, int iconRes, final Class<?> target) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.HORIZONTAL);
        cell.setGravity(Gravity.CENTER);
        cell.setMinimumWidth(dp(108));
        cell.setPadding(dp(14), 0, dp(14), 0);
        cell.setClickable(true);
        cell.setFocusable(true);

        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        icon.setColorFilter(getColor(R.color.kilux_text));
        cell.addView(icon, new LinearLayout.LayoutParams(dp(16), dp(16)));

        TextView text = new TextView(this);
        text.setText(label);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        text.setTextColor(getColor(R.color.kilux_text));
        text.setSingleLine(true);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        textParams.leftMargin = dp(8);
        cell.addView(text, textParams);

        cell.setOnClickListener(view ->
            startActivity(new android.content.Intent(KiluxSettingsActivity.this, target)));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(40), 1f);
        params.rightMargin = dp(4);
        cell.setLayoutParams(params);
        return cell;
    }

    private View navCell(String label, int iconRes, String id) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.HORIZONTAL);
        cell.setGravity(Gravity.CENTER);
        cell.setMinimumWidth(dp(108));
        cell.setPadding(dp(14), 0, dp(14), 0);
        cell.setClickable(true);
        cell.setFocusable(true);
        cell.setTag(id);

        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        icon.setColorFilter(getColor(R.color.kilux_text));
        cell.addView(icon, new LinearLayout.LayoutParams(dp(16), dp(16)));

        TextView text = new TextView(this);
        text.setText(label);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        text.setTextColor(getColor(R.color.kilux_text));
        text.setSingleLine(true);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        textParams.leftMargin = dp(8);
        cell.addView(text, textParams);

        cell.setOnClickListener(view -> {
            section = id;
            applyNavState();
            showSection(id);
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(40), 1f);
        params.rightMargin = dp(4);
        cell.setLayoutParams(params);
        navCells.add(cell);
        return cell;
    }

    private void applyNavState() {
        android.widget.HorizontalScrollView navScroll =
            findViewById(R.id.kilux_settings_nav_scroll);
        for (View cell : navCells) {
            boolean active = section.equals(cell.getTag());
            cell.setBackgroundResource(active ? R.drawable.bg_settings_nav_active : 0);
            if (!active) cell.setBackground(null);
            if (active && navScroll != null) {
                // 选中的条目可能被右边裁掉（4 项在窄屏放不下），滚到可见位置。
                navScroll.post(() -> navScroll.smoothScrollTo(
                    Math.max(0, cell.getLeft() - dp(12)), 0));
            }
        }
    }

    private void showSection(String id) {
        if (SECTION_PRESETS.equals(id)) {
            showPresetsPage();
            return;
        }
        if (SECTION_PLUGINS.equals(id)) {
            showPluginsPage();
            return;
        }
        showPage(null);
        optionsScroll.setVisibility(View.VISIBLE);
        options.removeAllViews();
        if (SECTION_GENERAL.equals(id)) {
            if (generalView == null) generalView = buildGeneral();
            options.addView(generalView);
        } else {
            if (modelsPanel == null) {
                modelsPanel = new KiluxModelsPanel(this, client);
                modelsView = (LinearLayout) modelsPanel.view();
            } else {
                modelsPanel.refresh();
            }
            options.addView(modelsView);
        }
        optionsScroll.post(() -> optionsScroll.scrollTo(0, 0));
    }

    /** 只显示给定的整页内容（其余隐藏）；`null` 表示回到滚动选项列。 */
    private void showPage(View page) {
        if (presetsPage != null) {
            presetsPage.setVisibility(presetsPage == page ? View.VISIBLE : View.GONE);
        }
        if (pluginsPage != null) {
            pluginsPage.setVisibility(pluginsPage == page ? View.VISIBLE : View.GONE);
        }
    }

    /** Agent 预设：把预设页整页嵌进内容区，隐藏它自己的返回标题行。 */
    private void showPresetsPage() {
        optionsScroll.setVisibility(View.GONE);
        if (presetsPage == null) {
            presetsPage = getLayoutInflater().inflate(R.layout.activity_kilux_presets, pageHost, false);
            presetsPage.findViewById(R.id.kilux_presets_header).setVisibility(View.GONE);
            pageHost.addView(presetsPage, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
            presetsPanel = new KiluxPresetsPanel(this, presetsPage, client);
            presetsPanel.start();
        }
        showPage(presetsPage);
    }

    /** 内置插件：嵌入整页，隐藏返回箭头与标题，保留右侧默认预设胶囊。 */
    private void showPluginsPage() {
        optionsScroll.setVisibility(View.GONE);
        if (pluginsPage == null) {
            pluginsPage = getLayoutInflater().inflate(
                R.layout.activity_kilux_builtin_plugins, pageHost, false);
            pluginsPage.findViewById(R.id.kilux_builtin_back).setVisibility(View.GONE);
            pluginsPage.findViewById(R.id.kilux_builtin_title).setVisibility(View.GONE);
            // 嵌入时不需要状态栏留白（设置页自己已经有顶部区域）。
            pluginsPage.findViewById(R.id.kilux_builtin_header)
                .setPadding(dp(16), 0, dp(16), 0);
            pageHost.addView(pluginsPage, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
            pluginsPanel = new KiluxBuiltinPluginsPanel(this, pluginsPage, client);
            pluginsPanel.start();
        }
        showPage(pluginsPage);
    }

    // ── 通用设置 ────────────────────────────────────────────────────────────

    private LinearLayout buildGeneral() {
        LinearLayout section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);

        // 权限：新会话的默认权限模式（写入 kilux-agent 的 settings.json）。
        addRow(section, selectorRow("权限", "选择新会话的默认权限模式", presetLabel,
            control -> showPresetMenu(control)));

        // 重新查看新手引导：权限状态 + DeepSeek 密钥；从设置进入时完成后回到这里。
        addRow(section, selectorRow("新手引导",
            "重新查看权限与 DeepSeek API 密钥", "打开",
            control -> startActivity(new Intent(this, KiluxOnboardingActivity.class))));

        // 外观：三块 cube，选中态取持久化偏好。
        addRow(section, appearanceGroup());

        // 字号大小：只影响会话内容。
        addRow(section, fontSizeRow());

        addRow(section, selectorRow("工作步骤展示", "选择希望看到多少工具调用细节",
            labelOf(KiluxPrefs.TRANSCRIPT, TRANSCRIPT_VALUES, TRANSCRIPT_LABELS, "detailed"),
            control -> showPreferenceMenu(control, "工作步骤展示", KiluxPrefs.TRANSCRIPT,
                TRANSCRIPT_VALUES, TRANSCRIPT_LABELS)));

        // 「完全展开」从不收起轮次，所以收起时机和保留回复两行都不出现。
        if (!"verbose".equals(KiluxPrefs.get(this, KiluxPrefs.TRANSCRIPT, "detailed"))) {
            addRow(section, selectorRow("工作步骤收起时机", "选择何时自动收起工作步骤",
                labelOf(KiluxPrefs.COLLAPSE, COLLAPSE_VALUES, COLLAPSE_LABELS, "completion"),
                control -> showPreferenceMenu(control, "工作步骤收起时机", KiluxPrefs.COLLAPSE,
                    COLLAPSE_VALUES, COLLAPSE_LABELS)));

            addRow(section, selectorRow("收起后显示的回复", "工作步骤收起后，保留哪些助手回复",
                labelOf(KiluxPrefs.FOLDED, FOLDED_VALUES, FOLDED_LABELS, "all"),
                control -> showPreferenceMenu(control, "收起后显示的回复", KiluxPrefs.FOLDED,
                    FOLDED_VALUES, FOLDED_LABELS)));
        }

        addRow(section, selectorRow("繁忙时的发送行为",
            "智能体运行时发送按钮的行为：排队等当前轮结束，或插话给正在跑的轮次",
            labelOf(KiluxPrefs.BUSY_SEND, BUSY_SEND_VALUES, BUSY_SEND_LABELS, "steer"),
            control -> showPreferenceMenu(control, "繁忙时的发送行为", KiluxPrefs.BUSY_SEND,
                BUSY_SEND_VALUES, BUSY_SEND_LABELS)));

        addRow(section, selectorRow("性能与用量", "选择性能与用量信息展示的详细程度",
            labelOf(KiluxPrefs.PERF, PERF_VALUES, PERF_LABELS, "detailed"),
            control -> showPreferenceMenu(control, "性能与用量", KiluxPrefs.PERF,
                PERF_VALUES, PERF_LABELS)));

        // 当前版本：没有控制的纯文本行。
        TextView version = new TextView(this);
        version.setText(KiluxVersion.label(this));
        version.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        version.setTextColor(getColor(R.color.kilux_text));
        version.setPadding(0, dp(16), 0, dp(16));
        section.addView(version);
        return section;
    }

    private static final String[] TRANSCRIPT_VALUES = {"compact", "standard", "detailed", "verbose"};
    private static final String[] TRANSCRIPT_LABELS = {"简洁", "标准", "详细", "完全展开"};
    private static final String[] COLLAPSE_VALUES = {"completion", "next-input"};
    private static final String[] COLLAPSE_LABELS = {"回答结束后", "下次有新消息时"};
    private static final String[] FOLDED_VALUES = {"all", "final"};
    private static final String[] FOLDED_LABELS = {"全部回复", "仅最终回答"};
    private static final String[] BUSY_SEND_VALUES = {"queue", "steer"};
    private static final String[] BUSY_SEND_LABELS = {"排队发送", "插话发送"};
    private static final String[] PERF_VALUES = {"compact", "detailed", "off"};
    private static final String[] PERF_LABELS = {"简洁", "详细", "关闭"};

    private interface ControlClick {
        void onClick(View control);
    }

    private LinearLayout selectorRow(String title, String description, String value, ControlClick onClick) {
        LinearLayout row = rowShell(title, description);

        LinearLayout control = new LinearLayout(this);
        control.setOrientation(LinearLayout.HORIZONTAL);
        control.setGravity(Gravity.CENTER_VERTICAL);
        control.setBackgroundResource(R.drawable.bg_settings_selector);
        control.setPadding(dp(14), 0, dp(12), 0);
        control.setClickable(true);
        control.setFocusable(true);

        TextView label = new TextView(this);
        label.setText(value);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        label.setTextColor(getColor(R.color.kilux_text));
        control.addView(label);

        ImageView chevron = new ImageView(this);
        chevron.setImageResource(R.drawable.ic_dsh_chevron_down_outline);
        chevron.setColorFilter(getColor(R.color.kilux_text));
        LinearLayout.LayoutParams chevronParams = new LinearLayout.LayoutParams(dp(14), dp(14));
        chevronParams.leftMargin = dp(12);
        control.addView(chevron, chevronParams);

        row.addView(control, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
        control.setOnClickListener(view -> onClick.onClick(control));
        return row;
    }

    private LinearLayout switchRow(String title, String description, String key, boolean fallback) {
        LinearLayout row = rowShell(title, description);
        KiluxSwitchView toggle = new KiluxSwitchView(this);
        toggle.setChecked(!"false".equals(KiluxPrefs.get(this, key, fallback ? "true" : "false")));
        toggle.setOnClickListener(view -> {
            boolean next = !toggle.isChecked();
            toggle.setChecked(next);
            KiluxPrefs.put(this, key, next ? "true" : "false");
        });
        row.addView(toggle, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private LinearLayout appearanceGroup() {
        LinearLayout group = new LinearLayout(this);
        group.setOrientation(LinearLayout.VERTICAL);
        group.setPadding(0, dp(16), 0, dp(16));

        TextView title = new TextView(this);
        title.setText("外观");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        title.setTextColor(getColor(R.color.kilux_text));
        group.addView(title);

        String preference = KiluxPrefs.get(this, KiluxPrefs.APPEARANCE, "light");
        LinearLayout cubes = new LinearLayout(this);
        cubes.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams cubeRowParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cubeRowParams.topMargin = dp(8);
        group.addView(cubes, cubeRowParams);

        String[] values = {"light", "dark", "system"};
        String[] labels = {"浅色", "深色", "跟随系统"};
        int[] icons = {R.drawable.ic_dsh_light_outline, R.drawable.ic_dsh_dark_outline,
            R.drawable.ic_dsh_followsystem_outline};
        for (int index = 0; index < values.length; index += 1) {
            boolean selected = values[index].equals(preference);
            LinearLayout cube = new LinearLayout(this);
            cube.setOrientation(LinearLayout.VERTICAL);
            cube.setGravity(Gravity.CENTER);
            cube.setBackgroundResource(selected
                ? R.drawable.bg_settings_cube_selected
                : R.drawable.bg_settings_cube);
            cube.setPadding(dp(6), dp(12), dp(6), dp(12));
            cube.setClickable(true);
            cube.setFocusable(true);

            ImageView icon = new ImageView(this);
            icon.setImageResource(icons[index]);
            icon.setColorFilter(getColor(R.color.kilux_text));
            cube.addView(icon, new LinearLayout.LayoutParams(dp(16), dp(16)));

            TextView label = new TextView(this);
            label.setText(labels[index]);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            label.setTextColor(getColor(R.color.kilux_text));
            LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            labelParams.topMargin = dp(4);
            cube.addView(label, labelParams);

            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (index > 0) params.leftMargin = dp(8);
            cubes.addView(cube, params);

            String value = values[index];
            cube.setOnClickListener(view -> {
                KiluxPrefs.put(this, KiluxPrefs.APPEARANCE, value);
                KiluxTheme.apply(this);
                refreshSection();
            });
        }

        return group;
    }

    private LinearLayout fontSizeRow() {
        LinearLayout row = rowShell("字号大小", "仅影响会话内容的字号");

        LinearLayout control = new LinearLayout(this);
        control.setOrientation(LinearLayout.HORIZONTAL);
        control.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout stepper = new LinearLayout(this);
        stepper.setOrientation(LinearLayout.HORIZONTAL);
        stepper.setGravity(Gravity.CENTER_VERTICAL);
        stepper.setBackgroundResource(R.drawable.bg_settings_selector);
        stepper.setMinimumWidth(dp(72));
        stepper.setPadding(dp(8), 0, dp(6), 0);

        TextView value = new TextView(this);
        value.setText(String.valueOf(KiluxPrefs.fontSize(this)));
        value.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        value.setTextColor(getColor(R.color.kilux_text));
        value.setGravity(Gravity.CENTER);
        stepper.addView(value, new LinearLayout.LayoutParams(0, dp(36), 1f));

        LinearLayout arrows = new LinearLayout(this);
        arrows.setOrientation(LinearLayout.VERTICAL);
        arrows.setGravity(Gravity.CENTER);
        stepper.addView(arrows, new LinearLayout.LayoutParams(dp(18), dp(28)));

        ImageView up = arrowChip(true);
        ImageView down = arrowChip(false);
        arrows.addView(up, new LinearLayout.LayoutParams(dp(17), dp(12)));
        LinearLayout.LayoutParams downParams = new LinearLayout.LayoutParams(dp(17), dp(12));
        downParams.topMargin = dp(2);
        arrows.addView(down, downParams);

        up.setOnClickListener(view -> {
            KiluxPrefs.setFontSize(this, KiluxPrefs.fontSize(this) + 1);
            refreshSection();
        });
        down.setOnClickListener(view -> {
            KiluxPrefs.setFontSize(this, KiluxPrefs.fontSize(this) - 1);
            refreshSection();
        });
        control.addView(stepper);

        TextView unit = new TextView(this);
        unit.setText("px");
        unit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        unit.setTextColor(getColor(R.color.kilux_secondary));
        LinearLayout.LayoutParams unitParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        unitParams.leftMargin = dp(8);
        control.addView(unit, unitParams);

        row.addView(control);
        return row;
    }

    private ImageView arrowChip(boolean up) {
        ImageView chip = new ImageView(this);
        chip.setBackgroundResource(R.drawable.bg_settings_arrow);
        chip.setImageResource(R.drawable.ic_dsh_chevron_down_outline);
        chip.setColorFilter(getColor(R.color.kilux_text));
        chip.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        chip.setRotation(up ? 180f : 0f);
        chip.setClickable(true);
        chip.setFocusable(true);
        return chip;
    }

    /** 行外壳：标题 + 说明在左，控制位由调用方追加到右边。 */
    private LinearLayout rowShell(String title, String description) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(16), 0, dp(16));

        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setPadding(0, 0, dp(16), 0);
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView titleView = new TextView(this);
        titleView.setText(title);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        titleView.setTextColor(getColor(R.color.kilux_text));
        text.addView(titleView);

        if (description != null && !description.isEmpty()) {
            TextView descriptionView = new TextView(this);
            descriptionView.setText(description);
            descriptionView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            descriptionView.setTextColor(getColor(R.color.kilux_tertiary));
            LinearLayout.LayoutParams descriptionParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            descriptionParams.topMargin = dp(4);
            text.addView(descriptionView, descriptionParams);
        }
        return row;
    }

    /** 追加一行并画上 DSH 的 0.5dp hairline 分隔线。 */
    private void addRow(LinearLayout section, View row) {
        section.addView(row, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        View divider = new View(this);
        divider.setBackgroundColor(getColor(R.color.kilux_border_l2));
        section.addView(divider, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(0.5f)));
    }

    private String labelOf(String key, String[] values, String[] labels, String fallback) {
        String current = KiluxPrefs.get(this, key, fallback);
        for (int index = 0; index < values.length; index += 1) {
            if (values[index].equals(current)) return labels[index];
        }
        return labels[0];
    }

    private void showPreferenceMenu(View anchor, String title, String key,
                                    String[] values, String[] labels) {
        String current = KiluxPrefs.get(this, key, values[0]);
        String currentLabel = labelOf(key, values, labels, values[0]);
        showPopUpMenu(anchor, labels, currentLabel, (index, ignored) -> {
            KiluxPrefs.put(this, key, values[index]);
            refreshSection();
        });
    }

    private void refreshSection() {
        if (!SECTION_GENERAL.equals(section)) return;
        generalView = buildGeneral();
        options.removeAllViews();
        options.addView(generalView);
        optionsScroll.post(() -> optionsScroll.scrollTo(0, 0));
    }

    // ── 模型设置 ────────────────────────────────────────────────────────────

    /** 交给 {@link KiluxModelsPanel}：提供商、密钥、模型目录都从内核读取。 */
    private LinearLayout buildModels() {
        if (modelsPanel == null) modelsPanel = new KiluxModelsPanel(this, client);
        return (LinearLayout) modelsPanel.view();
    }

    private void showPresetMenu(View anchor) {
        String[] labels = {"仅可查看", "工作区内修改", "完全权限"};
        String[] values = {"read-only", "workspace-write", "danger-full-access"};
        showPopUpMenu(anchor, labels, presetLabel, (index, ignored) ->
            client.setConfig(null, null, null, null, null, values[index],
                new KiluxClient.Callback<KiluxClient.RuntimeConfig>() {
                    @Override
                    public void onResult(KiluxClient.RuntimeConfig config) {
                        runtime = config;
                        presetLabel = presetLabelOf(config.preset);
                        refreshSection();
                    }

                    @Override
                    public void onError(String message) {
                        toast("保存失败：" + message);
                    }
                }));
    }

    // ── 数据 ────────────────────────────────────────────────────────────────

    private void reloadConfig() {
        client.config(new KiluxClient.Callback<KiluxClient.RuntimeConfig>() {
            @Override
            public void onResult(KiluxClient.RuntimeConfig config) {
                runtime = config;
                presetLabel = presetLabelOf(config.preset);
                if (SECTION_GENERAL.equals(section)) refreshSection();
            }

            @Override
            public void onError(String message) {
                // kilux-agent 还没起来时保持上次的值，设置界面仍然可用。
            }
        });
    }

    private String presetLabelOf(String preset) {
        if ("read-only".equals(preset)) return "仅可查看";
        if ("danger-full-access".equals(preset)) return "完全权限";
        return "工作区内修改";
    }

    // ── 弹层与对话框 ─────────────────────────────────────────────────────────

    private interface MenuPick {
        void onPick(int index, String label);
    }

    private void showPopUpMenu(View anchor, String[] labels, String current, MenuPick onPick) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(6), dp(6), dp(6), dp(6));
        GradientDrawable background = new GradientDrawable();
        background.setColor(getColor(R.color.kilux_module));
        background.setCornerRadius(dp(16));
        background.setStroke(Math.max(1, dp(0.5f)), getColor(R.color.kilux_border));
        card.setBackground(background);
        card.setElevation(dp(8));

        final PopupWindow popup = new PopupWindow(card,
            dp(240), ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setOutsideTouchable(true);
        popup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));

        for (int index = 0; index < labels.length; index += 1) {
            String label = labels[index];
            boolean selected = label.equals(current);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(10), dp(10), dp(10));

            TextView text = new TextView(this);
            text.setText(label);
            text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            text.setTextColor(getColor(R.color.kilux_text));
            row.addView(text, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (selected) {
                ImageView check = new ImageView(this);
                check.setImageResource(R.drawable.ic_dsh_check_circle_outline);
                check.setColorFilter(getColor(R.color.kilux_text));
                row.addView(check, new LinearLayout.LayoutParams(dp(14), dp(14)));
            }
            final int picked = index;
            row.setOnClickListener(view -> {
                popup.dismiss();
                onPick.onPick(picked, label);
            });
            card.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40)));
        }

        card.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int height = card.getMeasuredHeight();
        int[] location = new int[2];
        anchor.getLocationOnScreen(location);
        int width = dp(240);
        int x = Math.max(dp(8), location[0] + anchor.getWidth() - width);
        int y = location[1] + anchor.getHeight() + dp(6);
        popup.showAtLocation(anchor, Gravity.NO_GRAVITY, x, y);
    }

    private void showConfigFileDialog() {
        new AlertDialog.Builder(this)
            .setTitle("配置文件")
            .setMessage("配置文件\n~/.kilux/config.toml\n\n运行期设置\n~/.kilux/settings.json")
            .setPositiveButton("关闭", null)
            .show();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private int dp(float value) {
        return Math.max(1, Math.round(value * getResources().getDisplayMetrics().density));
    }
}
