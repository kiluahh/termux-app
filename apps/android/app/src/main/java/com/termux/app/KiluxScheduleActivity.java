package com.termux.app;

import android.app.AlertDialog;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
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
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * 自动化任务页（原生）：对齐 DSH 的 {@code ui-schedule} 任务页。
 *
 * <p>布局和数字照 {@code TaskManagerPage.module.css}：左栏 20dp 页边距、20sp/500 标题、
 * 28dp 状态 chip、36dp 搜索框、8dp/16dp 的行；右栏 44dp 标题栏、48dp 规则行、
 * 32dp 输入框、112dp 指令框、20dp 页脚。宽屏 53/47 并排，窄屏详情铺满并收起列表，
 * 和 DSH 在 {@code max-width: 760px} 时隐藏列表的行为一致。
 *
 * <p>数据走 {@link KiluxClient} 的 `/v1/schedules`；本地只负责把界面上的「重复 +
 * 日期 + 时间」换算成 RFC 5545 子集（`FREQ` / `INTERVAL` / `DTSTART`）的 epoch 毫秒，
 * 排期算术在内核的 {@code schedule.rs} 里。
 */
public final class KiluxScheduleActivity extends AppCompatActivity {

    /** 重复档位；和内核支持的 FREQ 一一对应。 */
    private static final int FREQ_ONCE = 0;
    private static final int FREQ_MINUTELY = 1;
    private static final int FREQ_HOURLY = 2;
    private static final int FREQ_DAILY = 3;
    private static final int FREQ_WEEKLY = 4;
    private static final int FREQ_WEEKDAYS = 5;
    private static final int FREQ_MONTHLY = 6;

    private static final String[] REPEAT_LABELS = {
        "每周", "周一至周五", "每天", "每 N 小时", "每 N 分钟", "每月", "仅一次"
    };
    private static final int[] REPEAT_FREQ = {
        FREQ_WEEKLY, FREQ_WEEKDAYS, FREQ_DAILY, FREQ_HOURLY, FREQ_MINUTELY, FREQ_MONTHLY, FREQ_ONCE
    };
    private static final String[] WEEKDAY_NAMES = {
        "周一", "周二", "周三", "周四", "周五", "周六", "周日"
    };
    private static final String[] FREQ_NAMES = {
        "ONCE", "MINUTELY", "HOURLY", "DAILY", "WEEKLY", "WEEKDAYS", "MONTHLY"
    };

    private static final String FILTER_ACTIVE = "active";
    private static final String FILTER_PAUSED = "paused";
    private static final String FILTER_ENDED = "ended";
    private static final String FILTER_ALL = "all";

    private static final long MINUTE_MS = 60_000L;
    private static final long HOUR_MS = 3_600_000L;
    private static final long DAY_MS = 86_400_000L;

    private KiluxClient client;
    /** 当前打开的锚定菜单；重复点开时先关掉上一个。 */
    private android.widget.PopupWindow popup;
    /** 内核刚被 App 拉起时端口还没监听：连接失败自动重试几次，别让页面停在错误态。 */
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int loadRetries;
    /** 时区列表构建一次约 600 个 ICU 名称，放到后台算好再进页面，避免点开时卡住。 */
    private static volatile List<ZoneOption> zoneCache;

    // 列表页
    private LinearLayout listPane;
    private View status;
    private ImageView statusIcon;
    private TextView statusTitle;
    private TextView statusHint;
    private TextView statusAction;
    private TextView[] tabs;
    private String[] tabFilters;
    private EditText search;
    private ImageButton searchClear;
    private ImageButton clearMore;
    private RecyclerView list;
    private ScheduleAdapter adapter;

    // 详情页
    private LinearLayout detailPane;
    private View detail;
    private TextView detailTitle;
    private LinearLayout detailTabs;
    private TextView tabRule;
    private TextView tabRecords;
    private View tabRuleUnderline;
    private View tabRecordsUnderline;
    private ImageButton pause;
    private ImageButton more;
    private ImageButton close;
    private View detailHeader;
    private TextView detailName;
    private TextView detailNext;
    private View form;
    private EditText inputName;
    private EditText inputPrompt;
    private TextView valueTarget;
    private TextView valueWorkspace;
    private TextView valueRepeat;
    private View rowInterval;
    private View dividerInterval;
    private TextView intervalValue;
    private View rowMonthDay;
    private View dividerMonthDay;
    private TextView monthDayValue;
    private View rowDate;
    private View dividerDate;
    private TextView valueDate;
    private View rowTime;
    private View dividerTime;
    private TextView valueTime;
    private TextView valueTimezone;
    private TextView failure;
    private LinearLayout records;
    private LinearLayout recordsList;
    private TextView recordsEmpty;
    private TextView recordsNote;
    private View footer;
    private TextView footerNotice;
    private TextView footerCancel;
    private TextView footerSave;

    private final List<KiluxClient.ScheduleInfo> all = new ArrayList<>();
    private final List<KiluxClient.ScheduleInfo> rows = new ArrayList<>();
    private String filter = FILTER_ACTIVE;
    private String query = "";
    private boolean loading = true;
    private String loadError = "";

    // 详情表单状态
    private boolean creating;
    private KiluxClient.ScheduleInfo editing;
    private String detailTab = "rule";
    private int repeat = FREQ_ONCE;
    private int interval = 1;
    /** 每月任务的日号（`BYMONTHDAY`）；当前月没有该日时由内核夹到月末。 */
    private int monthDay = 1;
    private Calendar when = Calendar.getInstance();
    private String target = "new_once";
    private String workspace = "";
    private String zone = TimeZone.getDefault().getID();
    /** 编辑时的基准值，用来判断「有未保存的修改」。 */
    private String baseline = "";
    /** 新建页的初始值，用来判断新建时是否真的填过东西。 */
    private String initialSignature = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        KiluxTheme.apply(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_kilux_schedule);
        client = new KiluxClient();

        listPane = findViewById(R.id.kilux_schedule_list_pane);
        status = findViewById(R.id.kilux_schedule_status);
        statusIcon = findViewById(R.id.kilux_schedule_status_icon);
        statusTitle = findViewById(R.id.kilux_schedule_status_title);
        statusHint = findViewById(R.id.kilux_schedule_status_hint);
        statusAction = findViewById(R.id.kilux_schedule_status_action);
        search = findViewById(R.id.kilux_schedule_search);
        searchClear = findViewById(R.id.kilux_schedule_search_clear);
        clearMore = findViewById(R.id.kilux_schedule_clear_more);
        list = findViewById(R.id.kilux_schedule_list);
        detailPane = findViewById(R.id.kilux_schedule_detail_pane);

        tabs = new TextView[] {
            findViewById(R.id.kilux_schedule_tab_active),
            findViewById(R.id.kilux_schedule_tab_paused),
            findViewById(R.id.kilux_schedule_tab_ended),
            findViewById(R.id.kilux_schedule_tab_all)
        };
        tabFilters = new String[] {FILTER_ACTIVE, FILTER_PAUSED, FILTER_ENDED, FILTER_ALL};
        for (int index = 0; index < tabs.length; index += 1) {
            final String value = tabFilters[index];
            tabs[index].setOnClickListener(view -> selectFilter(value));
        }

        list.setLayoutManager(new LinearLayoutManager(this));
        adapter = new ScheduleAdapter();
        list.setAdapter(adapter);
        list.setItemAnimator(null);

        findViewById(R.id.kilux_schedule_back).setOnClickListener(view -> {
            // 和系统返回一致：详情开着先收起详情，否则退出任务页。
            if (detailPane != null && detailPane.getVisibility() == View.VISIBLE) {
                closeDetail();
            } else {
                finish();
            }
        });
        findViewById(R.id.kilux_schedule_create).setOnClickListener(view -> openChatCreate());
        findViewById(R.id.kilux_schedule_create_more).setOnClickListener(this::showCreateMenu);
        clearMore.setOnClickListener(view -> showClearMenu());
        statusAction.setOnClickListener(view -> {
            if (!loadError.isEmpty()) {
                load();
            } else {
                showCreate();
            }
        });

        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                query = s.toString().trim();
                searchClear.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);
                render();
            }
        });
        searchClear.setOnClickListener(view -> {
            search.setText("");
            search.clearFocus();
        });

        render();
        load();
        preloadZones();
        // 从外部（例如桌面的「新建任务」快捷方式）直接展开手动创建页。
        if (getIntent().getBooleanExtra("kilux_manual", false)) {
            handler.postDelayed(this::showCreate, 250);
        }
    }

    private void preloadZones() {
        if (zoneCache != null) return;
        new Thread(() -> {
            if (zoneCache == null) zoneCache = buildZoneOptions();
        }, "kilux-zones").start();
    }

    /** 系统时区排最前，其余按当前 UTC 偏移、再按显示名排序；同显示名的时区别名合并成一行。 */
    private List<ZoneOption> buildZoneOptions() {
        long now = System.currentTimeMillis();
        String system = TimeZone.getDefault().getID();
        java.util.Map<String, ZoneOption> byLabel = new java.util.LinkedHashMap<>();
        for (String id : TimeZone.getAvailableIDs()) {
            TimeZone tz = TimeZone.getTimeZone(id);
            String label = zoneLabel(id);
            ZoneOption existing = byLabel.get(label);
            if (existing == null) {
                byLabel.put(label, new ZoneOption(id, label, tz.getOffset(now)));
            } else {
                existing.ids.add(id);
            }
        }
        List<ZoneOption> options = new ArrayList<>(byLabel.values());
        // 同一显示名里若包含系统时区，选中这一行就用系统时区。
        for (ZoneOption option : options) {
            if (option.ids.contains(system)) option.id = system;
        }
        options.sort((left, right) -> {
            if (left.id.equals(system)) return -1;
            if (right.id.equals(system)) return 1;
            int byOffset = Integer.compare(left.offset, right.offset);
            return byOffset != 0 ? byOffset : left.label.compareTo(right.label);
        });
        return options;
    }

    @Override
    public void onBackPressed() {
        // 详情页开着时，返回先收起详情，而不是直接退出任务页。
        if (detailPane != null && detailPane.getVisibility() == View.VISIBLE) {
            closeDetail();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 从别的页面回来（或内核刚启动完）都重新读一遍；详情里没保存的输入不会被覆盖。
        if (client != null) load();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (client != null) client.shutdown();
        super.onDestroy();
    }

    // ── 列表与数据 ──────────────────────────────────────────────────────────

    /** 拉全部任务；连不上内核时自动重试，其余失败留在错误态里。 */
    private void load() {
        loading = true;
        loadError = "";
        render();
        client.listSchedules(new KiluxClient.Callback<List<KiluxClient.ScheduleInfo>>() {
            @Override
            public void onResult(List<KiluxClient.ScheduleInfo> schedules) {
                all.clear();
                all.addAll(schedules);
                loading = false;
                loadError = "";
                loadRetries = 0;
                render();
                if (editing != null) {
                    for (KiluxClient.ScheduleInfo item : all) {
                        if (item.id.equals(editing.id)) {
                            editing = item;
                            bindDetailHeader();
                            updatePauseButton();
                            break;
                        }
                    }
                }
            }

            @Override
            public void onError(String message) {
                if (isConnectionFailure(message) && loadRetries < 20) {
                    loadRetries += 1;
                    loading = true;
                    loadError = "";
                    render();
                    handler.postDelayed(KiluxScheduleActivity.this::load, 1200);
                    return;
                }
                loading = false;
                loadError = friendlyError(message);
                render();
            }
        });
    }

    private static boolean isConnectionFailure(String message) {
        return message != null && message.contains("Failed to connect");
    }

    private static String friendlyError(String message) {
        if (isConnectionFailure(message)) return "无法连接 kilux-agent（127.0.0.1:7878）";
        return message;
    }

    private void selectFilter(String value) {
        filter = value;
        render();
    }

    private int endedCount() {
        int count = 0;
        for (KiluxClient.ScheduleInfo item : all) {
            if ("ended".equals(item.status())) count += 1;
        }
        return count;
    }

    /** 过滤 + 搜索 + 三态：DSH 的 chip 过滤、标题/指令/会话 id 的子串搜索。 */
    private void render() {
        for (int index = 0; index < tabs.length; index += 1) {
            boolean active = tabFilters[index].equals(filter);
            tabs[index].setBackgroundResource(active
                ? R.drawable.kilux_bg_tab_active : R.drawable.kilux_bg_tab);
            tabs[index].setTextColor(getColor(active ? R.color.kilux_text : R.color.kilux_tertiary));
        }
        clearMore.setVisibility(!FILTER_ACTIVE.equals(filter) && endedCount() > 0
            ? View.VISIBLE : View.GONE);

        rows.clear();
        String needle = query.toLowerCase(Locale.ROOT);
        for (KiluxClient.ScheduleInfo item : all) {
            if (!FILTER_ALL.equals(filter) && !filter.equals(item.status())) continue;
            if (!needle.isEmpty()) {
                String haystack = (item.title + "\n" + item.prompt + "\n" + item.lastSessionId
                    + "\n" + item.id).toLowerCase(Locale.ROOT);
                if (!haystack.contains(needle)) continue;
            }
            rows.add(item);
        }
        adapter.notifyDataSetChanged();

        if (loading) {
            showStatus("正在加载任务…", "", "", View.GONE);
        } else if (!loadError.isEmpty()) {
            showStatus("无法加载任务", loadError, "重试", View.GONE);
        } else if (rows.isEmpty()) {
            String title;
            if (!query.isEmpty()) {
                title = "没有匹配的自动化任务";
            } else if (FILTER_PAUSED.equals(filter)) {
                title = "没有已暂停的自动化任务";
            } else if (FILTER_ENDED.equals(filter)) {
                title = "没有已结束的自动化任务";
            } else if (FILTER_ACTIVE.equals(filter)) {
                title = "没有已开启的自动化任务";
            } else {
                title = "还没有自动化任务，在会话中创建的任务会显示在这里";
            }
            showStatus(title, "", "新建自动化任务", View.VISIBLE);
        } else {
            status.setVisibility(View.GONE);
            list.setVisibility(View.VISIBLE);
        }
    }

    private void showStatus(String title, String hint, String action, int iconVisibility) {
        boolean emptyState = "新建自动化任务".equals(action);
        list.setVisibility(emptyState || (rows.isEmpty() && loadError.isEmpty() && !loading)
            ? View.GONE : View.VISIBLE);
        status.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
        statusIcon.setVisibility(iconVisibility);
        statusTitle.setText(title);
        statusTitle.setVisibility(title.isEmpty() ? View.GONE : View.VISIBLE);
        statusHint.setText(hint);
        statusHint.setVisibility(hint.isEmpty() ? View.GONE : View.VISIBLE);
        statusAction.setText(action);
        statusAction.setVisibility(action.isEmpty() ? View.GONE : View.VISIBLE);
    }

    // ── 新建入口 ────────────────────────────────────────────────────────────

    private void showCreateMenu(View anchor) {
        showPopup(anchor,
            new String[] {"在会话中创建", "手动创建"},
            new int[] {R.drawable.ic_dsh_chat_outline, R.drawable.ic_dsh_edit},
            -1, 210, which -> {
                if (which == 0) {
                    openChatCreate();
                } else {
                    showCreate();
                }
            });
    }

    /** 锚定在控件上的菜单：12dp 圆角、hairline 描边、elevation 10，行高约 36dp。 */
    private void showPopup(View anchor, String[] labels, int[] icons, int selected,
                           int widthDp, MenuPick pick) {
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
            dp(widthDp), ViewGroup.LayoutParams.WRAP_CONTENT, true);
        window.setOutsideTouchable(true);
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setElevation(dp(12));

        for (int index = 0; index < labels.length; index += 1) {
            final int choice = index;
            boolean danger = "删除任务".equals(labels[index]);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(8), dp(10), dp(8));
            row.setBackgroundResource(R.drawable.kilux_bg_tab);
            if (icons != null) {
                ImageView icon = new ImageView(this);
                icon.setImageResource(icons[index]);
                icon.setColorFilter(getColor(danger
                    ? R.color.kilux_error : R.color.kilux_secondary));
                row.addView(icon, new LinearLayout.LayoutParams(dp(14), dp(14)));
            }
            TextView text = new TextView(this);
            text.setText(labels[index]);
            text.setTextSize(13);
            text.setTextColor(getColor(danger ? R.color.kilux_error : R.color.kilux_text));
            LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            textParams.setMarginStart(icons == null ? 0 : dp(10));
            row.addView(text, textParams);
            if (index == selected) {
                ImageView check = new ImageView(this);
                check.setImageResource(R.drawable.ic_dsh_check_outline);
                check.setColorFilter(getColor(R.color.kilux_text));
                LinearLayout.LayoutParams checkParams =
                    new LinearLayout.LayoutParams(dp(14), dp(14));
                checkParams.setMarginStart(dp(10));
                row.addView(check, checkParams);
            }
            card.addView(row);
            row.setOnClickListener(view -> {
                pick.onPick(choice);
                window.dismiss();
            });
        }

        card.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int width = dp(widthDp);
        int height = card.getMeasuredHeight();
        int[] location = new int[2];
        anchor.getLocationOnScreen(location);
        int x = location[0] + anchor.getWidth() - width;
        int below = location[1] + anchor.getHeight() + dp(4);
        int above = location[1] - height - dp(4);
        int y = below + height <= getWindow().getDecorView().getHeight()
            ? below : Math.max(dp(8), above);
        if (popup != null && popup.isShowing()) popup.dismiss();
        popup = window;
        window.showAtLocation(anchor, android.view.Gravity.NO_GRAVITY,
            Math.max(dp(8), x), y);
    }

    private interface MenuPick {
        void onPick(int index);
    }

    /** 「在会话中创建」：新建一个会话再跳过去，把建任务的需求预填进输入框。 */
    private void openChatCreate() {
        client.createSession(new KiluxClient.Callback<String>() {
            @Override
            public void onResult(String sessionId) {
                Intent intent = new Intent(KiluxScheduleActivity.this, KiluxAgentActivity.class);
                intent.putExtra("kilux_session", sessionId);
                intent.putExtra("kilux_prompt", "请根据需求创建一个自动化任务。");
                startActivity(intent);
            }

            @Override
            public void onError(String message) {
                toast("无法新建会话：" + message);
            }
        });
    }

    private void showClearMenu() {
        showRounded(new AlertDialog.Builder(this)
            .setItems(new String[] {"清除全部已结束任务"}, (dialog, which) -> confirmClearEnded())
            );
    }

    private void confirmClearEnded() {
        final int count = endedCount();
        showRounded(new AlertDialog.Builder(this)
            .setTitle("清除 " + count + " 个已结束任务？")
            .setMessage("这些任务及其运行记录将被永久删除，已开启或已暂停的任务、原会话和已排队消息等不受影响。")
            .setNegativeButton("取消", null)
            .setPositiveButton("确认清除", (dialog, which) -> clearEnded())
            );
    }

    private void clearEnded() {
        List<KiluxClient.ScheduleInfo> ended = new ArrayList<>();
        for (KiluxClient.ScheduleInfo item : all) {
            if ("ended".equals(item.status())) ended.add(item);
        }
        if (ended.isEmpty()) {
            toast("没有可清理的已结束任务");
            return;
        }
        deleteNext(ended, 0, 0);
    }

    private void deleteNext(List<KiluxClient.ScheduleInfo> ended, int index, int deleted) {
        if (index >= ended.size()) {
            toast("已清除 " + deleted + " 个已结束任务");
            load();
            return;
        }
        client.deleteSchedule(ended.get(index).id, new KiluxClient.Callback<Void>() {
            @Override
            public void onResult(Void value) {
                deleteNext(ended, index + 1, deleted + 1);
            }

            @Override
            public void onError(String message) {
                toast("清除任务失败：" + message);
                load();
            }
        });
    }

    // ── 详情页骨架 ──────────────────────────────────────────────────────────

    private void ensureDetail() {
        if (detail != null) return;
        detail = LayoutInflater.from(this)
            .inflate(R.layout.view_kilux_schedule_detail, detailPane, false);
        detailPane.addView(detail, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        detailTitle = detail.findViewById(R.id.kilux_schedule_detail_title);
        detailTabs = detail.findViewById(R.id.kilux_schedule_detail_tabs);
        tabRule = detail.findViewById(R.id.kilux_schedule_tab_rule);
        tabRecords = detail.findViewById(R.id.kilux_schedule_tab_records);
        tabRuleUnderline = detail.findViewById(R.id.kilux_schedule_tab_rule_underline);
        tabRecordsUnderline = detail.findViewById(R.id.kilux_schedule_tab_records_underline);
        pause = detail.findViewById(R.id.kilux_schedule_detail_pause);
        more = detail.findViewById(R.id.kilux_schedule_detail_more);
        close = detail.findViewById(R.id.kilux_schedule_detail_close);
        detailHeader = detail.findViewById(R.id.kilux_schedule_detail_header);
        detailName = detail.findViewById(R.id.kilux_schedule_detail_name);
        detailNext = detail.findViewById(R.id.kilux_schedule_detail_next);
        form = detail.findViewById(R.id.kilux_schedule_form);
        inputName = detail.findViewById(R.id.kilux_schedule_input_name);
        inputPrompt = detail.findViewById(R.id.kilux_schedule_input_prompt);
        valueTarget = detail.findViewById(R.id.kilux_schedule_value_target);
        valueWorkspace = detail.findViewById(R.id.kilux_schedule_value_workspace);
        valueRepeat = detail.findViewById(R.id.kilux_schedule_value_repeat);
        rowInterval = detail.findViewById(R.id.kilux_schedule_row_interval);
        dividerInterval = detail.findViewById(R.id.kilux_schedule_divider_interval);
        intervalValue = detail.findViewById(R.id.kilux_schedule_interval_value);
        rowMonthDay = detail.findViewById(R.id.kilux_schedule_row_monthday);
        dividerMonthDay = detail.findViewById(R.id.kilux_schedule_divider_monthday);
        monthDayValue = detail.findViewById(R.id.kilux_schedule_monthday_value);
        rowDate = detail.findViewById(R.id.kilux_schedule_row_date);
        dividerDate = detail.findViewById(R.id.kilux_schedule_divider_date);
        valueDate = detail.findViewById(R.id.kilux_schedule_value_date);
        rowTime = detail.findViewById(R.id.kilux_schedule_row_time);
        dividerTime = detail.findViewById(R.id.kilux_schedule_divider_time);
        valueTime = detail.findViewById(R.id.kilux_schedule_value_time);
        valueTimezone = detail.findViewById(R.id.kilux_schedule_value_timezone);
        failure = detail.findViewById(R.id.kilux_schedule_failure);
        records = detail.findViewById(R.id.kilux_schedule_records);
        recordsList = detail.findViewById(R.id.kilux_schedule_records_list);
        recordsEmpty = detail.findViewById(R.id.kilux_schedule_records_empty);
        recordsNote = detail.findViewById(R.id.kilux_schedule_records_note);
        footer = detail.findViewById(R.id.kilux_schedule_footer);
        footerNotice = detail.findViewById(R.id.kilux_schedule_footer_notice);
        footerCancel = detail.findViewById(R.id.kilux_schedule_footer_cancel);
        footerSave = detail.findViewById(R.id.kilux_schedule_footer_save);

        View.OnClickListener closeClick = view -> closeDetail();
        close.setOnClickListener(closeClick);
        detail.findViewById(R.id.kilux_schedule_row_target)
            .setOnClickListener(view -> showTargetMenu());
        detail.findViewById(R.id.kilux_schedule_row_workspace)
            .setOnClickListener(view -> showWorkspaceMenu());
        detail.findViewById(R.id.kilux_schedule_row_repeat)
            .setOnClickListener(view -> showRepeatMenu());
        detail.findViewById(R.id.kilux_schedule_row_date)
            .setOnClickListener(view -> pickDate());
        detail.findViewById(R.id.kilux_schedule_row_time)
            .setOnClickListener(view -> pickTime());
        detail.findViewById(R.id.kilux_schedule_row_timezone)
            .setOnClickListener(view -> explainTimezone());
        detail.findViewById(R.id.kilux_schedule_interval_minus)
            .setOnClickListener(view -> changeInterval(-1));
        detail.findViewById(R.id.kilux_schedule_interval_plus)
            .setOnClickListener(view -> changeInterval(1));
        detail.findViewById(R.id.kilux_schedule_monthday_minus)
            .setOnClickListener(view -> changeMonthDay(-1));
        detail.findViewById(R.id.kilux_schedule_monthday_plus)
            .setOnClickListener(view -> changeMonthDay(1));
        pause.setOnClickListener(view -> togglePause());
        more.setOnClickListener(this::showTaskMenu);
        tabRule.setOnClickListener(view -> selectDetailTab("rule"));
        tabRecords.setOnClickListener(view -> selectDetailTab("records"));
        footerCancel.setOnClickListener(view -> {
            if (creating) {
                closeDetail();
            } else if (editing != null) {
                openEdit(editing);
            }
        });
        footerSave.setOnClickListener(view -> save());

        TextWatcher watcher = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                refreshFooter();
            }
        };
        inputName.addTextChangedListener(watcher);
        inputPrompt.addTextChangedListener(watcher);
    }

    private boolean wideLayout() {
        return getResources().getConfiguration().screenWidthDp >= 720;
    }

    private void showDetailPane(boolean show) {
        detailPane.setVisibility(show ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams listParams =
            (LinearLayout.LayoutParams) listPane.getLayoutParams();
        LinearLayout.LayoutParams detailParams =
            (LinearLayout.LayoutParams) detailPane.getLayoutParams();
        if (!show) {
            listPane.setVisibility(View.VISIBLE);
            listParams.width = 0;
            listParams.weight = 1f;
            listPane.setLayoutParams(listParams);
            detailParams.width = 0;
            detailParams.weight = 0f;
            detailPane.setLayoutParams(detailParams);
            return;
        }
        if (wideLayout()) {
            listPane.setVisibility(View.VISIBLE);
            listParams.width = 0;
            listParams.weight = 0.53f;
            listPane.setLayoutParams(listParams);
            detailParams.width = 0;
            detailParams.weight = 0.47f;
        } else {
            listPane.setVisibility(View.GONE);
            detailParams.width = ViewGroup.LayoutParams.MATCH_PARENT;
            detailParams.weight = 0f;
        }
        detailPane.setLayoutParams(detailParams);
    }

    private Calendar newCalendar() {
        return Calendar.getInstance(TimeZone.getTimeZone(zone), Locale.CHINA);
    }

    private void showCreate() {
        ensureDetail();
        creating = true;
        editing = null;
        detailTab = "rule";
        inputName.setText("");
        inputPrompt.setText("");
        repeat = FREQ_ONCE;
        interval = 1;
        target = "new_once";
        workspace = "";
        zone = TimeZone.getDefault().getID();
        when = newCalendar();
        when.add(Calendar.HOUR_OF_DAY, 1);
        when.set(Calendar.SECOND, 0);
        when.set(Calendar.MILLISECOND, 0);
        monthDay = when.get(Calendar.DAY_OF_MONTH);
        detailTitle.setText("手动创建");
        detailTitle.setVisibility(View.VISIBLE);
        detailTabs.setVisibility(View.GONE);
        detailHeader.setVisibility(View.GONE);
        pause.setVisibility(View.GONE);
        more.setVisibility(View.GONE);
        footerSave.setText("创建");
        bindForm();
        initialSignature = signature();
        refreshFooter();
        selectDetailTab("rule");
        showDetailPane(true);
        inputName.requestFocus();
    }

    private void openEdit(KiluxClient.ScheduleInfo item) {
        if (item == null) return;
        ensureDetail();
        creating = false;
        editing = item;
        RuleParts parts = parseRule(item.rrule);
        repeat = parts.freq;
        interval = parts.interval;
        target = item.target.isEmpty() ? "new_once" : item.target;
        workspace = item.workspace;
        zone = item.timeZone.isEmpty() ? TimeZone.getDefault().getID() : item.timeZone;
        when = newCalendar();
        when.setTimeInMillis(parts.start);
        monthDay = parts.monthDay != 0 ? parts.monthDay : when.get(Calendar.DAY_OF_MONTH);
        inputName.setText(item.title);
        inputPrompt.setText(item.prompt);
        detailTitle.setVisibility(View.GONE);
        detailTabs.setVisibility(View.VISIBLE);
        detailHeader.setVisibility(View.VISIBLE);
        pause.setVisibility(View.VISIBLE);
        more.setVisibility(View.VISIBLE);
        footerSave.setText("保存修改");
        bindDetailHeader();
        updatePauseButton();
        bindForm();
        baseline = signature();
        refreshFooter();
        selectDetailTab("rule");
        showDetailPane(true);
    }

    private void closeDetail() {
        showDetailPane(false);
        creating = false;
        editing = null;
    }

    private void bindDetailHeader() {
        if (editing == null) return;
        detailName.setText(editing.title);
        if ("active".equals(editing.status())) {
            detailNext.setText("下次运行 " + formatAbsolute(editing.nextFireAt)
                + " " + formatRelative(editing.nextFireAt));
        } else {
            detailNext.setText("paused".equals(editing.status()) ? "已暂停" : "已结束");
        }
        if (!editing.lastError.isEmpty()) {
            detailNext.setText(detailNext.getText() + "\n上次运行失败：" + editing.lastError);
        }
    }

    private void updatePauseButton() {
        if (editing == null) {
            pause.setVisibility(View.GONE);
            return;
        }
        boolean active = "active".equals(editing.status());
        pause.setImageResource(active ? R.drawable.ic_dsh_pause_outline : R.drawable.ic_dsh_play_outline);
        pause.setContentDescription(active ? "暂停任务" : "恢复任务");
        boolean enabled = !"ended".equals(editing.status());
        pause.setEnabled(enabled);
        pause.setAlpha(enabled ? 1f : 0.4f);
    }

    private void bindForm() {
        if (valueTarget == null) return;
        valueTarget.setText("new_once".equals(target) ? "新建会话并复用" : "每次新建会话");
        valueWorkspace.setText(workspace.isEmpty() ? "默认工作区" : workspace);
        valueRepeat.setText(REPEAT_LABELS[repeatIndex(repeat)]);
        intervalValue.setText(String.valueOf(interval));
        monthDayValue.setText(String.valueOf(monthDay));
        valueDate.setText(String.format(Locale.CHINA, "%04d/%02d/%02d",
            when.get(Calendar.YEAR), when.get(Calendar.MONTH) + 1, when.get(Calendar.DAY_OF_MONTH)));
        valueTime.setText(String.format(Locale.CHINA, "%02d:%02d:%02d",
            when.get(Calendar.HOUR_OF_DAY), when.get(Calendar.MINUTE), when.get(Calendar.SECOND)));
        valueTimezone.setText(zoneLabel(zone));
        applyRepeatVisibility();
        failure.setVisibility(View.GONE);
        refreshFooter();
    }

    private void applyRepeatVisibility() {
        boolean once = repeat == FREQ_ONCE;
        boolean timed = repeat != FREQ_MINUTELY && repeat != FREQ_HOURLY;
        boolean monthly = repeat == FREQ_MONTHLY;
        rowInterval.setVisibility(once ? View.GONE : View.VISIBLE);
        dividerInterval.setVisibility(once ? View.GONE : View.VISIBLE);
        rowMonthDay.setVisibility(monthly ? View.VISIBLE : View.GONE);
        dividerMonthDay.setVisibility(monthly ? View.VISIBLE : View.GONE);
        rowDate.setVisibility(once ? View.VISIBLE : View.GONE);
        dividerDate.setVisibility(once ? View.VISIBLE : View.GONE);
        rowTime.setVisibility(timed ? View.VISIBLE : View.GONE);
        dividerTime.setVisibility(timed ? View.VISIBLE : View.GONE);
    }

    private String signature() {
        return inputName.getText().toString() + "\n"
            + inputPrompt.getText().toString() + "\n"
            + target + "\n" + workspace + "\n"
            + repeat + "\n" + interval + "\n" + monthDay + "\n"
            + when.getTimeInMillis() + "\n" + zone;
    }

    private boolean dirty() {
        if (creating) return !signature().equals(initialSignature);
        return !signature().equals(baseline);
    }

    private void refreshFooter() {
        if (footerSave == null) return;
        boolean dirty = dirty();
        boolean valid = !inputName.getText().toString().trim().isEmpty()
            && !inputPrompt.getText().toString().trim().isEmpty();
        boolean enabled = (creating || dirty) && valid;
        footerSave.setEnabled(enabled);
        footerSave.setAlpha(enabled ? 1f : 0.4f);
        footerNotice.setText(dirty ? "有未保存的修改" : "");
        boolean cancel = creating || dirty;
        footerCancel.setEnabled(cancel);
        footerCancel.setAlpha(cancel ? 1f : 0.4f);
    }

    // ── 详情表单交互 ────────────────────────────────────────────────────────

    private void showTargetMenu() {
        String[] items = {
            "新建会话并复用",
            "每次新建会话"
        };
        showPopup(detail.findViewById(R.id.kilux_schedule_row_target), items, null,
            "new_once".equals(target) ? 0 : 1, 220, which -> {
                target = which == 0 ? "new_once" : "new";
                bindForm();
            });
    }

    private void showWorkspaceMenu() {
        showPopup(detail.findViewById(R.id.kilux_schedule_row_workspace),
            new String[] {"默认工作区"}, null, 0, 220, which -> {
                workspace = "";
                bindForm();
            });
    }

    private void showRepeatMenu() {
        showPopup(detail.findViewById(R.id.kilux_schedule_row_repeat), REPEAT_LABELS, null,
            repeatIndex(repeat), 220, which -> {
                repeat = REPEAT_FREQ[which];
                interval = 1;
                bindForm();
            });
    }

    private int repeatIndex(int freq) {
        for (int index = 0; index < REPEAT_FREQ.length; index += 1) {
            if (REPEAT_FREQ[index] == freq) return index;
        }
        return REPEAT_LABELS.length - 1;
    }

    private void changeInterval(int delta) {
        int max;
        switch (repeat) {
            case FREQ_MINUTELY:
                max = 1440;
                break;
            case FREQ_HOURLY:
                max = 168;
                break;
            case FREQ_DAILY:
                max = 365;
                break;
            case FREQ_MONTHLY:
                max = 120;
                break;
            default:
                max = 52;
                break;
        }
        interval = Math.max(1, Math.min(max, interval + delta));
        bindForm();
    }

    private void changeMonthDay(int delta) {
        monthDay = Math.max(1, Math.min(31, monthDay + delta));
        bindForm();
    }

    private void pickDate() {
        new DatePickerDialog(this, (view, year, month, day) -> {
            when.set(Calendar.YEAR, year);
            when.set(Calendar.MONTH, month);
            when.set(Calendar.DAY_OF_MONTH, day);
            bindForm();
        }, when.get(Calendar.YEAR), when.get(Calendar.MONTH), when.get(Calendar.DAY_OF_MONTH)).show();
    }

    private void pickTime() {
        new TimePickerDialog(this, (view, hour, minute) -> {
            when.set(Calendar.HOUR_OF_DAY, hour);
            when.set(Calendar.MINUTE, minute);
            when.set(Calendar.SECOND, 0);
            bindForm();
        }, when.get(Calendar.HOUR_OF_DAY), when.get(Calendar.MINUTE),
            DateFormat.is24HourFormat(this)).show();
    }

    private void explainTimezone() {
        pickTimezone();
    }

    private static final class ZoneOption {
        String id;
        final String label;
        final int offset;
        /** 同显示名下的全部 IANA id，搜索时任何一个命中都算。 */
        final List<String> ids = new ArrayList<>();

        ZoneOption(String id, String label, int offset) {
            this.id = id;
            this.label = label;
            this.offset = offset;
            this.ids.add(id);
        }
    }

    /** 时区选择：可搜索的 IANA 列表；选中后保持墙钟日期时间，只换时区。 */
    private void pickTimezone() {
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.kilux_bg_dialog);
        int pad = dp(16);
        card.setPadding(pad, dp(12), pad, dp(4));

        TextView title = new TextView(this);
        title.setText("时区");
        title.setTextSize(16);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setTextColor(getColor(R.color.kilux_text));
        card.addView(title);

        EditText filter = new EditText(this);
        filter.setHint("搜索 UTC 偏移、时区标识或城市");
        filter.setSingleLine(true);
        filter.setTextSize(14);
        filter.setTextColor(getColor(R.color.kilux_text));
        filter.setHintTextColor(getColor(R.color.kilux_tertiary));
        filter.setBackgroundResource(R.drawable.kilux_bg_field);
        filter.setPadding(dp(10), 0, dp(10), 0);
        LinearLayout.LayoutParams filterParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(36));
        filterParams.topMargin = dp(10);
        card.addView(filter, filterParams);

        final List<ZoneOption> all = new ArrayList<>();
        List<ZoneOption> cached = zoneCache;
        if (cached != null) all.addAll(cached);
        final List<ZoneOption> shown = new ArrayList<>(all);
        final List<String> labels = new ArrayList<>();
        for (ZoneOption option : shown) labels.add(option.label);

        android.widget.ListView listView = new android.widget.ListView(this);
        LinearLayout.LayoutParams listParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(360));
        listParams.topMargin = dp(8);
        card.addView(listView, listParams);
        listView.setDivider(new ColorDrawable(getColor(R.color.kilux_border_l3)));
        listView.setDividerHeight(1);
        listView.setBackgroundColor(Color.TRANSPARENT);

        final TextView loading = new TextView(this);
        loading.setText("正在加载时区…");
        loading.setTextSize(13);
        loading.setTextColor(getColor(R.color.kilux_tertiary));
        loading.setPadding(0, dp(8), 0, dp(8));
        loading.setVisibility(all.isEmpty() ? View.VISIBLE : View.GONE);
        card.addView(loading, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final ArrayAdapter<String> adapter = new ArrayAdapter<String>(
            this, android.R.layout.simple_list_item_1, labels) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView view = (TextView) super.getView(position, convertView, parent);
                view.setTextSize(14);
                view.setTextColor(getColor(R.color.kilux_text));
                view.setSingleLine(true);
                view.setEllipsize(android.text.TextUtils.TruncateAt.END);
                view.setPadding(dp(12), dp(10), dp(12), dp(10));
                boolean selected = position < shown.size() && shown.get(position).id.equals(zone);
                view.setBackgroundColor(selected ? getColor(R.color.kilux_row_active) : Color.TRANSPARENT);
                return view;
            }
        };
        listView.setAdapter(adapter);

        final Runnable applyFilter = () -> {
            String needle = filter.getText().toString().trim().toLowerCase(Locale.ROOT);
            shown.clear();
            labels.clear();
            for (ZoneOption option : all) {
                boolean match = needle.isEmpty() || option.label.toLowerCase(Locale.ROOT).contains(needle);
                if (!match) {
                    for (String id : option.ids) {
                        if (id.toLowerCase(Locale.ROOT).contains(needle)) {
                            match = true;
                            break;
                        }
                    }
                }
                if (match) {
                    shown.add(option);
                    labels.add(option.label);
                }
            }
            adapter.notifyDataSetChanged();
        };

        filter.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                applyFilter.run();
            }
        });

        TextView cancel = new TextView(this);
        cancel.setText("取消");
        cancel.setTextSize(14);
        cancel.setTextColor(getColor(R.color.kilux_text));
        cancel.setGravity(android.view.Gravity.END);
        cancel.setPadding(dp(12), dp(12), dp(12), dp(12));
        cancel.setOnClickListener(view -> dialog.dismiss());
        card.addView(cancel);

        listView.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= shown.size()) return;
            ZoneOption option = shown.get(position);
            // 同一显示名下可能有多个 IANA id；搜索词点名哪个就用哪个（例如 London 而不是 Africa/Abidjan）。
            String selectedId = option.id;
            String needle = filter.getText().toString().trim().toLowerCase(Locale.ROOT);
            if (!needle.isEmpty()) {
                for (String alias : option.ids) {
                    if (alias.toLowerCase(Locale.ROOT).contains(needle)) {
                        selectedId = alias;
                        break;
                    }
                }
            }
            selectZone(selectedId);
            dialog.dismiss();
        });

        dialog.setContentView(card);
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.6f);
        }
        dialog.show();
        if (window != null) {
            int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.9f);
            window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        if (all.isEmpty()) {
            new Thread(() -> {
                List<ZoneOption> built = buildZoneOptions();
                zoneCache = built;
                runOnUiThread(() -> {
                    all.addAll(built);
                    loading.setVisibility(View.GONE);
                    applyFilter.run();
                });
            }, "kilux-zones-dialog").start();
        }
    }

    /** 换时区但保留用户看到的墙钟日期时间；`DTSTART` 在保存时按新时区换算。 */
    private void selectZone(String id) {
        int year = when.get(Calendar.YEAR);
        int month = when.get(Calendar.MONTH);
        int day = when.get(Calendar.DAY_OF_MONTH);
        int hour = when.get(Calendar.HOUR_OF_DAY);
        int minute = when.get(Calendar.MINUTE);
        int second = when.get(Calendar.SECOND);
        zone = id;
        when = newCalendar();
        when.set(year, month, day, hour, minute, second);
        when.set(Calendar.MILLISECOND, 0);
        bindForm();
    }

    private void selectDetailTab(String tab) {
        detailTab = tab;
        boolean rule = "rule".equals(tab);
        form.setVisibility(rule ? View.VISIBLE : View.GONE);
        records.setVisibility(rule ? View.GONE : View.VISIBLE);
        int accent = getColor(R.color.kilux_send);
        int tertiary = getColor(R.color.kilux_tertiary);
        tabRule.setTextColor(rule ? accent : tertiary);
        tabRecords.setTextColor(rule ? tertiary : accent);
        tabRuleUnderline.setVisibility(rule ? View.VISIBLE : View.INVISIBLE);
        tabRecordsUnderline.setVisibility(rule ? View.INVISIBLE : View.VISIBLE);
        if (editing != null) {
            detailHeader.setVisibility(rule ? View.VISIBLE : View.GONE);
        }
        footer.setVisibility(rule || dirty() ? View.VISIBLE : View.GONE);
        if (!rule) bindRecords();
    }

    private void bindRecords() {
        recordsList.removeAllViews();
        if (editing == null) return;
        List<KiluxClient.ScheduleRecord> items = editing.records;
        recordsEmpty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
        recordsNote.setText("每个任务最多保留最近 20 条运行记录。");
        for (int index = items.size() - 1; index >= 0; index -= 1) {
            KiluxClient.ScheduleRecord record = items.get(index);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(12), 0, dp(12));

            ImageView glyph = new ImageView(this);
            glyph.setImageResource(R.drawable.ic_dsh_alarm_clock_outline);
            glyph.setColorFilter(getColor(R.color.kilux_tertiary));
            row.addView(glyph, new LinearLayout.LayoutParams(dp(16), dp(16)));

            LinearLayout text = new LinearLayout(this);
            text.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams textParams =
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            textParams.setMarginStart(dp(12));
            row.addView(text, textParams);

            TextView time = new TextView(this);
            time.setText(formatAbsolute(record.time) + "  " + formatRelative(record.time));
            time.setTextColor(getColor(R.color.kilux_text));
            time.setTextSize(14);
            text.addView(time);

            TextView state = new TextView(this);
            state.setText(record.ok ? "运行成功" : "运行失败");
            state.setTextColor(getColor(record.ok ? R.color.kilux_state_green : R.color.kilux_error));
            state.setTextSize(12);
            text.addView(state);

            if (!record.sessionId.isEmpty()) {
                TextView open = new TextView(this);
                open.setText("打开会话");
                open.setTextColor(getColor(R.color.kilux_send));
                open.setTextSize(13);
                open.setPadding(dp(8), dp(8), 0, dp(8));
                open.setOnClickListener(view -> openSession(record.sessionId));
                row.addView(open);
            }
            recordsList.addView(row);
        }
    }

    private void openSession(String sessionId) {
        Intent intent = new Intent(this, KiluxAgentActivity.class);
        intent.putExtra("kilux_session", sessionId);
        startActivity(intent);
    }

    private void togglePause() {
        if (editing == null) return;
        String status = editing.status();
        if ("ended".equals(status)) return;
        final boolean enable = !"active".equals(status);
        pause.setEnabled(false);
        client.updateSchedule(editing.id, null, null, null, enable,
            null, null, null, new KiluxClient.Callback<KiluxClient.ScheduleInfo>() {
                @Override
                public void onResult(KiluxClient.ScheduleInfo value) {
                    pause.setEnabled(true);
                    editing = value;
                    bindDetailHeader();
                    updatePauseButton();
                    load();
                }

                @Override
                public void onError(String message) {
                    pause.setEnabled(true);
                    toast(enable ? "恢复任务失败：" + message : "暂停任务失败：" + message);
                }
            });
    }

    private void showTaskMenu(View anchor) {
        if (editing == null) return;
        showPopup(anchor,
            new String[] {"立即执行", "删除任务"},
            new int[] {R.drawable.ic_dsh_play_outline, R.drawable.ic_dsh_trash},
            -1, 210, which -> {
                if (which == 0) {
                    runNow();
                } else {
                    confirmDelete();
                }
            });
    }

    private void runNow() {
        if (editing == null) return;
        final String id = editing.id;
        client.runSchedule(id, new KiluxClient.Callback<String>() {
            @Override
            public void onResult(String sessionId) {
                toast("已立即执行");
                load();
            }

            @Override
            public void onError(String message) {
                toast("无法将任务加入队列：" + message);
            }
        });
    }

    private void confirmDelete() {
        if (editing == null) return;
        final KiluxClient.ScheduleInfo item = editing;
        showRounded(new AlertDialog.Builder(this)
            .setTitle("删除此任务？")
            .setMessage("任务将停止触发，并连同其已保存的任务运行记录一并删除。原会话及其消息仍然保留；已排队的消息不会被撤回。")
            .setNegativeButton("取消", null)
            .setPositiveButton("确认删除", (dialog, which) -> {
                client.deleteSchedule(item.id, new KiluxClient.Callback<Void>() {
                    @Override
                    public void onResult(Void value) {
                        toast("任务已删除");
                        closeDetail();
                        load();
                    }

                    @Override
                    public void onError(String message) {
                        toast("无法删除任务：" + message);
                    }
                });
            })
            );
    }

    private void save() {
        if (!footerSave.isEnabled()) return;
        String title = inputName.getText().toString().trim();
        String prompt = inputPrompt.getText().toString().trim();
        if (title.isEmpty() || prompt.isEmpty()) {
            showFailure("请填写任务名称和内容");
            return;
        }
        if (repeat == FREQ_ONCE && when.getTimeInMillis() <= System.currentTimeMillis()) {
            showFailure("请选择未来的运行时间");
            return;
        }
        String rrule = buildRule();
        footerSave.setEnabled(false);
        footerSave.setAlpha(0.4f);
        if (creating) {
            client.createSchedule(title, prompt, rrule, true, zone, target, workspace,
                new KiluxClient.Callback<KiluxClient.ScheduleInfo>() {
                    @Override
                    public void onResult(KiluxClient.ScheduleInfo value) {
                        toast("已创建任务");
                        filter = FILTER_ALL;
                        render();
                        load();
                        openEdit(value);
                    }

                    @Override
                    public void onError(String message) {
                        showFailure("无法创建任务，已保留填写内容，请重试：" + message);
                        refreshFooter();
                    }
                });
            return;
        }
        final KiluxClient.ScheduleInfo item = editing;
        if (item == null) return;
        client.updateSchedule(item.id, title, prompt, rrule, null, zone, target, workspace,
            new KiluxClient.Callback<KiluxClient.ScheduleInfo>() {
                @Override
                public void onResult(KiluxClient.ScheduleInfo value) {
                    toast("已保存");
                    editing = value;
                    bindDetailHeader();
                    updatePauseButton();
                    bindForm();
                    baseline = signature();
                    refreshFooter();
                    load();
                }

                @Override
                public void onError(String message) {
                    showFailure("无法保存，已保留修改，请重试：" + message);
                    refreshFooter();
                }
            });
    }

    private void showFailure(String text) {
        failure.setText(text);
        failure.setVisibility(View.VISIBLE);
    }

    // ── 规则解析与格式化 ────────────────────────────────────────────────────

    private static final class RuleParts {
        int freq = FREQ_ONCE;
        int interval = 1;
        int monthDay;
        long start = System.currentTimeMillis();
    }

    private static RuleParts parseRule(String rrule) {
        RuleParts parts = new RuleParts();
        for (String field : rrule.split(";")) {
            int eq = field.indexOf('=');
            if (eq <= 0) continue;
            String key = field.substring(0, eq).trim().toUpperCase(Locale.ROOT);
            String value = field.substring(eq + 1).trim();
            try {
                switch (key) {
                    case "FREQ":
                        parts.freq = freqFromName(value);
                        break;
                    case "INTERVAL":
                        parts.interval = Math.max(1, Integer.parseInt(value));
                        break;
                    case "DTSTART":
                        parts.start = Long.parseLong(value);
                        break;
                    case "BYMONTHDAY":
                        parts.monthDay = Integer.parseInt(value);
                        break;
                    default:
                        break;
                }
            } catch (NumberFormatException ignored) {
                // 内核写回的规则一定可解析；这里对坏值保持默认，不让页面崩。
            }
        }
        return parts;
    }

    private static int freqFromName(String name) {
        for (int index = 0; index < FREQ_NAMES.length; index += 1) {
            if (FREQ_NAMES[index].equalsIgnoreCase(name)) return index;
        }
        return FREQ_ONCE;
    }

    private String buildRule() {
        int step = repeat == FREQ_ONCE ? 1 : interval;
        if (repeat == FREQ_MONTHLY) {
            Calendar at = newCalendar();
            at.set(Calendar.DAY_OF_MONTH, 1);
            at.set(Calendar.HOUR_OF_DAY, when.get(Calendar.HOUR_OF_DAY));
            at.set(Calendar.MINUTE, when.get(Calendar.MINUTE));
            at.set(Calendar.SECOND, when.get(Calendar.SECOND));
            at.set(Calendar.MILLISECOND, 0);
            int day = Math.min(monthDay, at.getActualMaximum(Calendar.DAY_OF_MONTH));
            at.set(Calendar.DAY_OF_MONTH, day);
            return "FREQ=MONTHLY;INTERVAL=" + step + ";BYMONTHDAY=" + monthDay
                + ";DTSTART=" + at.getTimeInMillis();
        }
        long start;
        if (repeat == FREQ_MINUTELY || repeat == FREQ_HOURLY) {
            Calendar now = newCalendar();
            now.set(Calendar.SECOND, 0);
            now.set(Calendar.MILLISECOND, 0);
            start = now.getTimeInMillis();
        } else {
            start = when.getTimeInMillis();
        }
        return "FREQ=" + FREQ_NAMES[repeat] + ";INTERVAL=" + step + ";DTSTART=" + start;
    }

    private String freqLabel(KiluxClient.ScheduleInfo item) {
        RuleParts parts = parseRule(item.rrule);
        TimeZone zone = item.timeZone.isEmpty()
            ? TimeZone.getDefault() : TimeZone.getTimeZone(item.timeZone);
        Calendar at = Calendar.getInstance(zone, Locale.CHINA);
        at.setTimeInMillis(parts.start);
        String time = String.format(Locale.CHINA, "%02d:%02d",
            at.get(Calendar.HOUR_OF_DAY), at.get(Calendar.MINUTE));
        int isoWeekday = ((at.get(Calendar.DAY_OF_WEEK) + 5) % 7) + 1;
        String weekday = WEEKDAY_NAMES[isoWeekday - 1];
        String label;
        switch (parts.freq) {
            case FREQ_MINUTELY:
                label = parts.interval == 1 ? "每分钟" : "每 " + parts.interval + " 分钟";
                break;
            case FREQ_HOURLY:
                label = parts.interval == 1 ? "每小时" : "每 " + parts.interval + " 小时";
                break;
            case FREQ_DAILY:
                label = parts.interval == 1 ? "每天 " + time : "每 " + parts.interval + " 天 " + time;
                break;
            case FREQ_WEEKLY:
                label = parts.interval == 1
                    ? "每周" + weekday + " " + time
                    : "每 " + parts.interval + " 周的" + weekday + " " + time;
                break;
            case FREQ_WEEKDAYS:
                label = parts.interval == 1
                    ? "周一至周五 " + time
                    : "每 " + parts.interval + " 周的周一至周五 " + time;
                break;
            case FREQ_MONTHLY: {
                int day = parts.monthDay != 0 ? parts.monthDay : at.get(Calendar.DAY_OF_MONTH);
                label = (parts.interval == 1 ? "每月 " : "每 " + parts.interval + " 个月的 ")
                    + day + " 日 " + time;
                break;
            }
            default:
                label = "仅一次";
                break;
        }
        if (!item.timeZone.isEmpty() && !item.timeZone.equals(TimeZone.getDefault().getID())) {
            label += "（" + item.timeZone + "）";
        }
        return label;
    }

    private String metaText(KiluxClient.ScheduleInfo item) {
        StringBuilder text = new StringBuilder();
        String status = item.status();
        if (!"active".equals(status)) {
            text.append("paused".equals(status) ? "已暂停" : "已结束").append(" · ");
        }
        text.append(freqLabel(item));
        if ("active".equals(status)) {
            text.append(" · 下次计划时间：").append(formatAbsolute(item.nextFireAt))
                .append(" ").append(formatRelative(item.nextFireAt));
        }
        return text.toString();
    }

    private String formatAbsolute(long ms) {
        Calendar now = Calendar.getInstance();
        Calendar at = Calendar.getInstance();
        at.setTimeInMillis(ms);
        String hm = String.format(Locale.CHINA, "%02d:%02d",
            at.get(Calendar.HOUR_OF_DAY), at.get(Calendar.MINUTE));
        long dayDiff = dayIndex(at) - dayIndex(now);
        if (dayDiff == 0) return "今天 " + hm;
        if (dayDiff == 1) return "明天 " + hm;
        if (dayDiff == -1) return "昨天 " + hm;
        if (at.get(Calendar.YEAR) == now.get(Calendar.YEAR)) {
            return (at.get(Calendar.MONTH) + 1) + "月" + at.get(Calendar.DAY_OF_MONTH) + "日 " + hm;
        }
        return at.get(Calendar.YEAR) + "年" + (at.get(Calendar.MONTH) + 1) + "月"
            + at.get(Calendar.DAY_OF_MONTH) + "日 " + hm;
    }

    private static long dayIndex(Calendar value) {
        return Math.floorDiv(value.getTimeInMillis() + value.getTimeZone().getOffset(
            value.getTimeInMillis()), DAY_MS);
    }

    private String formatRelative(long ms) {
        long diff = ms - System.currentTimeMillis();
        if (Math.abs(diff) < MINUTE_MS) return "现在到期";
        long magnitude = Math.abs(diff);
        String value;
        if (magnitude >= DAY_MS) {
            value = (magnitude / DAY_MS) + " 天";
        } else if (magnitude >= HOUR_MS) {
            value = (magnitude / HOUR_MS) + " 小时";
        } else {
            value = (magnitude / MINUTE_MS) + " 分钟";
        }
        return diff > 0 ? value + "后" : "已逾期 " + value;
    }

    private String zoneLabel(String id) {
        TimeZone timeZone = TimeZone.getTimeZone(id);
        long now = System.currentTimeMillis();
        int offset = timeZone.getOffset(now);
        int totalMinutes = Math.abs(offset) / 60_000;
        String sign = offset < 0 ? "-" : "+";
        String offsetText = String.format(Locale.ROOT, "UTC%s%02d:%02d",
            sign, totalMinutes / 60, totalMinutes % 60);
        String name = timeZone.getDisplayName(false, TimeZone.LONG, Locale.SIMPLIFIED_CHINESE);
        boolean system = id.equals(TimeZone.getDefault().getID());
        return offsetText + " · " + name + (system ? "（系统）" : "");
    }

    /** 弹窗统一换成 16dp 圆角页面底；系统默认的直角弹窗和 DSH 的 Modal 差得太远。 */
    private void showRounded(AlertDialog.Builder builder) {
        AlertDialog dialog = builder.create();
        dialog.setOnShowListener(shown -> {
            android.view.Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(getDrawable(R.drawable.kilux_bg_dialog));
            }
        });
        dialog.show();
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    // ── 列表适配器 ──────────────────────────────────────────────────────────

    private final class ScheduleAdapter extends RecyclerView.Adapter<ScheduleHolder> {
        @Override
        public ScheduleHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_schedule, parent, false);
            return new ScheduleHolder(view);
        }

        @Override
        public void onBindViewHolder(ScheduleHolder holder, int position) {
            KiluxClient.ScheduleInfo item = rows.get(position);
            holder.title.setText(item.title);
            holder.meta.setText(metaText(item));
            boolean ended = "ended".equals(item.status());
            holder.title.setTextColor(getColor(ended ? R.color.kilux_tertiary : R.color.kilux_text));
            holder.meta.setTextColor(getColor(ended ? R.color.kilux_tertiary : R.color.kilux_tertiary));
            holder.itemView.setAlpha(ended ? 0.72f : 1f);
            holder.itemView.setOnClickListener(view -> openEdit(item));
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }
    }

    private static final class ScheduleHolder extends RecyclerView.ViewHolder {
        final TextView title;
        final TextView meta;

        ScheduleHolder(View view) {
            super(view);
            title = view.findViewById(R.id.kilux_schedule_row_title);
            meta = view.findViewById(R.id.kilux_schedule_row_meta);
        }
    }
}
