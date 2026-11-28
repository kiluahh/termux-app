package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.termux.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 「添加模型提供商」弹层，照 DSH 的 ModelsSection 添加卡片：
 * 两个 tab（第三方模型提供商 / 自定义模型 API）、提供商选择、API 密钥、
 * 折叠的自定义设置、模型目录和底部取消/保存。
 */
final class KiluxProviderDialog {

    private static final Pattern ROUTE = Pattern.compile("^[a-z][a-z0-9-]{0,63}$");

    private final Activity host;
    private final KiluxClient client;
    private final KiluxClient.ProvidersSnapshot snapshot;
    private final Runnable onSaved;

    private Dialog dialog;
    private LinearLayout content;
    private LinearLayout catalogPanel;
    private LinearLayout customPanel;
    private TextView thirdTab;
    private TextView customTab;
    private TextView submit;
    private boolean thirdActive = true;

    private KiluxClient.CatalogProviderInfo selectedCatalog;
    private KiluxRetryPolicyEditor catalogRetryEditor;
    private KiluxModelCatalogEditor catalogModels;

    private EditText customId;
    private EditText customName;
    private EditText customBase;
    private EditText customKey;
    private TextView customKeyHint;
    private String customProtocol = "openai-completions";
    private KiluxRetryPolicyEditor customRetryEditor;
    private KiluxModelCatalogEditor customModels;

    KiluxProviderDialog(Activity host, KiluxClient client, KiluxClient.ProvidersSnapshot snapshot,
                        Runnable onSaved) {
        this.host = host;
        this.client = client;
        this.snapshot = snapshot;
        this.onSaved = onSaved;
        if (!snapshot.catalog.isEmpty()) selectedCatalog = snapshot.catalog.get(0);
    }

    void show() {
        dialog = new Dialog(host);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(true);

        LinearLayout card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        android.graphics.drawable.GradientDrawable background = new android.graphics.drawable.GradientDrawable();
        background.setColor(KiluxFormKit.color(host, R.color.kilux_bg_layer_1));
        background.setCornerRadius(KiluxFormKit.dp(host, 16));
        background.setStroke(Math.max(1, KiluxFormKit.dp(host, 0.5f)),
            KiluxFormKit.color(host, R.color.kilux_border_l3));
        card.setBackground(background);
        card.setPadding(KiluxFormKit.dp(host, 16), KiluxFormKit.dp(host, 16),
            KiluxFormKit.dp(host, 16), KiluxFormKit.dp(host, 16));

        LinearLayout tabs = new LinearLayout(host);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setBackground(KiluxFormKit.roundRect(host,
            KiluxFormKit.color(host, R.color.kilux_module), 9, 0));
        tabs.setPadding(KiluxFormKit.dp(host, 3), KiluxFormKit.dp(host, 3),
            KiluxFormKit.dp(host, 3), KiluxFormKit.dp(host, 3));
        card.addView(tabs, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        thirdTab = dialogTab("第三方模型提供商");
        customTab = dialogTab("自定义模型 API");
        tabs.addView(thirdTab, new LinearLayout.LayoutParams(0, KiluxFormKit.dp(host, 32), 1f));
        tabs.addView(customTab, new LinearLayout.LayoutParams(0, KiluxFormKit.dp(host, 32), 1f));

        content = new LinearLayout(host);
        content.setOrientation(LinearLayout.VERTICAL);
        MaxHeightScrollView scroll = new MaxHeightScrollView(host);
        scroll.setMaxHeight(Math.round(host.getResources().getDisplayMetrics().heightPixels * 0.58f));
        scroll.setFillViewport(true);
        scroll.addView(content);
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scrollParams.topMargin = KiluxFormKit.dp(host, 6);
        card.addView(scroll, scrollParams);

        LinearLayout actions = new LinearLayout(host);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);
        LinearLayout.LayoutParams actionsParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionsParams.topMargin = KiluxFormKit.dp(host, 14);
        card.addView(actions, actionsParams);

        TextView cancel = KiluxFormKit.outlineButton(host, "取消");
        actions.addView(cancel, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, KiluxFormKit.dp(host, 34)));
        cancel.setOnClickListener(view -> dialog.dismiss());

        submit = KiluxFormKit.primaryButton(host, "保存");
        LinearLayout.LayoutParams submitParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, KiluxFormKit.dp(host, 34));
        submitParams.leftMargin = KiluxFormKit.dp(host, 8);
        actions.addView(submit, submitParams);
        submit.setOnClickListener(view -> {
            if (thirdActive) submitCatalog();
            else submitCustom();
        });

        catalogPanel = buildCatalogPanel();
        customPanel = buildCustomPanel();
        content.addView(catalogPanel);
        content.addView(customPanel);

        thirdTab.setOnClickListener(view -> {
            thirdActive = true;
            applyTabs();
        });
        customTab.setOnClickListener(view -> {
            thirdActive = false;
            applyTabs();
        });
        applyTabs();

        dialog.setContentView(card);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
        if (window != null) {
            window.setLayout(host.getResources().getDisplayMetrics().widthPixels
                - KiluxFormKit.dp(host, 24), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private void applyTabs() {
        thirdTab.setBackground(thirdActive ? selectedTabBackground() : null);
        customTab.setBackground(thirdActive ? null : selectedTabBackground());
        catalogPanel.setVisibility(thirdActive ? View.VISIBLE : View.GONE);
        customPanel.setVisibility(thirdActive ? View.GONE : View.VISIBLE);
        submit.setText(thirdActive ? "保存" : "创建提供商");
        if (!thirdActive) updateCustomSubmit();
    }

    private android.graphics.drawable.GradientDrawable selectedTabBackground() {
        return KiluxFormKit.roundRect(host, KiluxFormKit.color(host, R.color.kilux_page),
            7, KiluxFormKit.color(host, R.color.kilux_border_l3));
    }

    private TextView dialogTab(String label) {
        TextView tab = KiluxFormKit.text(host, label, 13, KiluxFormKit.color(host, R.color.kilux_text), true);
        tab.setGravity(Gravity.CENTER);
        tab.setClickable(true);
        tab.setFocusable(true);
        return tab;
    }

    // ── 第三方模型提供商 ──────────────────────────────────────────────────

    private LinearLayout buildCatalogPanel() {
        LinearLayout panel = new LinearLayout(host);
        panel.setOrientation(LinearLayout.VERTICAL);
        TextView intro = KiluxFormKit.text(host,
            "从内置目录中选择 OpenAI、Anthropic、Kimi 等提供商，填入其 API 密钥即可使用。",
            13, KiluxFormKit.color(host, R.color.kilux_tertiary), false);
        intro.setLineSpacing(KiluxFormKit.dp(host, 3), 1f);
        LinearLayout.LayoutParams introParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        introParams.topMargin = KiluxFormKit.dp(host, 8);
        introParams.bottomMargin = KiluxFormKit.dp(host, 4);
        panel.addView(intro, introParams);

        if (snapshot.catalog.isEmpty()) {
            panel.addView(KiluxFormKit.dashedEmpty(host, "目录中的提供商都已添加。"));
            return panel;
        }

        panel.addView(KiluxFormKit.fieldLabel(host, "提供商"));
        TextView providerBox = KiluxFormKit.selectBox(host,
            selectedCatalog == null ? "选择提供商" : selectedCatalog.displayName);
        panel.addView(KiluxFormKit.selectBoxWithChevron(host, providerBox));
        providerBox.setOnClickListener(view -> {
            String[] labels = new String[snapshot.catalog.size()];
            for (int index = 0; index < snapshot.catalog.size(); index += 1) {
                labels[index] = snapshot.catalog.get(index).displayName;
            }
            new AlertDialog.Builder(host)
                .setTitle("提供商")
                .setItems(labels, (dialog, which) -> {
                    selectedCatalog = snapshot.catalog.get(which);
                    rebuildCatalogPanel();
                })
                .show();
        });

        KiluxClient.CatalogProviderInfo entry = selectedCatalog;
        if (entry == null) return panel;

        String env = entry.apiKeyEnv == null ? "" : entry.apiKeyEnv;
        LinearLayout keyLabel = KiluxFormKit.labelInline(host, "API 密钥", null);
        keyLabel.addView(KiluxFormKit.helpDot(host, "API 密钥",
            "密钥保存在设备上的 ~/.kilux/providers.json，只有本机内核会读。"
                + (env.isEmpty() ? "" : " 留空时读取环境变量 " + env + "（由 kilux-agent 进程继承）。")));
        panel.addView(keyLabel);
        EditText key = KiluxFormKit.input(host, KiluxModelsPanel.keyPlaceholder(env));
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        panel.addView(key);
        TextView keyHint = KiluxFormKit.hint(host);
        keyHint.setText(KiluxModelsPanel.keyHint(false, false, env));
        keyHint.setTextColor(KiluxFormKit.color(host,
            env.isEmpty() ? R.color.kilux_tertiary : R.color.kilux_warn));
        panel.addView(keyHint);

        LinearLayout fields = new LinearLayout(host);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setVisibility(View.GONE);
        LinearLayout disclosure = KiluxFormKit.disclosure(host, "自定义设置");
        disclosure.setOnClickListener(view -> {
            boolean open = fields.getVisibility() != View.VISIBLE;
            fields.setVisibility(open ? View.VISIBLE : View.GONE);
            KiluxFormKit.setDisclosureOpen(disclosure, open);
        });

        fields.addView(KiluxFormKit.fieldLabel(host, "API 地址"));
        String placeholder = entry.defaultBaseUrl == null || entry.defaultBaseUrl.isEmpty()
            ? (entry.baseUrlEnv.isEmpty() ? "没有默认地址" : "由提供方配置地址")
            : entry.defaultBaseUrl;
        EditText baseUrl = KiluxFormKit.input(host, placeholder);
        fields.addView(baseUrl);
        if ("deepseek".equals(entry.id) || entry.baseUrlEnv.isEmpty() == false) {
            TextView endpoint = KiluxFormKit.hint(host);
            endpoint.setText("deepseek".equals(entry.id)
                ? "请填写兼容 Anthropic Messages 协议的 API 地址。"
                : "提供方地址配置：" + String.join(", ", entry.baseUrlEnv));
            fields.addView(endpoint);
        }

        catalogRetryEditor = new KiluxRetryPolicyEditor(host, new KiluxClient.RetryPolicyInfo());
        fields.addView(catalogRetryEditor.view());

        catalogModels = new KiluxModelCatalogEditor(host, client, new ArrayList<>(), new ArrayList<>(),
            false, true, new KiluxModelCatalogEditor.Source() {
                @Override
                public String providerId() {
                    return selectedCatalog == null ? "" : selectedCatalog.id;
                }

                @Override
                public String protocol() {
                    return selectedCatalog == null ? "" : selectedCatalog.protocol;
                }

                @Override
                public String baseUrl() {
                    String value = baseUrl.getText().toString().trim();
                    if (!value.isEmpty()) return value;
                    return selectedCatalog == null ? "" : selectedCatalog.defaultBaseUrl;
                }

                @Override
                public String apiKey() {
                    return key.getText().toString().trim();
                }
            });
        LinearLayout.LayoutParams catalogParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        catalogParams.topMargin = KiluxFormKit.dp(host, 4);
        fields.addView(catalogModels.view(), catalogParams);

        panel.addView(disclosure);
        panel.addView(fields);
        panel.setTag(new Object[]{key, baseUrl});
        return panel;
    }

    private void rebuildCatalogPanel() {
        int index = content.indexOfChild(catalogPanel);
        content.removeView(catalogPanel);
        catalogPanel = buildCatalogPanel();
        content.addView(catalogPanel, index);
        applyTabs();
    }

    private void submitCatalog() {
        if (selectedCatalog == null) {
            toast("请选择提供商。");
            return;
        }
        Object[] fields = (Object[]) catalogPanel.getTag();
        if (fields == null) {
            toast("无法读取表单。");
            return;
        }
        EditText key = (EditText) fields[0];
        EditText baseUrl = (EditText) fields[1];
        String base = baseUrl.getText().toString().trim();
        if (!base.isEmpty() && !(base.startsWith("http://") || base.startsWith("https://"))) {
            toast("请输入有效的 HTTP 或 HTTPS 地址。");
            return;
        }
        String validation = catalogModels == null ? null : catalogModels.validationError();
        if (validation != null) {
            toast(validation);
            return;
        }
        String retryError = catalogRetryEditor == null ? null : catalogRetryEditor.validationError();
        if (retryError != null) {
            toast(retryError);
            return;
        }
        JSONObject body = new JSONObject();
        try {
            body.put("id", selectedCatalog.id);
            String apiKey = key.getText().toString().trim();
            if (!apiKey.isEmpty()) body.put("apiKey", apiKey);
            if (!base.isEmpty()) body.put("baseUrl", base);
            if (catalogRetryEditor != null) catalogRetryEditor.write(body);
            List<KiluxModelCatalogEditor.Draft> models = catalogModels == null
                ? new ArrayList<>() : catalogModels.models();
            if (!models.isEmpty()) {
                JSONArray array = new JSONArray();
                for (KiluxModelCatalogEditor.Draft draft : models) {
                    array.put(KiluxModelCatalogEditor.toJson(draft));
                }
                body.put("models", array);
            }
        } catch (org.json.JSONException error) {
            toast("保存失败：" + error.getMessage());
            return;
        }
        submit.setEnabled(false);
        client.createProvider(body, new KiluxClient.Callback<KiluxClient.ProviderInfo>() {
            @Override
            public void onResult(KiluxClient.ProviderInfo value) {
                toast("已保存 " + value.displayName + "。");
                dialog.dismiss();
                onSaved.run();
            }

            @Override
            public void onError(String message) {
                submit.setEnabled(true);
                toast("保存失败：" + message);
            }
        });
    }

    // ── 自定义模型 API ────────────────────────────────────────────────────

    private LinearLayout buildCustomPanel() {
        LinearLayout panel = new LinearLayout(host);
        panel.setOrientation(LinearLayout.VERTICAL);
        TextView intro = KiluxFormKit.text(host,
            "连接中转站、自部署服务或其他兼容 OpenAI / Anthropic / Gemini 协议的接口，需填写 API 地址、协议和模型。",
            13, KiluxFormKit.color(host, R.color.kilux_tertiary), false);
        intro.setLineSpacing(KiluxFormKit.dp(host, 3), 1f);
        LinearLayout.LayoutParams introParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        introParams.topMargin = KiluxFormKit.dp(host, 8);
        introParams.bottomMargin = KiluxFormKit.dp(host, 4);
        panel.addView(intro, introParams);

        panel.addView(KiluxFormKit.fieldLabel(host, "Provider ID"));
        customId = KiluxFormKit.input(host, "acme-gateway");
        panel.addView(customId);
        TextView routeHint = KiluxFormKit.hint(host);
        routeHint.setText("以小写字母开头的标识，在请求中唯一标识该提供商，并用于派生凭据名。");
        panel.addView(routeHint);

        panel.addView(KiluxFormKit.fieldLabel(host, "显示名称"));
        customName = KiluxFormKit.input(host, "显示名称");
        panel.addView(customName);

        panel.addView(KiluxFormKit.fieldLabel(host, "API 地址"));
        customBase = KiluxFormKit.input(host, "https://gateway.example/v1");
        panel.addView(customBase);

        panel.addView(KiluxFormKit.fieldLabel(host, "API 协议"));
        TextView protocol = KiluxFormKit.selectBox(host, protocolLabel(customProtocol));
        panel.addView(KiluxFormKit.selectBoxWithChevron(host, protocol));
        protocol.setOnClickListener(view -> new AlertDialog.Builder(host)
            .setTitle("API 协议")
            .setItems(PROTOCOL_LABELS, (dialog, which) -> {
                customProtocol = PROTOCOL_VALUES[which];
                protocol.setText(protocolLabel(customProtocol));
            })
            .show());

        LinearLayout keyLabel = KiluxFormKit.labelInline(host, "API 密钥", null);
        keyLabel.addView(KiluxFormKit.helpDot(host, "API 密钥",
            "密钥保存在设备上的 ~/.kilux/providers.json，只有本机内核会读。"
                + " 留空时读取派生的环境变量。"));
        panel.addView(keyLabel);
        customKey = KiluxFormKit.input(host, "输入 API 密钥");
        customKey.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        panel.addView(customKey);
        customKeyHint = KiluxFormKit.hint(host);
        customKeyHint.setText("若该提供商以其他方式鉴权，可以留空。");
        panel.addView(customKeyHint);

        customRetryEditor = new KiluxRetryPolicyEditor(host, new KiluxClient.RetryPolicyInfo());
        panel.addView(customRetryEditor.view());

        customModels = new KiluxModelCatalogEditor(host, client, new ArrayList<>(), new ArrayList<>(),
            false, false, new KiluxModelCatalogEditor.Source() {
                @Override
                public String providerId() {
                    return customId.getText().toString().trim();
                }

                @Override
                public String protocol() {
                    return customProtocol;
                }

                @Override
                public String baseUrl() {
                    return customBase.getText().toString().trim();
                }

                @Override
                public String apiKey() {
                    return customKey.getText().toString().trim();
                }
            });
        LinearLayout.LayoutParams catalogParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        catalogParams.topMargin = KiluxFormKit.dp(host, 4);
        panel.addView(customModels.view(), catalogParams);
        customModels.setOnChange(this::updateCustomSubmit);

        TextWatcher watcher = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (!thirdActive) updateCustomSubmit();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        };
        customId.addTextChangedListener(watcher);
        customBase.addTextChangedListener(watcher);
        return panel;
    }

    private void updateCustomSubmit() {
        if (submit == null) return;
        boolean valid = customValid();
        submit.setEnabled(valid);
        submit.setAlpha(valid ? 1f : 0.45f);
    }

    private boolean customValid() {
        if (customId == null || customBase == null) return false;
        String id = customId.getText().toString().trim();
        String base = customBase.getText().toString().trim();
        if (!ROUTE.matcher(id).matches()) return false;
        if (!(base.startsWith("http://") || base.startsWith("https://"))) return false;
        return customModels != null && !customModels.models().isEmpty()
            && customModels.validationError() == null
            && (customRetryEditor == null || customRetryEditor.validationError() == null);
    }

    private void submitCustom() {
        String id = customId.getText().toString().trim();
        String name = customName.getText().toString().trim();
        String base = customBase.getText().toString().trim();
        if (!ROUTE.matcher(id).matches()) {
            toast("Provider ID 需以小写字母开头，之后可用小写字母、数字和短横线。");
            return;
        }
        if (!(base.startsWith("http://") || base.startsWith("https://"))) {
            toast("请输入有效的 HTTP 或 HTTPS 地址。");
            return;
        }
        String validation = customModels.validationError();
        if (validation != null) {
            toast(validation);
            return;
        }
        String retryError = customRetryEditor.validationError();
        if (retryError != null) {
            toast(retryError);
            return;
        }
        List<KiluxModelCatalogEditor.Draft> models = customModels.models();
        if (models.isEmpty()) {
            toast("自定义提供商至少需要一个模型。");
            return;
        }
        JSONObject body = new JSONObject();
        try {
            body.put("id", id);
            body.put("declared", true);
            body.put("displayName", name.isEmpty() ? id : name);
            body.put("protocol", customProtocol);
            body.put("baseUrl", base);
            String apiKey = customKey.getText().toString().trim();
            if (!apiKey.isEmpty()) body.put("apiKey", apiKey);
            customRetryEditor.write(body);
            JSONArray array = new JSONArray();
            for (KiluxModelCatalogEditor.Draft draft : models) {
                array.put(KiluxModelCatalogEditor.toJson(draft));
            }
            body.put("models", array);
        } catch (org.json.JSONException error) {
            toast("创建失败：" + error.getMessage());
            return;
        }
        submit.setEnabled(false);
        client.createProvider(body, new KiluxClient.Callback<KiluxClient.ProviderInfo>() {
            @Override
            public void onResult(KiluxClient.ProviderInfo value) {
                toast("已创建 " + value.displayName + "。");
                dialog.dismiss();
                onSaved.run();
            }

            @Override
            public void onError(String message) {
                updateCustomSubmit();
                toast("创建失败：" + message);
            }
        });
    }

    static final String[] PROTOCOL_VALUES = {
        "openai-completions", "openai-responses", "anthropic-messages", "google-generative-ai",
    };
    static final String[] PROTOCOL_LABELS = {
        "OpenAI Chat Completions", "OpenAI Responses", "Anthropic Messages", "Gemini API",
    };

    static String protocolLabel(String protocol) {
        for (int index = 0; index < PROTOCOL_VALUES.length; index += 1) {
            if (PROTOCOL_VALUES[index].equals(protocol)) return PROTOCOL_LABELS[index];
        }
        return protocol;
    }

    private void toast(String message) {
        android.widget.Toast.makeText(host, message, android.widget.Toast.LENGTH_SHORT).show();
    }

    /** 弹层会超过屏幕时只滚动内容区，底部按钮始终可见。 */
    static final class MaxHeightScrollView extends ScrollView {
        private int maxHeight;

        MaxHeightScrollView(Context context) {
            super(context);
        }

        void setMaxHeight(int maxHeight) {
            this.maxHeight = maxHeight;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int height = heightMeasureSpec;
            if (maxHeight > 0) {
                int size = MeasureSpec.getSize(heightMeasureSpec);
                int bounded = MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED
                    ? maxHeight : Math.min(size, maxHeight);
                height = MeasureSpec.makeMeasureSpec(bounded, MeasureSpec.AT_MOST);
            }
            super.onMeasure(widthMeasureSpec, height);
        }
    }
}
