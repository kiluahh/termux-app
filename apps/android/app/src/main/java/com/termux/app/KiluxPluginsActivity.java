package com.termux.app;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.termux.R;

import java.util.ArrayList;
import java.util.List;

/**
 * 插件页（原生）：对齐 DSH 的 {@code ui-plugin-manager}。
 *
 * <p>20sp/500 标题 + 13sp 说明、右上「+ 添加插件」分体按钮、分组「已安装插件」、
 * DSH 风格的无边框插件行（40dp 描边图标、14sp 名称、12sp 版本、13sp 单行描述、
 * 能力 chips、36×20 开关），底部是设置里「内置插件」页的入口。
 * 详情页是整屏 Dialog：来源信息、包含的组件、启用开关、卸载。
 */
public final class KiluxPluginsActivity extends AppCompatActivity {

    private KiluxClient client;
    private RecyclerView list;
    private View status;
    private TextView statusTitle;
    private TextView statusHint;
    private TextView retry;
    private PluginAdapter adapter;
    private final List<KiluxClient.PluginInfo> plugins = new ArrayList<>();
    private android.widget.PopupWindow popup;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        KiluxTheme.apply(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_kilux_plugins);
        client = new KiluxClient();

        list = findViewById(R.id.kilux_plugins_list);
        status = findViewById(R.id.kilux_plugins_status);
        statusTitle = findViewById(R.id.kilux_plugins_status_title);
        statusHint = findViewById(R.id.kilux_plugins_status_hint);
        retry = findViewById(R.id.kilux_plugins_retry);

        list.setLayoutManager(new LinearLayoutManager(this));
        adapter = new PluginAdapter();
        list.setAdapter(adapter);
        list.setItemAnimator(null);

        findViewById(R.id.kilux_plugins_back).setOnClickListener(view -> finish());
        findViewById(R.id.kilux_plugins_add).setOnClickListener(view -> showInstallDialog());
        findViewById(R.id.kilux_plugins_add_more).setOnClickListener(this::showAddMenu);
        findViewById(R.id.kilux_plugins_builtin).setOnClickListener(view ->
            startActivity(new Intent(this, KiluxBuiltinPluginsActivity.class)));
        retry.setOnClickListener(view -> {
            if ("添加插件".equals(retry.getText().toString())) {
                showInstallDialog();
            } else {
                load();
            }
        });

        load();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (client != null) load();
    }

    @Override
    protected void onDestroy() {
        if (client != null) client.shutdown();
        super.onDestroy();
    }

    // ── 数据 ────────────────────────────────────────────────────────────────

    private void load() {
        showLoading();
        client.loadToken(new KiluxClient.Callback<String>() {
            @Override
            public void onResult(String value) {
                fetchPlugins();
            }

            @Override
            public void onError(String message) {
                showError(message);
            }
        });
    }

    private void fetchPlugins() {
        client.listPlugins(new KiluxClient.Callback<List<KiluxClient.PluginInfo>>() {
            @Override
            public void onResult(List<KiluxClient.PluginInfo> rows) {
                if (isFinishing() || isDestroyed()) return;
                plugins.clear();
                plugins.addAll(rows);
                adapter.submit(plugins);
                if (plugins.isEmpty()) {
                    showEmpty();
                } else {
                    status.setVisibility(View.GONE);
                    list.setVisibility(View.VISIBLE);
                }
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) return;
                showError(message);
            }
        });
    }

    private void togglePlugin(final KiluxClient.PluginInfo plugin, final boolean enabled,
                              final KiluxSwitchView control) {
        control.setEnabled(false);
        client.togglePlugin(plugin.id, enabled, new KiluxClient.Callback<Void>() {
            @Override
            public void onResult(Void value) {
                plugin.enabled = enabled;
                control.setEnabled(true);
                fetchPlugins();
            }

            @Override
            public void onError(String message) {
                control.setChecked(!enabled);
                control.setEnabled(true);
                toast(message);
            }
        });
    }

    private void runInstall(String dir) {
        if (dir.isEmpty()) {
            toast("请填写插件目录");
            return;
        }
        client.installPlugin(dir, new KiluxClient.Callback<String>() {
            @Override
            public void onResult(String id) {
                toast(id.isEmpty() ? "已安装插件" : "已安装 " + id);
                load();
            }

            @Override
            public void onError(String message) {
                toast(message);
            }
        });
    }

    private void runUninstall(final KiluxClient.PluginInfo plugin, final Dialog dialog) {
        client.uninstallPlugin(plugin.id, new KiluxClient.Callback<Void>() {
            @Override
            public void onResult(Void value) {
                toast("已卸载 " + displayName(plugin));
                if (dialog != null) dialog.dismiss();
                load();
            }

            @Override
            public void onError(String message) {
                toast(message);
            }
        });
    }

    // ── 状态 ────────────────────────────────────────────────────────────────

    private void showLoading() {
        list.setVisibility(View.GONE);
        status.setVisibility(View.VISIBLE);
        statusTitle.setText("正在加载插件…");
        statusHint.setVisibility(View.GONE);
        retry.setVisibility(View.GONE);
    }

    private void showEmpty() {
        list.setVisibility(View.GONE);
        status.setVisibility(View.VISIBLE);
        statusTitle.setText("还没有安装任何插件。");
        statusHint.setText("把 DSH 插件目录放进 ~/.kilux/plugins，或用下面的按钮安装。");
        statusHint.setVisibility(View.VISIBLE);
        retry.setText("添加插件");
        retry.setVisibility(View.VISIBLE);
    }

    private void showError(String message) {
        list.setVisibility(View.GONE);
        status.setVisibility(View.VISIBLE);
        statusTitle.setText("无法读取插件");
        statusHint.setText(readableError(message));
        statusHint.setVisibility(View.VISIBLE);
        retry.setText("重试");
        retry.setVisibility(View.VISIBLE);
    }

    private static String readableError(String message) {
        String text = message == null ? "" : message.trim();
        if (text.startsWith("HTTP 404")) {
            return "当前内核版本还没有插件接口（HTTP 404）。";
        }
        if (text.contains("Failed to connect") || text.contains("Connection refused")) {
            return "连不上 kilux-agent（127.0.0.1:7878），确认内核已启动后再试。";
        }
        return text;
    }

    // ── 添加插件 ────────────────────────────────────────────────────────────

    private void showAddMenu(View anchor) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(6);
        card.setPadding(pad, pad, pad, pad);
        GradientDrawable background = new GradientDrawable();
        background.setColor(getColor(R.color.kilux_page));
        background.setCornerRadius(dp(12));
        background.setStroke(dp(1), getColor(R.color.kilux_border_l3));
        card.setBackground(background);
        card.setElevation(dp(12));

        final android.widget.PopupWindow window = new android.widget.PopupWindow(card,
            dp(260), ViewGroup.LayoutParams.WRAP_CONTENT, true);
        window.setOutsideTouchable(true);
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setElevation(dp(12));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(8), dp(10), dp(8));
        row.setBackgroundResource(R.drawable.kilux_bg_tab);
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_dsh_download_outline);
        icon.setColorFilter(getColor(R.color.kilux_secondary));
        row.addView(icon, new LinearLayout.LayoutParams(dp(14), dp(14)));

        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textParams.setMarginStart(dp(10));
        row.addView(text, textParams);
        TextView title = new TextView(this);
        title.setText("安装第三方插件");
        title.setTextColor(getColor(R.color.kilux_text));
        title.setTextSize(13);
        text.addView(title);
        TextView desc = new TextView(this);
        desc.setText("支持本地目录，Kilux 会复制整份 DSH bundle");
        desc.setTextColor(getColor(R.color.kilux_tertiary));
        desc.setTextSize(12);
        text.addView(desc);
        card.addView(row);
        row.setOnClickListener(view -> {
            window.dismiss();
            showInstallDialog();
        });

        card.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int[] location = new int[2];
        anchor.getLocationOnScreen(location);
        int x = location[0] + anchor.getWidth() - dp(260);
        int y = location[1] + anchor.getHeight() + dp(4);
        if (popup != null && popup.isShowing()) popup.dismiss();
        popup = window;
        window.showAtLocation(anchor, Gravity.NO_GRAVITY, Math.max(dp(8), x), y);
    }

    private void showInstallDialog() {
        final EditText input = new EditText(this);
        input.setHint("/sdcard/Download/dsh-superpowers");
        input.setHintTextColor(getColor(R.color.kilux_tertiary));
        input.setTextColor(getColor(R.color.kilux_text));
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setPadding(dp(8), 0, dp(8), 0);
        input.setBackgroundResource(R.drawable.kilux_bg_field);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(4), dp(20), 0);
        TextView hint = new TextView(this);
        hint.setText("输入插件目录的绝对路径，Kilux 会把整份 DSH bundle 复制进插件根目录。");
        hint.setTextColor(getColor(R.color.kilux_secondary));
        hint.setTextSize(12);
        box.addView(hint);
        LinearLayout.LayoutParams inputParams =
            new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36));
        inputParams.topMargin = dp(10);
        box.addView(input, inputParams);

        AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle("安装插件")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("确定", (d, which) ->
                runInstall(input.getText().toString().trim()))
            .create();
        dialog.setOnShowListener(shown -> {
            android.view.Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(getDrawable(R.drawable.kilux_bg_dialog));
            }
        });
        dialog.show();
    }

    // ── 详情 ────────────────────────────────────────────────────────────────

    private void showDetails(final KiluxClient.PluginInfo plugin) {
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        View root = LayoutInflater.from(this)
            .inflate(R.layout.dialog_kilux_plugin_detail, null);
        int topInset = systemSize("status_bar_height");
        int bottomInset = systemSize("navigation_bar_height");
        root.setPadding(0, topInset, 0, bottomInset);

        TextView crumb = root.findViewById(R.id.kilux_plugin_detail_crumb);
        crumb.setText("插件 / " + displayName(plugin));
        TextView title = root.findViewById(R.id.kilux_plugin_detail_title);
        title.setText(displayName(plugin));
        TextView version = root.findViewById(R.id.kilux_plugin_detail_version);
        version.setText(plugin.version.isEmpty() ? "版本未知" : "v" + plugin.version);
        TextView description = root.findViewById(R.id.kilux_plugin_detail_description);
        description.setText(plugin.description.isEmpty()
            ? "这个插件没有填写描述。" : plugin.description);
        description.setVisibility(plugin.description.isEmpty() ? View.GONE : View.VISIBLE);

        ((TextView) root.findViewById(R.id.kilux_plugin_detail_source)).setText("本地目录");
        ((TextView) root.findViewById(R.id.kilux_plugin_detail_current)).setText(
            plugin.version.isEmpty() ? "—" : "v" + plugin.version);
        ((TextView) root.findViewById(R.id.kilux_plugin_detail_dir)).setText(plugin.dir);

        LinearLayout components = root.findViewById(R.id.kilux_plugin_detail_components);
        bindComponents(components, plugin);

        FrameLayout switchSlot = root.findViewById(R.id.kilux_plugin_detail_switch);
        KiluxSwitchView toggle = new KiluxSwitchView(this);
        toggle.setChecked(plugin.enabled);
        switchSlot.addView(toggle, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        toggle.setOnClickListener(view -> {
            boolean enabled = toggle.isChecked();
            toggle.setEnabled(false);
            client.togglePlugin(plugin.id, enabled, new KiluxClient.Callback<Void>() {
                @Override
                public void onResult(Void value) {
                    plugin.enabled = enabled;
                    toggle.setEnabled(true);
                    toast(enabled ? "已启用插件" : "已暂停插件");
                    fetchPlugins();
                }

                @Override
                public void onError(String message) {
                    toggle.setChecked(!enabled);
                    toggle.setEnabled(true);
                    toast(message);
                }
            });
        });

        root.findViewById(R.id.kilux_plugin_detail_back)
            .setOnClickListener(view -> dialog.dismiss());
        root.findViewById(R.id.kilux_plugin_detail_uninstall)
            .setOnClickListener(view -> confirmUninstall(plugin, dialog));

        dialog.setContentView(root);
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.5f);
        }
        dialog.show();
        if (window != null) {
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
        }
    }

    private void bindComponents(LinearLayout container, KiluxClient.PluginInfo plugin) {
        container.removeAllViews();
        if (plugin.capabilities.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("这个插件包不包含任何组件。");
            empty.setTextColor(getColor(R.color.kilux_tertiary));
            empty.setTextSize(13);
            empty.setPadding(dp(12), dp(12), dp(12), dp(12));
            container.addView(empty);
            return;
        }
        for (int index = 0; index < plugin.capabilities.size(); index += 1) {
            KiluxClient.Capability capability = plugin.capabilities.get(index);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(12), dp(10), dp(12), dp(10));

            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            TextView label = new TextView(this);
            label.setText(capability.label.isEmpty() ? capability.kind : capability.label);
            label.setTextColor(getColor(R.color.kilux_text));
            label.setTextSize(14);
            head.addView(label, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView support = new TextView(this);
            support.setTextSize(12);
            if (capability.nativeSupport()) {
                support.setText("原生可用");
                support.setTextColor(getColor(R.color.kilux_state_green));
            } else if ("partial".equals(capability.support)) {
                support.setText("部分可用");
                support.setTextColor(getColor(R.color.kilux_warn));
            } else {
                support.setText("不支持");
                support.setTextColor(getColor(R.color.kilux_tertiary));
            }
            head.addView(support);
            row.addView(head);

            if (!capability.detail.isEmpty()) {
                TextView detail = new TextView(this);
                detail.setText(capability.detail);
                detail.setTextColor(getColor(R.color.kilux_secondary));
                detail.setTextSize(12);
                detail.setPadding(0, dp(2), 0, 0);
                row.addView(detail);
            }
            container.addView(row);
            if (index < plugin.capabilities.size() - 1) {
                View divider = new View(this);
                divider.setBackgroundColor(getColor(R.color.kilux_border_l3));
                container.addView(divider, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
            }
        }
    }

    private void confirmUninstall(final KiluxClient.PluginInfo plugin, final Dialog dialog) {
        AlertDialog confirm = new AlertDialog.Builder(this)
            .setTitle("卸载「" + displayName(plugin) + "」？")
            .setMessage("只删除插件根目录里的拷贝，它的技能会立即从 Agent 的技能目录消失。")
            .setNegativeButton("取消", null)
            .setPositiveButton("卸载", (d, which) -> runUninstall(plugin, dialog))
            .create();
        confirm.setOnShowListener(shown -> {
            android.view.Window window = confirm.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(getDrawable(R.drawable.kilux_bg_dialog));
            }
        });
        confirm.show();
    }

    private int systemSize(String name) {
        int id = getResources().getIdentifier(name, "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : 0;
    }

    private static String displayName(KiluxClient.PluginInfo plugin) {
        if (!plugin.title.isEmpty()) return plugin.title;
        if (!plugin.id.isEmpty()) return plugin.id;
        return "插件";
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private int dp(int value) {
        return Math.max(1, Math.round(value * getResources().getDisplayMetrics().density));
    }

    // ── 列表 ────────────────────────────────────────────────────────────────

    private final class PluginAdapter extends RecyclerView.Adapter<PluginAdapter.Holder> {

        private final List<KiluxClient.PluginInfo> items = new ArrayList<>();

        void submit(List<KiluxClient.PluginInfo> next) {
            items.clear();
            items.addAll(next);
            notifyDataSetChanged();
        }

        @Override
        public Holder onCreateViewHolder(ViewGroup parent, int viewType) {
            return new Holder(LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_plugin, parent, false));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        @Override
        public void onBindViewHolder(Holder holder, int position) {
            final KiluxClient.PluginInfo plugin = items.get(position);
            holder.title.setText(displayName(plugin));
            if (plugin.version.isEmpty()) {
                holder.version.setVisibility(View.GONE);
            } else {
                holder.version.setVisibility(View.VISIBLE);
                holder.version.setText("v" + plugin.version);
            }
            if (plugin.description.isEmpty()) {
                holder.description.setVisibility(View.GONE);
            } else {
                holder.description.setVisibility(View.VISIBLE);
                holder.description.setText(plugin.description);
            }
            bindCapabilities(holder.chips, plugin);
            holder.toggle.setChecked(plugin.enabled);
            holder.toggle.setOnClickListener(view ->
                togglePlugin(plugin, holder.toggle.isChecked(), holder.toggle));
            holder.itemView.setOnClickListener(view -> showDetails(plugin));
        }

        /**
         * 能力 chips：每一档能力都要露出来——只有一项的插件也要说明「不支持」，
         * 否则用户看到一个能拨的开关却不知道它其实没有可用能力。
         */
        private void bindCapabilities(LinearLayout container, KiluxClient.PluginInfo plugin) {
            container.removeAllViews();
            if (plugin.capabilities.isEmpty()) {
                container.setVisibility(View.GONE);
                return;
            }
            container.setVisibility(View.VISIBLE);
            for (KiluxClient.Capability capability : plugin.capabilities) {
                TextView chip = new TextView(KiluxPluginsActivity.this);
                chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                chip.setIncludeFontPadding(false);
                chip.setGravity(Gravity.CENTER);
                chip.setPadding(dp(8), 0, dp(8), 0);
                String label = capability.label.isEmpty() ? capability.kind : capability.label;
                if (!plugin.enabled) {
                    chip.setText("已暂停 · " + label);
                    chip.setTextColor(getColor(R.color.kilux_tertiary));
                    chip.setBackgroundResource(R.drawable.kilux_bg_plugin_chip_off);
                } else if (capability.nativeSupport()) {
                    chip.setText(label + " · " + plugin.skillLines.size());
                    chip.setTextColor(getColor(R.color.kilux_text));
                    chip.setBackgroundResource(R.drawable.kilux_bg_plugin_chip);
                } else {
                    chip.setText("不支持 · " + label);
                    chip.setTextColor(getColor(R.color.kilux_tertiary));
                    chip.setBackgroundResource(R.drawable.kilux_bg_plugin_chip_off);
                }
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(20));
                params.rightMargin = dp(6);
                container.addView(chip, params);
            }
        }

        final class Holder extends RecyclerView.ViewHolder {
            final TextView title;
            final TextView version;
            final TextView description;
            final LinearLayout chips;
            final KiluxSwitchView toggle;

            Holder(View root) {
                super(root);
                title = root.findViewById(R.id.kilux_plugin_title);
                version = root.findViewById(R.id.kilux_plugin_version);
                description = root.findViewById(R.id.kilux_plugin_description);
                chips = root.findViewById(R.id.kilux_plugin_chips);
                FrameLayout switchSlot = root.findViewById(R.id.kilux_plugin_switch);
                toggle = new KiluxSwitchView(KiluxPluginsActivity.this);
                switchSlot.addView(toggle, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            }
        }
    }
}
