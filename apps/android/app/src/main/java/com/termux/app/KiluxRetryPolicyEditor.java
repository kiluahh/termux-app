package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.termux.R;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 重试策略编辑区，照 DSH 的 RetryPolicyEditor：
 * 三档模式（默认 / 仅临时错误 / 所有错误）；选用具体模式后展开最大重试次数、
 * 错误码与退避字段；「默认」表示继承提供商的默认策略。
 */
final class KiluxRetryPolicyEditor {

    private static final String[] CODE_VALUES = {
        "empty-response", "rate-limit", "server", "timeout",
        "transport", "stream-closed", "malformed-response", "quota",
    };
    private static final String[] CODE_LABELS = {
        "空响应", "请求限流", "服务器错误", "超时",
        "网络错误", "流提前结束", "响应格式错误", "配额已用尽",
    };

    private final Activity host;
    private final LinearLayout root;
    private final TextView select;
    private final LinearLayout body;
    private final Map<String, CheckBox> codeBoxes = new LinkedHashMap<>();
    private String mode;
    private EditText maxRetries;
    private EditText initialDelay;
    private EditText maxDelay;
    private EditText jitter;

    KiluxRetryPolicyEditor(Activity host, KiluxClient.RetryPolicyInfo policy) {
        this.host = host;
        Context context = host;
        mode = policy.customized ? policy.mode : "";

        root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(KiluxFormKit.fieldLabel(context, "重试策略"));
        select = KiluxFormKit.selectBox(context, labelOf(mode));
        root.addView(KiluxFormKit.selectBoxWithChevron(context, select),
            new LinearLayout.LayoutParams(KiluxFormKit.dp(context, 280), KiluxFormKit.dp(context, 44)));
        select.setOnClickListener(view -> new AlertDialog.Builder(host)
            .setTitle("重试策略")
            .setItems(new String[]{"默认（仅临时错误）", "仅临时错误", "所有错误"}, (dialog, which) -> {
                mode = which == 0 ? "" : which == 1 ? "normal" : "always";
                select.setText(labelOf(mode));
                render(policy);
            })
            .show());

        body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyParams.topMargin = KiluxFormKit.dp(context, 10);
        root.addView(body, bodyParams);
        render(policy);
    }

    View view() {
        return root;
    }

    private void render(KiluxClient.RetryPolicyInfo policy) {
        body.removeAllViews();
        if (mode.isEmpty()) return;
        Context context = host;

        if ("normal".equals(mode)) {
            body.addView(fieldLabel("最大重试次数"));
            maxRetries = numberInput(String.valueOf(
                policy.customized ? policy.maxRetries : 5), false);
            body.addView(maxRetries);

            body.addView(fieldLabel("错误码"));
            LinearLayout codes = new LinearLayout(context);
            codes.setOrientation(LinearLayout.VERTICAL);
            body.addView(codes);
            codeBoxes.clear();
            List<String> selected = policy.retryableCodes.isEmpty()
                ? List.of("empty-response", "rate-limit", "server", "timeout", "transport")
                : policy.retryableCodes;
            LinearLayout line = null;
            for (int index = 0; index < CODE_VALUES.length; index += 1) {
                if (index % 2 == 0) {
                    line = new LinearLayout(context);
                    line.setOrientation(LinearLayout.HORIZONTAL);
                    LinearLayout.LayoutParams lineParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    lineParams.topMargin = KiluxFormKit.dp(context, 4);
                    codes.addView(line, lineParams);
                }
                CheckBox box = checkbox(CODE_LABELS[index], selected.contains(CODE_VALUES[index]));
                codeBoxes.put(CODE_VALUES[index], box);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    0, KiluxFormKit.dp(context, 30), 1f);
                if (line != null) line.addView(box, params);
            }
        } else {
            TextView hint = KiluxFormKit.hint(context);
            hint.setText("失败的请求会持续重试，直到成功或本轮被停止。");
            hint.setVisibility(View.VISIBLE);
            body.addView(hint);
        }

        LinearLayout backoffFields = new LinearLayout(context);
        backoffFields.setOrientation(LinearLayout.VERTICAL);
        backoffFields.setVisibility(View.GONE);
        LinearLayout disclosure = KiluxFormKit.disclosure(context, "退避");
        disclosure.setOnClickListener(view -> {
            boolean open = backoffFields.getVisibility() != View.VISIBLE;
            backoffFields.setVisibility(open ? View.VISIBLE : View.GONE);
            KiluxFormKit.setDisclosureOpen(disclosure, open);
        });
        body.addView(disclosure);

        LinearLayout delays = new LinearLayout(context);
        delays.setOrientation(LinearLayout.HORIZONTAL);
        backoffFields.addView(delays);

        LinearLayout first = column("初始延迟 (ms)", String.valueOf(policy.initialDelayMs), false);
        initialDelay = (EditText) first.getTag();
        delays.addView(first, new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout second = column("最大延迟 (ms)", String.valueOf(policy.maxDelayMs), false);
        maxDelay = (EditText) second.getTag();
        LinearLayout.LayoutParams secondParams = new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        secondParams.leftMargin = KiluxFormKit.dp(context, 8);
        delays.addView(second, secondParams);

        backoffFields.addView(fieldLabel("抖动比例"));
        jitter = numberInput(String.valueOf(policy.jitterRatio), true);
        backoffFields.addView(jitter);
        body.addView(backoffFields);
    }

    private TextView fieldLabel(String text) {
        return KiluxFormKit.fieldLabel(host, text);
    }

    private EditText numberInput(String value, boolean decimal) {
        EditText input = KiluxFormKit.input(host, "");
        input.setText(value);
        input.setInputType(InputType.TYPE_CLASS_NUMBER
            | (decimal ? InputType.TYPE_NUMBER_FLAG_DECIMAL : 0));
        return input;
    }

    private LinearLayout column(String label, String value, boolean decimal) {
        LinearLayout column = new LinearLayout(host);
        column.setOrientation(LinearLayout.VERTICAL);
        column.addView(KiluxFormKit.text(host, label, 12,
            KiluxFormKit.color(host, R.color.kilux_secondary), false));
        EditText input = numberInput(value, decimal);
        column.addView(input);
        column.setTag(input);
        return column;
    }

    private CheckBox checkbox(String label, boolean checked) {
        CheckBox box = new CheckBox(host);
        box.setText(label);
        box.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        box.setTextColor(KiluxFormKit.color(host, R.color.kilux_text));
        box.setChecked(checked);
        box.setButtonTintList(android.content.res.ColorStateList.valueOf(
            KiluxFormKit.color(host, R.color.kilux_text)));
        box.setPadding(0, 0, 0, 0);
        box.setMinWidth(0);
        box.setMinimumWidth(0);
        box.setMinHeight(0);
        box.setMinimumHeight(0);
        return box;
    }

    /** 校验并返回第一条错误；通过时返回 null。 */
    String validationError() {
        if (mode.isEmpty()) return null;
        if ("normal".equals(mode)) {
            long retries = parseLong(maxRetries);
            if (retries < 0) return "最大重试次数必须是整数。";
            List<String> codes = selectedCodes();
            if (codes.isEmpty()) return "错误码至少要保留一个。";
        }
        long initial = parseLong(initialDelay);
        long max = parseLong(maxDelay);
        double ratio = parseRatio(jitter);
        if (initial <= 0 || max <= 0) return "延迟必须是大于 0 的数字。";
        if (initial > max) return "初始延迟不能大于最大延迟。";
        if (ratio < 0 || ratio > 1) return "抖动比例必须在 0 到 1 之间。";
        return null;
    }

    private long parseLong(EditText input) {
        if (input == null) return 0;
        try {
            return Long.parseLong(input.getText().toString().trim());
        } catch (NumberFormatException error) {
            return -1;
        }
    }

    private double parseRatio(EditText input) {
        if (input == null) return 0;
        try {
            return Double.parseDouble(input.getText().toString().trim());
        } catch (NumberFormatException error) {
            return -1;
        }
    }

    private List<String> selectedCodes() {
        List<String> codes = new ArrayList<>();
        for (Map.Entry<String, CheckBox> entry : codeBoxes.entrySet()) {
            if (entry.getValue().isChecked()) codes.add(entry.getKey());
        }
        return codes;
    }

    /** 写到 PATCH 请求体：默认模式删掉用户层策略，其余模式写入完整策略。 */
    void write(JSONObject patch) throws JSONException {
        if (mode.isEmpty()) {
            patch.put("resetRetryPolicy", true);
            return;
        }
        JSONObject retry = new JSONObject();
        retry.put("mode", mode);
        if ("normal".equals(mode)) {
            retry.put("maxRetries", Math.max(0, parseLong(maxRetries)));
            JSONArray codes = new JSONArray();
            for (String code : selectedCodes()) codes.put(code);
            retry.put("retryableCodes", codes);
        }
        JSONObject backoff = new JSONObject();
        backoff.put("initialDelayMs", Math.max(1, parseLong(initialDelay)));
        backoff.put("maxDelayMs", Math.max(1, parseLong(maxDelay)));
        backoff.put("jitterRatio", Math.max(0, Math.min(1, parseRatio(jitter))));
        retry.put("backoff", backoff);
        patch.put("retryPolicy", retry);
    }

    private static String labelOf(String mode) {
        if ("normal".equals(mode)) return "仅临时错误";
        if ("always".equals(mode)) return "所有错误";
        return "默认（仅临时错误）";
    }
}
