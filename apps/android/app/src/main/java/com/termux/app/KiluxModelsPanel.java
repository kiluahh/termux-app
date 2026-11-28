package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.termux.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 设置 → 模型：提供商卡片、编辑卡片与「添加模型提供商」。
 *
 * <p>照 DSH 的 ModelsSection/ProviderEditor：每个提供商一行（名称 + 凭据点 +
 * 编辑/删除），点开后在卡片内展开 API 密钥、自定义设置（地址、重试策略、
 * 模型目录）与取消/保存。目录、密钥状态和模型都来自内核，界面不再写死。
 */
final class KiluxModelsPanel {

    private final Activity host;
    private final KiluxClient client;
    private final LinearLayout root;
    private final LinearLayout body;
    private KiluxClient.ProvidersSnapshot snapshot;
    private String openEditorId;
    private boolean loading;
    private String loadError;

    KiluxModelsPanel(Activity host, KiluxClient client) {
        this.host = host;
        this.client = client;

        root = new LinearLayout(host);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = KiluxFormKit.title(host, "模型");
        root.addView(title);
        TextView intro = KiluxFormKit.text(host, "填入各提供商的 API 密钥即可使用其模型。",
            14, KiluxFormKit.color(host, R.color.kilux_tertiary), false);
        LinearLayout.LayoutParams introParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        introParams.topMargin = KiluxFormKit.dp(host, 4);
        root.addView(intro, introParams);

        body = new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyParams.topMargin = KiluxFormKit.dp(host, 24);
        root.addView(body, bodyParams);

        refresh();
    }

    View view() {
        return root;
    }

    /** 重新读取提供商与目录；页面每次显示时也调用。 */
    void refresh() {
        if (loading) return;
        loading = true;
        loadError = null;
        render();
        client.providers(new KiluxClient.Callback<KiluxClient.ProvidersSnapshot>() {
            @Override
            public void onResult(KiluxClient.ProvidersSnapshot value) {
                loading = false;
                snapshot = value;
                if (host.isFinishing()) return;
                render();
            }

            @Override
            public void onError(String message) {
                loading = false;
                loadError = message;
                if (host.isFinishing()) return;
                render();
            }
        });
    }

    private void render() {
        body.removeAllViews();
        if (loadError != null) {
            TextView error = KiluxFormKit.text(host, "加载提供商目录失败：" + loadError,
                13, KiluxFormKit.color(host, R.color.kilux_error), false);
            body.addView(error);
            TextView retry = KiluxFormKit.outlineButton(host, "重试");
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, KiluxFormKit.dp(host, 32));
            params.topMargin = KiluxFormKit.dp(host, 10);
            body.addView(retry, params);
            retry.setOnClickListener(view -> refresh());
            return;
        }
        if (snapshot == null) {
            body.addView(KiluxFormKit.text(host, "正在加载提供商…", 13,
                KiluxFormKit.color(host, R.color.kilux_tertiary), false));
            return;
        }
        for (KiluxClient.ProviderInfo provider : snapshot.providers) {
            body.addView(providerCard(provider));
        }
        TextView add = KiluxFormKit.outlineButton(host, "＋  添加模型提供商");
        add.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        add.setBackgroundResource(R.drawable.bg_settings_add);
        LinearLayout.LayoutParams addParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, KiluxFormKit.dp(host, 44));
        addParams.topMargin = KiluxFormKit.dp(host, 12);
        body.addView(add, addParams);
        add.setOnClickListener(view -> new KiluxProviderDialog(host, client, snapshot, this::refresh).show());
    }

    private View providerCard(KiluxClient.ProviderInfo provider) {
        LinearLayout card = KiluxFormKit.card(host);

        LinearLayout head = new LinearLayout(host);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = KiluxFormKit.text(host, provider.displayName, 14,
            KiluxFormKit.color(host, R.color.kilux_text), true);
        head.addView(name);

        View dot = new View(host);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(KiluxFormKit.color(host, provider.keyConfigured
            ? R.color.kilux_state_green : R.color.kilux_state_red));
        dot.setBackground(dotBg);
        LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(
            KiluxFormKit.dp(host, 8), KiluxFormKit.dp(host, 8));
        dotParams.leftMargin = KiluxFormKit.dp(host, 6);
        head.addView(dot, dotParams);
        dot.setContentDescription(provider.keyConfigured ? "API 密钥已配置" : "API 密钥缺失");

        View spacer = new View(host);
        head.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        if (provider.removable) {
            TextView remove = KiluxFormKit.textButton(host, "删除");
            remove.setTextColor(KiluxFormKit.color(host, R.color.kilux_state_red));
            head.addView(remove);
            remove.setOnClickListener(view -> confirmRemove(provider));
        }

        TextView edit = KiluxFormKit.outlineButton(host, "编辑");
        edit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        edit.setPadding(KiluxFormKit.dp(host, 10), 0, KiluxFormKit.dp(host, 10), 0);
        LinearLayout.LayoutParams editParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, KiluxFormKit.dp(host, 28));
        editParams.leftMargin = KiluxFormKit.dp(host, 4);
        head.addView(edit, editParams);
        edit.setOnClickListener(view -> {
            openEditorId = provider.id.equals(openEditorId) ? null : provider.id;
            render();
        });
        card.addView(head);

        if (provider.id.equals(openEditorId)) {
            View editor = buildEditor(provider);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.topMargin = KiluxFormKit.dp(host, 14);
            card.addView(editor, params);
        }
        return card;
    }

    /** 一个提供商的编辑卡片。 */
    private View buildEditor(KiluxClient.ProviderInfo provider) {
        LinearLayout editor = new LinearLayout(host);
        editor.setOrientation(LinearLayout.VERTICAL);
        editor.setBackgroundResource(R.drawable.bg_settings_editor);
        editor.setPadding(KiluxFormKit.dp(host, 16), KiluxFormKit.dp(host, 14),
            KiluxFormKit.dp(host, 16), KiluxFormKit.dp(host, 14));

        // 标题：展示名 + 路由 id（DSH 的 editorHeader）。
        LinearLayout titleRow = new LinearLayout(host);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(KiluxFormKit.text(host, provider.displayName, 14,
            KiluxFormKit.color(host, R.color.kilux_text), true));
        if (!provider.id.equals(provider.displayName)) {
            TextView route = KiluxFormKit.text(host, provider.id, 12,
                KiluxFormKit.color(host, R.color.kilux_tertiary), false);
            LinearLayout.LayoutParams routeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            routeParams.leftMargin = KiluxFormKit.dp(host, 6);
            titleRow.addView(route, routeParams);
        }
        editor.addView(titleRow);

        // API 密钥：标签 + 帮助圆点。
        String env = provider.apiKeyEnv == null ? "" : provider.apiKeyEnv;
        LinearLayout keyLabel = KiluxFormKit.labelInline(host, "API 密钥", null);
        keyLabel.addView(KiluxFormKit.helpDot(host, "API 密钥",
            "密钥保存在设备上的 ~/.kilux/providers.json，只有本机内核会读。"
                + (env.isEmpty() ? " 留空时使用提供商自己的认证方式。"
                : " 留空时读取环境变量 " + env + "（由 kilux-agent 进程继承）。")));
        editor.addView(keyLabel);

        EditText key = KiluxFormKit.input(host, keyPlaceholder(env));
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        editor.addView(key);

        TextView keyHint = KiluxFormKit.hint(host);
        keyHint.setText(keyHint(provider.keyConfigured, provider.envDetected, env));
        keyHint.setTextColor(KiluxFormKit.color(host,
            provider.keyConfigured || provider.envDetected
                ? R.color.kilux_state_green : R.color.kilux_warn));
        editor.addView(keyHint);

        boolean[] clearKey = {false};
        TextView clear = null;
        if ("stored".equals(provider.keySource)) {
            clear = KiluxFormKit.textButton(host, "清除");
            clear.setTextColor(KiluxFormKit.color(host, R.color.kilux_secondary));
            LinearLayout.LayoutParams clearParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clearParams.topMargin = KiluxFormKit.dp(host, 2);
            editor.addView(clear, clearParams);
        }
        TextView clearControl = clear;
        if (clearControl != null) {
            clearControl.setOnClickListener(view -> {
                clearKey[0] = !clearKey[0];
                if (clearKey[0]) {
                    key.setText("");
                    key.setEnabled(false);
                    clearControl.setText("撤销清除");
                    keyHint.setVisibility(View.VISIBLE);
                    keyHint.setText("保存以清除已保存的 API key，并改用环境认证。");
                    keyHint.setTextColor(KiluxFormKit.color(host, R.color.kilux_warn));
                } else {
                    key.setEnabled(true);
                    clearControl.setText("清除");
                    keyHint.setText(keyHint(provider.keyConfigured, provider.envDetected, env));
                    keyHint.setTextColor(KiluxFormKit.color(host,
                        provider.keyConfigured || provider.envDetected
                            ? R.color.kilux_state_green : R.color.kilux_warn));
                }
            });
        }
        final TextView hintView = keyHint;
        key.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (clearControl != null && clearKey[0]) return;
                if (s.length() == 0) {
                    hintView.setVisibility(View.VISIBLE);
                    hintView.setText(keyHint(provider.keyConfigured, provider.envDetected, env));
                    hintView.setTextColor(KiluxFormKit.color(host,
                        provider.keyConfigured || provider.envDetected
                            ? R.color.kilux_state_green : R.color.kilux_warn));
                } else {
                    hintView.setVisibility(View.GONE);
                }
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        // 自定义设置（折叠）：自定义提供商可改显示名与协议，地址、重试策略、模型目录。
        LinearLayout fields = new LinearLayout(host);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setVisibility(View.GONE);
        final EditText displayName = provider.declared ? KiluxFormKit.input(host, provider.displayName) : null;
        final String[] protocol = {provider.protocol};
        final TextView protocolBox = provider.declared
            ? KiluxFormKit.selectBox(host, KiluxProviderDialog.protocolLabel(protocol[0])) : null;
        if (provider.declared) {
            fields.addView(KiluxFormKit.fieldLabel(host, "显示名称"));
            displayName.setText(provider.displayName);
            fields.addView(displayName);
            fields.addView(KiluxFormKit.fieldLabel(host, "API 协议"));
            fields.addView(KiluxFormKit.selectBoxWithChevron(host, protocolBox));
            protocolBox.setOnClickListener(view -> new AlertDialog.Builder(host)
                .setTitle("API 协议")
                .setItems(KiluxProviderDialog.PROTOCOL_LABELS, (dialog, which) -> {
                    protocol[0] = KiluxProviderDialog.PROTOCOL_VALUES[which];
                    protocolBox.setText(KiluxProviderDialog.protocolLabel(protocol[0]));
                })
                .show());
        }
        LinearLayout disclosure = KiluxFormKit.disclosure(host, "自定义设置");
        disclosure.setOnClickListener(view -> {
            boolean open = fields.getVisibility() != View.VISIBLE;
            fields.setVisibility(open ? View.VISIBLE : View.GONE);
            KiluxFormKit.setDisclosureOpen(disclosure, open);
        });

        fields.addView(KiluxFormKit.fieldLabel(host, "API 地址"));
        EditText baseUrl = KiluxFormKit.input(host, baseUrlPlaceholder(provider));
        if (provider.baseUrlConfigured) baseUrl.setText(provider.baseUrl);
        fields.addView(baseUrl);
        String endpointHint = baseUrlHint(provider);
        if (!endpointHint.isEmpty()) {
            TextView hint = KiluxFormKit.hint(host);
            hint.setText(endpointHint);
            fields.addView(hint);
        }

        KiluxRetryPolicyEditor retryEditor = new KiluxRetryPolicyEditor(host, provider.retryPolicy);
        fields.addView(retryEditor.view());

        List<KiluxClient.ProviderModel> initialModels = new ArrayList<>(provider.models);
        KiluxModelCatalogEditor catalog = new KiluxModelCatalogEditor(host, client, initialModels,
            provider.defaultModels, provider.modelsCustomized, !provider.declared,
            new KiluxModelCatalogEditor.Source() {
                @Override
                public String providerId() {
                    return provider.id;
                }

                @Override
                public String protocol() {
                    return provider.protocol;
                }

                @Override
                public String baseUrl() {
                    String value = baseUrl.getText().toString().trim();
                    return value.isEmpty() ? provider.defaultBaseUrl : value;
                }

                @Override
                public String apiKey() {
                    return key.getText().toString().trim();
                }
            });
        LinearLayout.LayoutParams catalogParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        catalogParams.topMargin = KiluxFormKit.dp(host, 4);
        fields.addView(catalog.view(), catalogParams);

        editor.addView(disclosure);
        editor.addView(fields);

        // 底部：取消 / 保存。
        LinearLayout actions = new LinearLayout(host);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);
        LinearLayout.LayoutParams actionsParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionsParams.topMargin = KiluxFormKit.dp(host, 14);
        editor.addView(actions, actionsParams);

        TextView cancel = KiluxFormKit.outlineButton(host, "取消");
        LinearLayout.LayoutParams cancelParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, KiluxFormKit.dp(host, 34));
        actions.addView(cancel, cancelParams);
        cancel.setOnClickListener(view -> {
            openEditorId = null;
            render();
        });

        TextView save = KiluxFormKit.primaryButton(host, "保存");
        LinearLayout.LayoutParams saveParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, KiluxFormKit.dp(host, 34));
        saveParams.leftMargin = KiluxFormKit.dp(host, 8);
        actions.addView(save, saveParams);
        save.setOnClickListener(view -> {
            String base = baseUrl.getText().toString().trim();
            if (!base.isEmpty() && !(base.startsWith("http://") || base.startsWith("https://"))) {
                toast("请输入有效的 HTTP 或 HTTPS 地址。");
                return;
            }
            String validation = catalog.validationError();
            if (validation != null) {
                toast(validation);
                return;
            }
            String retryError = retryEditor.validationError();
            if (retryError != null) {
                toast(retryError);
                return;
            }
            JSONObject patch = new JSONObject();
            try {
                String keyText = key.getText().toString().trim();
                if (!keyText.isEmpty()) {
                    patch.put("apiKey", keyText);
                } else if (clearKey[0]) {
                    patch.put("clearApiKey", true);
                }
                patch.put("baseUrl", base);
                if (!provider.declared && !catalog.isCustomized()) {
                    patch.put("resetModels", true);
                }
                if (displayName != null) {
                    String name = displayName.getText().toString().trim();
                    if (!name.isEmpty() && !name.equals(provider.displayName)) {
                        patch.put("displayName", name);
                    }
                    if (!protocol[0].equals(provider.protocol)) {
                        patch.put("protocol", protocol[0]);
                    }
                }
                if (provider.declared || catalog.isCustomized()) {
                    JSONArray models = new JSONArray();
                    for (KiluxModelCatalogEditor.Draft draft : catalog.models()) {
                        models.put(KiluxModelCatalogEditor.toJson(draft));
                    }
                    patch.put("models", models);
                }
                retryEditor.write(patch);
            } catch (org.json.JSONException error) {
                toast("保存失败：" + error.getMessage());
                return;
            }
            save.setEnabled(false);
            client.updateProvider(provider.id, patch, new KiluxClient.Callback<KiluxClient.ProviderInfo>() {
                @Override
                public void onResult(KiluxClient.ProviderInfo value) {
                    toast("已保存 " + value.displayName + "。");
                    openEditorId = null;
                    refresh();
                }

                @Override
                public void onError(String message) {
                    save.setEnabled(true);
                    toast("保存失败：" + message);
                }
            });
        });

        return editor;
    }

    private void confirmRemove(KiluxClient.ProviderInfo provider) {
        new AlertDialog.Builder(host)
            .setTitle("删除 " + provider.displayName + "？")
            .setMessage("删除 " + provider.displayName + " 会移除其配置和存储的 API 密钥。")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除", (dialog, which) ->
                client.deleteProvider(provider.id, new KiluxClient.Callback<Void>() {
                    @Override
                    public void onResult(Void value) {
                        if (provider.id.equals(openEditorId)) openEditorId = null;
                        toast("已删除 " + provider.displayName + "。");
                        refresh();
                    }

                    @Override
                    public void onError(String message) {
                        toast("删除失败：" + message);
                    }
                }))
            .show();
    }

    // ── 文案（照 DSH 的 locales） ──────────────────────────────────────────

    static String keyPlaceholder(String env) {
        return env == null || env.isEmpty()
            ? "输入 API 密钥"
            : "留空使用环境认证（" + env + "）";
    }

    static String keyHint(boolean configured, boolean envDetected, String env) {
        if (configured) return "使用已保存的 API key。";
        if (env != null && !env.isEmpty() && envDetected) {
            return "已检测到环境变量（" + env + "）";
        }
        if (env != null && !env.isEmpty()) {
            return "未检测到环境变量。请填写 API 密钥，或设置环境变量 " + env + "。";
        }
        return "未检测到环境变量。请填写 API 密钥。";
    }

    static String baseUrlHint(KiluxClient.ProviderInfo provider) {
        if ("deepseek".equals(provider.id)) {
            return "请填写兼容 Anthropic Messages 协议的 API 地址。";
        }
        if ((provider.defaultBaseUrl == null || provider.defaultBaseUrl.isEmpty())
            && !provider.baseUrlEnv.isEmpty()) {
            return "提供方地址配置：" + String.join(", ", provider.baseUrlEnv);
        }
        if (provider.defaultBaseUrl == null || provider.defaultBaseUrl.isEmpty()) {
            return "没有默认地址";
        }
        return "";
    }

    static String baseUrlPlaceholder(KiluxClient.ProviderInfo provider) {
        if ("deepseek".equals(provider.id)) {
            return "https://api.deepseek.com/anthropic（默认使用环境 DEEPSEEK_BASE_URL）";
        }
        if (provider.defaultBaseUrl != null && !provider.defaultBaseUrl.isEmpty()) {
            return provider.defaultBaseUrl;
        }
        if (!provider.baseUrlEnv.isEmpty()) return "由提供方配置地址";
        return "没有默认地址";
    }

    static String retryLabel(String mode) {
        return "always".equals(mode) ? "所有错误" : "默认（仅临时错误）";
    }

    private void toast(String message) {
        android.widget.Toast.makeText(host, message, android.widget.Toast.LENGTH_SHORT).show();
    }
}
