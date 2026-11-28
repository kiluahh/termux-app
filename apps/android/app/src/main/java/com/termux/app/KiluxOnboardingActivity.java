package com.termux.app;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.method.PasswordTransformationMethod;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.termux.R;
import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Kilux 首次启动的新手引导：欢迎、核心权限、高级能力、DeepSeek 密钥。
 *
 * <p>权限只列普通 App 真能授予的部分；特殊权限跳系统设置，系统签名权限只做说明。
 * 引导完成标记写入 {@link KiluxOnboardingStore}，密钥在主界面内核就绪后应用。
 */
public final class KiluxOnboardingActivity extends AppCompatActivity {

    static final String EXTRA_FIRST_RUN = "first_run";

    private static final int REQUEST_RUNTIME = 9301;
    private static final int STEP_COUNT = 4;

    private LinearLayout content;
    private LinearLayout dots;
    private ScrollView scroll;
    private TextView stepLabel;
    private TextView primary;
    private TextView skip;
    private EditText keyInput;

    private int step;
    private int lastScrollY;
    private boolean firstRun;
    private boolean finishing;
    private String pendingPermissionItem;
    private final Set<String> asked = new HashSet<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        KiluxTheme.apply(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_kilux_onboarding);
        tintSystemBars();
        firstRun = getIntent().getBooleanExtra(EXTRA_FIRST_RUN, false);

        content = findViewById(R.id.kilux_onboarding_content);
        dots = findViewById(R.id.kilux_onboarding_dots);
        scroll = findViewById(R.id.kilux_onboarding_scroll);
        stepLabel = findViewById(R.id.kilux_onboarding_step);
        primary = findViewById(R.id.kilux_onboarding_primary);
        skip = findViewById(R.id.kilux_onboarding_skip);

        findViewById(R.id.kilux_onboarding_back).setOnClickListener(view -> goBack());
        primary.setOnClickListener(view -> {
            if (step == 0) {
                showStep(1);
            } else if (step == 1) {
                showStep(2);
            } else if (step == 2) {
                showStep(3);
            } else {
                finishOnboarding(true);
            }
        });
        skip.setOnClickListener(view -> finishOnboarding(false));

        buildDots();
        showStep(0);
    }

    @Override
    protected void onPause() {
        if (scroll != null) lastScrollY = scroll.getScrollY();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 从系统设置或权限弹窗回来时刷新状态；保留滚动位置，密钥页不重建。
        if (content != null && step != 3) {
            renderStep();
            scroll.postDelayed(() -> scroll.scrollTo(0, lastScrollY), 60);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode != REQUEST_RUNTIME) return;
        if ("advanced_all".equals(pendingPermissionItem)) {
            for (KiluxPermissionCatalog.Item item : KiluxPermissionCatalog.advancedRuntime()) {
                asked.add(item.id);
            }
        } else if (pendingPermissionItem != null) {
            asked.add(pendingPermissionItem);
        }
        pendingPermissionItem = null;
        if (step == 1 || step == 2) renderStep();
    }

    // ── 步骤骨架 ────────────────────────────────────────────────────────────

    private void buildDots() {
        dots.removeAllViews();
        for (int index = 0; index < STEP_COUNT; index += 1) {
            View dot = new View(this);
            GradientDrawable shape = new GradientDrawable();
            shape.setShape(GradientDrawable.OVAL);
            dot.setBackground(shape);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(6), dp(6));
            params.leftMargin = dp(3);
            params.rightMargin = dp(3);
            dots.addView(dot, params);
        }
    }

    private void updateDots() {
        for (int index = 0; index < dots.getChildCount(); index += 1) {
            GradientDrawable shape = new GradientDrawable();
            shape.setShape(GradientDrawable.OVAL);
            shape.setColor(getColor(index == step ? R.color.kilux_text : R.color.kilux_border_l3));
            dots.getChildAt(index).setBackground(shape);
        }
        stepLabel.setText((step + 1) + " / " + STEP_COUNT);
    }

    private void showStep(int next) {
        int target = Math.max(0, Math.min(STEP_COUNT - 1, next));
        if (target != step) lastScrollY = 0;
        step = target;
        updateDots();
        renderStep();
    }

    private void renderStep() {
        content.removeAllViews();
        keyInput = null;

        if (step == 3) {
            skip.setVisibility(View.VISIBLE);
            primary.setText("保存并完成");
            primary.setEnabled(false);
            primary.setAlpha(0.4f);
        } else {
            skip.setVisibility(View.GONE);
            primary.setEnabled(true);
            primary.setAlpha(1f);
            primary.setText(step == 0 ? "开始设置" : "继续");
        }

        switch (step) {
            case 0:
                renderWelcome();
                break;
            case 1:
                renderCore();
                break;
            case 2:
                renderAdvanced();
                break;
            default:
                renderKey();
                break;
        }
        scroll.post(() -> scroll.scrollTo(0, 0));
    }

    private void goBack() {
        if (step > 0) showStep(step - 1);
        else finish();
    }

    // ── 步骤 1：欢迎 ────────────────────────────────────────────────────────

    private void renderWelcome() {
        addSpace(22);

        LinearLayout hero = new LinearLayout(this);
        hero.setGravity(Gravity.CENTER);
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_dsh_sparkle);
        icon.setColorFilter(getColor(R.color.kilux_send));
        GradientDrawable box = new GradientDrawable();
        box.setColor(getColor(R.color.kilux_module));
        box.setCornerRadius(dp(20));
        icon.setBackground(box);
        icon.setPadding(dp(16), dp(16), dp(16), dp(16));
        hero.addView(icon, new LinearLayout.LayoutParams(dp(72), dp(72)));
        content.addView(hero);

        TextView title = text("欢迎使用 Kilux", 26, R.color.kilux_text, true);
        title.setGravity(Gravity.CENTER);
        add(title, 0, 20, 0, 0);

        TextView subtitle = text("本机终端 + Agent，数据留在设备上", 14,
            R.color.kilux_secondary, false);
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setLineSpacing(dp(3), 1f);
        add(subtitle, 0, 8, 0, 18);

        LinearLayout card = KiluxFormKit.card(this);
        addFeature(card, R.drawable.ic_terminal_prompt, "真实终端",
            "Termux 环境和包管理直接跑在本机。");
        addFeature(card, R.drawable.ic_dsh_folder_open, "Agent 工作区",
            "在已有工作区里读写文件、执行命令。");
        addFeature(card, R.drawable.ic_dsh_api_outline, "自带密钥",
            "DeepSeek 密钥只保存在这台设备。");
        content.addView(card);

        TextView hint = text("下一步会申请必要权限。非核心权限可以稍后再开，不会阻止你进入 Kilux。",
            12, R.color.kilux_tertiary, false);
        hint.setLineSpacing(dp(3), 1f);
        add(hint, 0, 16, 0, 0);
    }

    private void addFeature(LinearLayout card, int iconRes, String title, String detail) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(9), 0, dp(9));

        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        icon.setColorFilter(getColor(R.color.kilux_text));
        row.addView(icon, new LinearLayout.LayoutParams(dp(18), dp(18)));

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams columnParams = new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        columnParams.leftMargin = dp(10);
        row.addView(column, columnParams);

        TextView name = text(title, 14, R.color.kilux_text, true);
        column.addView(name);
        TextView desc = text(detail, 12, R.color.kilux_secondary, false);
        desc.setLineSpacing(dp(2), 1f);
        column.addView(desc);

        card.addView(row);
    }

    // ── 步骤 2：核心权限 ────────────────────────────────────────────────────

    private void renderCore() {
        addTitle("先让 Kilux 跑起来",
            "这些权限让终端、内核和文件工具正常工作。拒绝不会阻止进入，但对应功能会不可用。");

        for (KiluxPermissionCatalog.Item item : KiluxPermissionCatalog.core()) {
            View card = permissionCard(item);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.bottomMargin = dp(8);
            content.addView(card, params);
        }

        TextView note = text("存储和通知建议开启；电池优化、悬浮窗用于后台运行。"
            + " Android 11 及以上的“所有文件访问”在系统设置里开启。", 12,
            R.color.kilux_tertiary, false);
        note.setLineSpacing(dp(3), 1f);
        add(note, 0, 6, 0, 0);

        maybeRequestOverlayPermission();
    }

    /**
     * 在引导里就把悬浮窗权限要了：后台终端需要它，先在这里申请过，
     * TermuxActivity 就不会再弹同一个系统页。只自动跳一次，拒绝后仍可点卡片重试。
     */
    private void maybeRequestOverlayPermission() {
        if (!KiluxPermissionCatalog.shouldRequestOverlay(
                Build.VERSION.SDK_INT, KiluxPermissionCatalog.overlayGranted(this),
                asked.contains("overlay"))) {
            return;
        }
        asked.add("overlay");
        // 标记 Termux 侧“已申请过”，避免进入终端时重复跳转。
        TermuxAppSharedPreferences.build(this).setOverlayPermissionRequested(true);
        for (KiluxPermissionCatalog.Item item : KiluxPermissionCatalog.core()) {
            if ("overlay".equals(item.id)) {
                content.post(() -> openSettings(item));
                return;
            }
        }
    }

    private View permissionCard(KiluxPermissionCatalog.Item item) {
        LinearLayout card = KiluxFormKit.card(this);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        addPermissionContent(card, item, true);
        return card;
    }

    // ── 步骤 3：高级能力 ────────────────────────────────────────────────────

    private void renderAdvanced() {
        addTitle("按需开放终端能力",
            "这些权限只在使用对应的 termux-api 命令时需要。可以全部允许，也可以稍后逐项开启。");

        TextView all = KiluxFormKit.outlineButton(this, "全部允许运行时权限");
        all.setGravity(Gravity.CENTER);
        all.setMinHeight(dp(40));
        all.setOnClickListener(view -> requestAllAdvanced());
        content.addView(all, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(40)));

        addSectionHeading("运行时权限");
        LinearLayout runtimeCard = KiluxFormKit.card(this);
        List<KiluxPermissionCatalog.Item> runtime = KiluxPermissionCatalog.advancedRuntime();
        for (int index = 0; index < runtime.size(); index += 1) {
            addPermissionContent(runtimeCard, runtime.get(index), false);
            if (index < runtime.size() - 1) runtimeCard.addView(divider());
        }
        content.addView(runtimeCard);

        addSectionHeading("特殊访问");
        LinearLayout specialCard = KiluxFormKit.card(this);
        List<KiluxPermissionCatalog.Item> special = KiluxPermissionCatalog.advancedSpecial();
        for (int index = 0; index < special.size(); index += 1) {
            addPermissionContent(specialCard, special.get(index), false);
            if (index < special.size() - 1) specialCard.addView(divider());
        }
        content.addView(specialCard);

        addBlockedSection();

        TextView auto = text("网络、Wi‑Fi 状态、唤醒锁、振动、前台服务、开机启动、NFC、壁纸、闹钟等权限安装即授予。",
            12, R.color.kilux_tertiary, false);
        auto.setLineSpacing(dp(3), 1f);
        add(auto, 0, 14, 0, 0);
    }

    private void requestAllAdvanced() {
        if (Build.VERSION.SDK_INT < 23) {
            openSettings(KiluxPermissionCatalog.advancedRuntime().get(0));
            return;
        }
        String[] permissions = KiluxPermissionCatalog.allAdvancedRuntimePermissions();
        boolean missing = false;
        for (String permission : permissions) {
            if (checkSelfPermission(permission) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                missing = true;
                break;
            }
        }
        if (!missing) {
            toast("运行时权限已全部允许");
            return;
        }
        pendingPermissionItem = "advanced_all";
        requestPermissions(permissions, REQUEST_RUNTIME);
    }

    private void addBlockedSection() {
        LinearLayout header = KiluxFormKit.disclosure(this, "系统限制（无法由 App 授予）");
        content.addView(header);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setVisibility(View.GONE);
        for (KiluxPermissionCatalog.Item item : KiluxPermissionCatalog.blocked()) {
            TextView line = text(item.title + " · " + item.detail, 12,
                R.color.kilux_tertiary, false);
            line.setLineSpacing(dp(2), 1f);
            line.setPadding(0, dp(4), 0, dp(4));
            body.addView(line);
        }
        content.addView(body);
        header.setOnClickListener(view -> {
            boolean open = body.getVisibility() != View.VISIBLE;
            body.setVisibility(open ? View.VISIBLE : View.GONE);
            KiluxFormKit.setDisclosureOpen(header, open);
        });
    }

    // ── 步骤 4：DeepSeek 密钥 ───────────────────────────────────────────────

    private void renderKey() {
        addSpace(4);

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_dsh_api_outline);
        icon.setColorFilter(getColor(R.color.kilux_send));
        content.addView(icon, new LinearLayout.LayoutParams(dp(32), dp(32)));

        TextView title = text("连接 DeepSeek", 22, R.color.kilux_text, true);
        add(title, 0, 14, 0, 0);

        TextView body = text("填入 API 密钥后，Kilux 会在首次进入时写入本机 providers.json。"
            + "密钥不会上传到 Kilux 的服务器，也不会出现在日志里。", 13,
            R.color.kilux_secondary, false);
        body.setLineSpacing(dp(3), 1f);
        add(body, 0, 8, 0, 16);

        TextView label = text("DeepSeek API 密钥", 12, R.color.kilux_secondary, true);
        content.addView(label);

        keyInput = KiluxFormKit.input(this, "sk-...");
        keyInput.setSingleLine(true);
        keyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keyInput.setTransformationMethod(PasswordTransformationMethod.getInstance());
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        inputParams.topMargin = dp(6);
        content.addView(keyInput, inputParams);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        add(actions, 0, 2, 0, 0);

        TextView reveal = KiluxFormKit.textButton(this, "显示");
        reveal.setContentDescription("显示或隐藏 API 密钥");
        actions.addView(reveal);

        TextView spacer = new TextView(this);
        actions.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        TextView get = KiluxFormKit.textButton(this, "获取 DeepSeek 密钥");
        actions.addView(get);

        final boolean[] visible = {false};
        reveal.setOnClickListener(view -> {
            visible[0] = !visible[0];
            int selection = keyInput.getSelectionStart();
            keyInput.setInputType(InputType.TYPE_CLASS_TEXT
                | (visible[0]
                    ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    : InputType.TYPE_TEXT_VARIATION_PASSWORD));
            keyInput.setTransformationMethod(visible[0]
                ? null : PasswordTransformationMethod.getInstance());
            keyInput.setSelection(Math.max(0, Math.min(selection, keyInput.length())));
            reveal.setText(visible[0] ? "隐藏" : "显示");
        });
        get.setOnClickListener(view -> openUrl("https://platform.deepseek.com/api_keys"));

        TextView hint = text("可以跳过；之后在 设置 → 模型 里添加或更换。首次对话时生效。",
            12, R.color.kilux_tertiary, false);
        hint.setLineSpacing(dp(3), 1f);
        add(hint, 0, 12, 0, 0);

        keyInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable editable) {
                boolean has = editable.toString().trim().length() > 0;
                primary.setEnabled(has);
                primary.setAlpha(has ? 1f : 0.4f);
            }
        });
    }

    private void finishOnboarding(boolean saveKey) {
        if (finishing) return;
        finishing = true;
        if (saveKey && keyInput != null) {
            KiluxOnboardingStore.setPendingDeepSeekKey(this, keyInput.getText().toString());
        } else {
            KiluxOnboardingStore.clearPendingDeepSeekKey(this);
        }
        if (KiluxPermissionCatalog.storageGranted(this)) {
            TermuxInstaller.setupStorageSymlinks(this);
        }
        KiluxOnboardingStore.markDone(this);
        if (firstRun) {
            startActivity(new Intent(this, KiluxAgentActivity.class));
        }
        finish();
    }

    // ── 权限行 ──────────────────────────────────────────────────────────────

    private void addPermissionContent(LinearLayout container,
                                      KiluxPermissionCatalog.Item item, boolean topLevel) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, topLevel ? 0 : dp(10), 0, topLevel ? 0 : dp(10));

        LinearLayout textColumn = new LinearLayout(this);
        textColumn.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(textColumn, textParams);

        TextView title = text(item.title, topLevel ? 15 : 14, R.color.kilux_text, true);
        textColumn.addView(title);

        TextView detail = text(item.detail, 12, R.color.kilux_secondary, false);
        detail.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams detailParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        detailParams.topMargin = dp(2);
        textColumn.addView(detail, detailParams);

        boolean granted = KiluxPermissionCatalog.isGranted(this, item);
        TextView status = text(statusLabel(item, granted), 12,
            granted ? R.color.kilux_state_green : R.color.kilux_warn, false);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusParams.topMargin = dp(4);
        textColumn.addView(status, statusParams);

        if (!granted) {
            TextView action = KiluxFormKit.outlineButton(this,
                actionLabel(item));
            action.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            action.setMinWidth(dp(64));
            action.setMinHeight(dp(34));
            action.setGravity(Gravity.CENTER);
            action.setOnClickListener(view -> performPermissionAction(item));
            LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
            actionParams.leftMargin = dp(10);
            row.addView(action, actionParams);
        }

        container.addView(row);
    }

    private String statusLabel(KiluxPermissionCatalog.Item item, boolean granted) {
        if (granted) return "已允许";
        if ("storage".equals(item.id) && Build.VERSION.SDK_INT >= 30) {
            return "需要所有文件访问";
        }
        if (!KiluxPermissionCatalog.isRuntimeRequest(item)) return "需要系统设置";
        return "未允许";
    }

    private String actionLabel(KiluxPermissionCatalog.Item item) {
        if (!KiluxPermissionCatalog.isRuntimeRequest(item)) return "去设置";
        if (asked.contains(item.id)
            && KiluxPermissionCatalog.shouldOpenAppSettings(this, item, true)) {
            return "去设置";
        }
        return "允许";
    }

    private void performPermissionAction(KiluxPermissionCatalog.Item item) {
        if (KiluxPermissionCatalog.isGranted(this, item)) {
            renderStep();
            return;
        }
        if (KiluxPermissionCatalog.shouldOpenAppSettings(this, item, asked.contains(item.id))) {
            openSettings(item);
            return;
        }
        if (!KiluxPermissionCatalog.isRuntimeRequest(item)) {
            openSettings(item);
            return;
        }
        if (Build.VERSION.SDK_INT < 23) {
            openSettings(item);
            return;
        }
        pendingPermissionItem = item.id;
        asked.add(item.id);
        requestPermissions(item.permissions, REQUEST_RUNTIME);
    }

    private void openSettings(KiluxPermissionCatalog.Item item) {
        try {
            startActivity(KiluxPermissionCatalog.settingsIntent(this, item));
        } catch (ActivityNotFoundException first) {
            if ("storage".equals(item.id) && Build.VERSION.SDK_INT >= 30) {
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                    return;
                } catch (ActivityNotFoundException ignored) {
                    // Fall through to app details.
                }
            }
            try {
                startActivity(KiluxPermissionCatalog.appDetails(this));
            } catch (ActivityNotFoundException second) {
                toast("无法打开系统设置");
            }
        } catch (RuntimeException error) {
            toast("无法打开系统设置：" + error.getMessage());
        }
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException error) {
            toast("没有可打开链接的应用");
        }
    }

    // ── 小工具 ──────────────────────────────────────────────────────────────

    private void addTitle(String title, String subtitle) {
        TextView heading = text(title, 22, R.color.kilux_text, true);
        content.addView(heading);
        TextView body = text(subtitle, 13, R.color.kilux_secondary, false);
        body.setLineSpacing(dp(3), 1f);
        add(body, 0, 8, 0, 16);
    }

    private void addSectionHeading(String label) {
        TextView heading = text(label, 12, R.color.kilux_secondary, true);
        add(heading, 0, 16, 0, 6);
    }

    private TextView text(String value, float size, int color, boolean medium) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        view.setTextColor(getColor(color));
        if (medium) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    private void add(View view, int left, int top, int right, int bottom) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(dp(left), dp(top), dp(right), dp(bottom));
        content.addView(view, params);
    }

    private void addSpace(int heightDp) {
        View space = new View(this);
        content.addView(space, new LinearLayout.LayoutParams(1, dp(heightDp)));
    }

    private View divider() {
        View line = new View(this);
        line.setBackgroundColor(getColor(R.color.kilux_border_l3));
        line.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.5f))));
        return line;
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    /** 系统栏跟着页面底色走，避免引导页顶部出现一块灰色。 */
    private void tintSystemBars() {
        android.view.Window window = getWindow();
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS
            | android.view.WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        int page = getColor(R.color.kilux_page);
        boolean dark = androidx.core.graphics.ColorUtils.calculateLuminance(page) < 0.5;
        window.setStatusBarColor(page);
        window.setNavigationBarColor(page);
        if (Build.VERSION.SDK_INT >= 23) {
            View decor = window.getDecorView();
            int flags = decor.getSystemUiVisibility();
            if (dark) {
                flags &= ~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                    | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
            } else {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                    | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            decor.setSystemUiVisibility(flags);
        }
    }
}
