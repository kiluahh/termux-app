package com.termux.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.termux.R;
import com.termux.app.activities.FileManagerActivity;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.TermuxConstants.TERMUX_APP.TERMUX_SERVICE;

import org.json.JSONObject;

import java.io.File;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

/**
 * Kilux 主界面：原生视图实现的对话界面，视觉数值取自 DSH 的 CSS，不加载任何网页。
 *
 * <p>数据来自本机 kilux-agent（JSON + SSE）：一轮 = 用户气泡 + 过程头（深度求索中… → 已完成·用时 N 秒）
 * + 工具行 + 助手正文；权限在输入卡上方，审批卡在输入卡之上。
 */
public class KiluxAgentActivity extends AppCompatActivity
    implements KiluxChatAdapter.Listener, KiluxChatAdapter.BranchHandler {

    private static final String LOG_TAG = "KiluxAgentActivity";
    private static final int AGENT_PORT = 7878;

    private KiluxClient client = new KiluxClient();
    private final List<ChatItem> items = new ArrayList<>();

    private KiluxChatAdapter adapter;
    private RecyclerView transcript;
    /** 浮在转录上的输入/审批栈；给它让出底部空间，文字才能从圆角外露出来。 */
    private View bottomStack;
    private EditText input;
    private ImageButton send;
    private ImageButton stop;
    private View terminalSplash;
    private ImageView terminalSplashIcon;
    private boolean stopMode;
    private boolean stopRequested;
    private boolean kernelRestarting;
    private boolean applyingPendingDeepSeekKey;
    private String lastCollapseMode;
    private final android.os.Handler kernelWatch =
        new android.os.Handler(android.os.Looper.getMainLooper());
    private static final int REQUEST_WORKSPACE_TREE = 4711;
    private LinearLayout permissionChip;
    private TextView permissionLabel;
    private ImageView permissionIcon;
    private LinearLayout presetChip;
    private TextView presetName;
    private String agentPresetId = "";
    private String agentPresetTitle = "";
    private final java.util.LinkedHashSet<String> knownWorkspaces = new java.util.LinkedHashSet<>();
    private String currentWorkspace = "";
    private TextView contextChip;
    private View modelChip;
    private boolean wideScreen;
    private KiluxClient.RuntimeConfig runtime = new KiluxClient.RuntimeConfig();
    private TextView statsText;
    private View statsRow;
    private KiluxRingView contextRing;

    private LinearLayout approvalBox;
    private TextView approvalReason;
    private View emptyHint;
    private View heroWordmark;
    private String approvalId;

    private KiluxSessionAdapter sessionAdapter;
    private int sidebarGroup = KiluxViewOptionsMenu.GROUP_WORKSPACE;
    private int sidebarOrder = KiluxViewOptionsMenu.ORDER_UPDATED;
    private int sidebarArchive = KiluxViewOptionsMenu.ARCHIVE_HIDE;
    private EditText search;
    private View searchBox;
    private String sessionFilter = ";";
    private androidx.drawerlayout.widget.DrawerLayout drawerLayout;

    private String session = "";
    /** 初次回放期间不逐条滚动/布局；收到 replay_end 后一次性显示并跳到底部。 */
    private boolean replayingSession;
    /** 每次打开会话递增；旧 SSE 流的回调不能影响新会话。 */
    private int streamGeneration;
    /** 当前页之前的历史游标；0 表示已经到会话开头。 */
    private long historyBefore;
    private boolean historyHasMore;
    private boolean historyLoading;
    private boolean historyError;
    /** 跟随状态、尾部滚动、内容身份锚点；只在触摸时退出跟随。 */
    private KiluxScrollController scroll;
    /** 阅读中浮在输入卡上方的「回到底部」（DSH 的 toBottom）。 */
    private View jumpBottom;
    /** 每个会话上次看到的第一个可见行；-1 表示当时在底部（DSH 的 chatScroll 记忆）。 */
    private final java.util.Map<String, Integer> scrollMemory = new java.util.HashMap<>();
    /** 一轮的流式状态机（DSH 的 event-projection + partial assistant / running tool）。 */
    private KiluxTurnStream stream;
    /** 流式行的节流重绘时钟（DSH 的 batch publication）。 */
    private final android.os.Handler streamTickHandler =
        new android.os.Handler(android.os.Looper.getMainLooper());
    /** 固定在输入卡上方的运行指示（DSH 的 RunningStatus）；不进转录列表，避免被流式内容顶动。 */
    private View runningStatus;
    private TextView runningText;
    /** 这一轮的开始时间；运行行每秒按它刷新用时。 */
    private long runningStartedAt;
    private static final long RUNNING_TICK_MS = 1000;
    private final android.os.Handler runningTickHandler =
        new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable runningTick = new Runnable() {
        @Override
        public void run() {
            if (runningStatus == null || runningStatus.getVisibility() != View.VISIBLE) return;
            long seconds = Math.max(1, (System.currentTimeMillis() - runningStartedAt) / 1000);
            runningText.setText("深度求索中，用时 " + seconds + "秒 ···");
            runningTickHandler.postDelayed(this, RUNNING_TICK_MS);
        }
    };
    private KiluxClient.Permission permission;
    private int bootAttempts;
    /** 当前轮是否在跑；插话/排队都看它（只是当前会话的快照）。 */
    private boolean turnRunning;
    /** 服务端仍在跑的会话；多开时每个会话各自排队，互不影响。 */
    private final java.util.Set<String> runningSessions = new java.util.HashSet<>();
    /** 每个会话自己的排队输入；切会话不能把 A 的队列发到 B。 */
    private final java.util.Map<String, java.util.ArrayDeque<String>> queuedBySession =
        new java.util.HashMap<>();
    private static final int REQUEST_ATTACH = 41;
    /** 已选、尚未发送的文件；内容由内核在拼请求时读取。 */
    private final List<KiluxClient.Attachment> pendingAttachments = new ArrayList<>();
    private View attachmentScroll;
    private LinearLayout attachmentStrip;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        KiluxTheme.apply(this);
        super.onCreate(savedInstanceState);
        if (!KiluxOnboardingStore.isDone(this)) {
            startActivity(new Intent(this, KiluxOnboardingActivity.class)
                .putExtra(KiluxOnboardingActivity.EXTRA_FIRST_RUN, true));
            finish();
            return;
        }
        KiluxIconRotation.syncAndSchedule(this);
        setContentView(R.layout.activity_kilux_agent);
        terminalSplash = findViewById(R.id.kilux_terminal_splash);
        terminalSplashIcon = findViewById(R.id.kilux_terminal_splash_icon);
        // The cover must consume taps while it is visible.
        terminalSplash.setOnClickListener(view -> { });

        drawerLayout = findViewById(R.id.kilux_drawer);
        // 内核刚启动时首刷可能失败；每次拉开侧栏都重新拉一次会话列表。
        drawerLayout.addDrawerListener(new androidx.drawerlayout.widget.DrawerLayout.SimpleDrawerListener() {
            @Override
            public void onDrawerOpened(android.view.View drawerView) {
                refreshSessions();
            }

        });
        drawerLayout.setDrawerLockMode(androidx.drawerlayout.widget.DrawerLayout.LOCK_MODE_UNLOCKED);
        transcript = findViewById(R.id.kilux_transcript);
        emptyHint = findViewById(R.id.kilux_empty);
        heroWordmark = findViewById(R.id.kilux_hero_wordmark);
        // 新会话首屏：“Kilux”字样的底边压在黄金分割线上（从屏幕底部量的 61.8%）。
        emptyHint.addOnLayoutChangeListener((view, left, top, right, bottom,
                                             oldLeft, oldTop, oldRight, oldBottom) -> placeHero());
        emptyHint.post(this::placeHero);
        bottomStack = findViewById(R.id.kilux_bottom_stack);
        runningStatus = findViewById(R.id.kilux_running_status);
        runningText = findViewById(R.id.kilux_running_text);
        jumpBottom = findViewById(R.id.kilux_jump_bottom);
        final int transcriptBaseBottom = transcript.getPaddingBottom();
        bottomStack.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop,
                                               oldRight, oldBottom) -> {
            int desired = (bottom - top) + transcriptBaseBottom;
            if (transcript.getPaddingBottom() == desired) return;
            transcript.setPadding(transcript.getPaddingLeft(), transcript.getPaddingTop(),
                transcript.getPaddingRight(), desired);
            if (jumpBottom != null) {
                android.widget.FrameLayout.LayoutParams params =
                    (android.widget.FrameLayout.LayoutParams) jumpBottom.getLayoutParams();
                int margin = (bottom - top)
                    + Math.round(16 * getResources().getDisplayMetrics().density);
                if (params.bottomMargin != margin) {
                    params.bottomMargin = margin;
                    jumpBottom.setLayoutParams(params);
                }
            }
            if (scroll != null && scroll.isFollowing()) scroll.scrollToTail();
        });
        input = findViewById(R.id.kilux_input);
        attachmentScroll = findViewById(R.id.kilux_attachments_scroll);
        attachmentStrip = findViewById(R.id.kilux_attachments);
        send = findViewById(R.id.kilux_send);
        permissionChip = findViewById(R.id.kilux_permission);
        permissionLabel = findViewById(R.id.kilux_permission_label);
        permissionIcon = findViewById(R.id.kilux_permission_icon);
        presetChip = findViewById(R.id.kilux_hero_preset);
        presetName = findViewById(R.id.kilux_hero_preset_name);
        presetChip.setVisibility(View.GONE);
        presetChip.setOnClickListener(view -> pickAgentPreset());
        // 窄屏时权限只留图标（DSH 的 PermissionSelect 容器查询行为）。
        wideScreen = getResources().getConfiguration().screenWidthDp >= 480;
        permissionLabel.setVisibility(wideScreen ? View.VISIBLE : View.GONE);
        contextChip = findViewById(R.id.kilux_context);
        modelChip = findViewById(R.id.kilux_model);
        statsText = findViewById(R.id.kilux_stats);
        statsRow = findViewById(R.id.kilux_stats_row);
        contextRing = findViewById(R.id.kilux_context_ring);
        approvalBox = findViewById(R.id.kilux_approval);
        approvalReason = findViewById(R.id.kilux_approval_reason);

        transcript.setLayoutManager(new LinearLayoutManager(this));
        transcript.setItemAnimator(null);
        adapter = new KiluxChatAdapter(this, this);
        transcript.setAdapter(adapter);
        scroll = new KiluxScrollController(transcript, adapter);
        if (jumpBottom != null) {
            jumpBottom.setOnClickListener(view -> {
                scroll.follow();
                updateJumpBottom();
            });
        }
        // 流式期间每 60ms 就 notify 一次，默认 change 动画会整行淡出淡入 —— 看起来就是闪烁。
        RecyclerView.ItemAnimator animator = transcript.getItemAnimator();
        if (animator instanceof androidx.recyclerview.widget.SimpleItemAnimator) {
            ((androidx.recyclerview.widget.SimpleItemAnimator) animator)
                .setSupportsChangeAnimations(false);
        }
        stream = new KiluxTurnStream(new KiluxTurnStream.Sink() {
            @Override
            public void addRow(ChatItem item) {
                if (item.kind == ChatItem.REASONING && isVerboseTranscript()) {
                    item.expanded = true;
                }
                adapter.add(item);
                scrollToEnd();
            }

            @Override
            public void updateRow(ChatItem item) {
                adapter.notifyItemChanged(item);
            }

            @Override
            public void scrollToTail() {
                scrollToEnd();
            }
        }, new KiluxTurnStream.Poster() {
            @Override
            public void postDelayed(Runnable runnable, long delayMs) {
                streamTickHandler.postDelayed(runnable, delayMs);
            }

            @Override
            public void cancel(Runnable runnable) {
                streamTickHandler.removeCallbacks(runnable);
            }
        });
        transcript.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
                // 只取消排队中的贴底，不因为一次点击就退出跟随。
                scroll.onTouchDown();
            }
            return false;
        });
        transcript.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(RecyclerView view, int state) {
                if (replayingSession || adapter == null) return;
                if (state == RecyclerView.SCROLL_STATE_DRAGGING) {
                    scroll.onUserTouch();
                } else if (state == RecyclerView.SCROLL_STATE_IDLE) {
                    scroll.onScrollIdle();
                }
                updateJumpBottom();
            }

            @Override
            public void onScrolled(RecyclerView view, int dx, int dy) {
                // 跟随意图只由拖拽决定；程序化滚动不在这里改写，只同步按钮可见性。
                updateJumpBottom();
            }
        });

        findViewById(R.id.kilux_menu).setOnClickListener(view -> {
            // 打开侧栏时拉一次会话列表：工作区分组与状态点保持最新。
            refreshSessions();
            drawerLayout.openDrawer(android.view.Gravity.START);
        });
        findViewById(R.id.kilux_new_session).setOnClickListener(view -> {
            drawerLayout.closeDrawers();
            newSession();
        });
        findViewById(R.id.kilux_settings_entry).setOnClickListener(view -> {
            drawerLayout.closeDrawers();
            startActivity(new Intent(this, KiluxSettingsActivity.class));
        });
        // 首屏的工作区胶囊：点开目录选择器换工作区（DSH 的 hero workspace chip）
        findViewById(R.id.kilux_hero_workspace).setOnClickListener(view -> pickWorkspace());
        findViewById(R.id.kilux_reject).setOnClickListener(view -> answerApproval(false));
        findViewById(R.id.kilux_allow).setOnClickListener(view -> answerApproval(true));
        stop = findViewById(R.id.kilux_stop);
        stop.setOnClickListener(view -> cancelTurn());
        send.setOnClickListener(view -> {
            if (stopMode) cancelTurn();
            else submit();
        });
        findViewById(R.id.kilux_attach).setOnClickListener(view ->
            KiluxCommandMenu.show(this, findViewById(R.id.kilux_attach), this::runCommand));
        modelChip.setOnClickListener(view -> showModelMenu());
        permissionChip.setOnClickListener(view -> pickPermission());
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable editable) {
                updateStopButton();
            }
        });

        search = findViewById(R.id.kilux_search);
        searchBox = findViewById(R.id.kilux_search_box);
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable editable) {
                sessionFilter = editable.toString().trim().toLowerCase(java.util.Locale.ROOT);
                sessionAdapter.filter(sessionFilter);
            }
        });
        findViewById(R.id.kilux_add_workspace).setOnClickListener(view -> pickWorkspaceFolder());
        findViewById(R.id.kilux_view_options).setOnClickListener(view ->
            KiluxViewOptionsMenu.show(this, view, sidebarGroup, sidebarOrder, sidebarArchive,
                this::applyViewOption));
        findViewById(R.id.kilux_search_toggle).setOnClickListener(view -> {
            boolean show = searchBox.getVisibility() != View.VISIBLE;
            searchBox.setVisibility(show ? View.VISIBLE : View.GONE);
            if (show) {
                search.requestFocus();
            } else {
                search.setText("");
            }
        });
        findViewById(R.id.kilux_nav_plugins).setOnClickListener(view -> {
            drawerLayout.closeDrawers();
            startActivity(new Intent(this, KiluxPluginsActivity.class));
        });
        findViewById(R.id.kilux_nav_schedule).setOnClickListener(view -> {
            drawerLayout.closeDrawers();
            startActivity(new Intent(this, KiluxScheduleActivity.class));
        });
        findViewById(R.id.kilux_nav_terminal).setOnClickListener(view -> openTerminal());

        RecyclerView sessions = findViewById(R.id.kilux_sessions);
        sessions.setLayoutManager(new LinearLayoutManager(this));
        sessionAdapter = new KiluxSessionAdapter();
        sidebarGroup = readIntPref(KiluxPrefs.SIDEBAR_GROUP, KiluxViewOptionsMenu.GROUP_WORKSPACE);
        sidebarOrder = readIntPref(KiluxPrefs.SIDEBAR_ORDER, KiluxViewOptionsMenu.ORDER_UPDATED);
        sidebarArchive = readIntPref(KiluxPrefs.SIDEBAR_ARCHIVED, KiluxViewOptionsMenu.ARCHIVE_HIDE);
        sessionAdapter.setManualOrder(KiluxPrefs.get(this, KiluxPrefs.SIDEBAR_MANUAL, ""));
        sessionAdapter.setViewOptions(sidebarGroup, sidebarOrder, sidebarArchive);
        sessions.setAdapter(sessionAdapter);
        // 手动排序时支持长按拖动；其它排序模式下长按仍是会话菜单。
        new androidx.recyclerview.widget.ItemTouchHelper(
            new androidx.recyclerview.widget.ItemTouchHelper.SimpleCallback(
                androidx.recyclerview.widget.ItemTouchHelper.UP
                    | androidx.recyclerview.widget.ItemTouchHelper.DOWN, 0) {
                @Override
                public boolean isLongPressDragEnabled() {
                    return sidebarOrder == KiluxViewOptionsMenu.ORDER_MANUAL;
                }

                @Override
                public boolean onMove(RecyclerView recycler, RecyclerView.ViewHolder holder,
                                      RecyclerView.ViewHolder target) {
                    return sessionAdapter.moveRow(holder.getAdapterPosition(),
                        target.getAdapterPosition());
                }

                @Override
                public void onSwiped(RecyclerView.ViewHolder holder, int direction) {
                }
            }).attachToRecyclerView(sessions);

        tintSystemBars();
        TermuxInstaller.setupBootstrapIfNeeded(this, this::startAgent);
        kernelWatch.postDelayed(kernelWatchdog, 5_000);
    }

    /** 系统栏跟着页面底色走：浅色主题白底深字，深色主题黑底浅字。 */
    private void tintSystemBars() {
        android.view.Window window = getWindow();
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS
            | android.view.WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        int page = getColor(R.color.kilux_page);
        boolean dark = androidx.core.graphics.ColorUtils.calculateLuminance(page) < 0.5;
        window.setStatusBarColor(page);
        window.setNavigationBarColor(page);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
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

    /**
     * Agent -> terminal hand-off. The original Termux mark is drawn on black
     * before the activity switch, so the terminal's own starting window can
     * take over without a white flash or a frozen-looking previous screen.
     */
    private void openTerminal() {
        showTerminalSplash();
        Intent intent = new Intent(this, TermuxActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        // Close the drawer only after the click's touch stream has finished.
        // Closing it inside the click leaves DrawerLayout's drag helper holding
        // the pointer, and after returning from Termux it swallows every tap.
        terminalSplash.postDelayed(() -> {
            if (isFinishing() || isDestroyed()) return;
            drawerLayout.closeDrawer(android.view.Gravity.START, false);
            try {
                startActivity(intent);
                overridePendingTransition(0, 0);
            } catch (Exception error) {
                hideTerminalSplash();
                toast("无法打开终端：" + error.getMessage());
            }
        }, 220L);
    }

    private void showTerminalSplash() {
        if (terminalSplash == null) return;
        terminalSplash.animate().cancel();
        terminalSplash.setVisibility(View.VISIBLE);
        terminalSplash.setAlpha(0f);
        terminalSplash.animate().alpha(1f).setDuration(140L).start();
        if (terminalSplashIcon != null) {
            terminalSplashIcon.animate().cancel();
            terminalSplashIcon.setScaleX(0.82f);
            terminalSplashIcon.setScaleY(0.82f);
            terminalSplashIcon.animate().scaleX(1f).scaleY(1f).setDuration(220L).start();
        }
        android.view.Window window = getWindow();
        window.setStatusBarColor(Color.BLACK);
        window.setNavigationBarColor(Color.BLACK);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            View decor = window.getDecorView();
            int flags = decor.getSystemUiVisibility();
            flags &= ~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
            decor.setSystemUiVisibility(flags);
        }
    }

    private void hideTerminalSplash() {
        if (terminalSplash == null || terminalSplash.getVisibility() != View.VISIBLE) return;
        terminalSplash.animate().cancel();
        terminalSplash.setVisibility(View.GONE);
        terminalSplash.setAlpha(1f);
        if (terminalSplashIcon != null) {
            terminalSplashIcon.animate().cancel();
            terminalSplashIcon.setScaleX(1f);
            terminalSplashIcon.setScaleY(1f);
        }
        tintSystemBars();
    }

    // ── 启动 ─────────────────────────────────────────────────────────────────

    private void startAgent() {
        Logger.logInfo(LOG_TAG, "startAgent()");
        if (isFinishing() || isDestroyed()) return;
        Thread bringUp = new Thread(() -> {
            try {
                boolean extracted = KiluxAssets.extract(this) == KiluxAssets.RESULT_OK;
                if (!extracted) Logger.logWarn(LOG_TAG, "agent assets: " + KiluxAssets.lastError(this));
                writeTimezoneFile(new File(TermuxConstants.TERMUX_HOME_DIR_PATH));
                if (!portOpen()) {
                    runOnUiThread(this::startAgentService);
                    long deadline = System.currentTimeMillis() + 30_000;
                    while (System.currentTimeMillis() < deadline && !portOpen()) {
                        try {
                            Thread.sleep(400);
                        } catch (InterruptedException interrupted) {
                            return;
                        }
                    }
                }
                runOnUiThread(this::resume);
            } catch (Throwable error) {
                Logger.logStackTraceWithMessage(LOG_TAG, "agent bring-up failed", error);
            }
        }, "kilux-bringup");
        bringUp.start();
    }

    /**
     * 把设备时区写到 ~/.kilux/timezone.json，供内核的 schedule_create 工具把
     * 本地墙钟时间换算成 DTSTART；每次进 App 都覆盖，改了系统时区也能跟上。
     */
    private void writeTimezoneFile(File home) {
        try {
            File dir = new File(home, KiluxAssets.AGENT_DIR);
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            java.util.TimeZone zone = java.util.TimeZone.getDefault();
            JSONObject payload = new JSONObject()
                .put("id", zone.getID())
                .put("offsetMinutes", zone.getOffset(System.currentTimeMillis()) / 60_000);
            try (java.io.FileWriter writer = new java.io.FileWriter(new File(dir, "timezone.json"))) {
                writer.write(payload.toString());
            }
        } catch (Exception error) {
            Logger.logWarn(LOG_TAG, "cannot write timezone.json: " + error.getMessage());
        }
    }

    private void startAgentService() {
        try {
            File home = new File(TermuxConstants.TERMUX_HOME_DIR_PATH);
            File binary = new File(home, KiluxAssets.AGENT_BINARY_PATH);
            Intent executeIntent = new Intent(TERMUX_SERVICE.ACTION_SERVICE_EXECUTE);
            executeIntent.setClass(this, TermuxService.class);
            executeIntent.setData(Uri.fromFile(binary));
            executeIntent.putExtra(TERMUX_SERVICE.EXTRA_ARGUMENTS,
                new String[]{"serve", "--port", String.valueOf(AGENT_PORT)});
            executeIntent.putExtra(TERMUX_SERVICE.EXTRA_WORKDIR, home.getAbsolutePath());
            executeIntent.putExtra(TERMUX_SERVICE.EXTRA_BACKGROUND, true);
            executeIntent.putExtra(TERMUX_SERVICE.EXTRA_COMMAND_LABEL, "Kilux agent");
            startService(executeIntent);
        } catch (Exception error) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Failed to start kilux-agent", error);
            toast("无法启动 kilux-agent：" + error.getMessage());
        }
    }

    boolean portOpen() {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", AGENT_PORT), 300);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private void resume() {
        client.loadToken(new KiluxClient.Callback<String>() {
            @Override
            public void onResult(String value) {
                client.listSessions(new KiluxClient.Callback<List<KiluxClient.SessionRow>>() {
                    @Override
                    public void onResult(List<KiluxClient.SessionRow> rows) {
                        bootAttempts = 0;
                        applyPendingDeepSeekKey();
                        sessionAdapter.submit(rows);
                        // 首屏 hero 的工作区名也从这轮列表里补上（刷新失败不影响对话）。
                        refreshSessions();
                        // 从自动化任务页跳过来时带两个 extra：打开指定会话、预填一句需求。
                        String requestedSession = getIntent().getStringExtra("kilux_session");
                        String requestedPrompt = getIntent().getStringExtra("kilux_prompt");
                        getIntent().removeExtra("kilux_session");
                        getIntent().removeExtra("kilux_prompt");
                        KiluxClient.SessionRow first = null;
                        for (KiluxClient.SessionRow row : rows) {
                            if (!row.archived) {
                                first = row;
                                break;
                            }
                        }
                        KiluxClient.SessionRow requested = null;
                        if (requestedSession != null && !requestedSession.isEmpty()) {
                            for (KiluxClient.SessionRow row : rows) {
                                if (row.id.equals(requestedSession)) {
                                    requested = row;
                                    break;
                                }
                            }
                        }
                        if (requested != null) {
                            openSession(requested.id, requested.title);
                        } else if (first == null) {
                            newSession();
                        } else {
                            openSession(first.id, first.title);
                        }
                        if (requestedPrompt != null && !requestedPrompt.isEmpty()) {
                            input.setText(requestedPrompt);
                            input.setSelection(input.getText().length());
                            input.requestFocus();
                        }
                    }

                    @Override
                    public void onError(String message) {
                        Logger.logWarn(LOG_TAG, "listSessions failed: " + message);
                        retryBoot();
                    }
                });
            }

            @Override
            public void onError(String message) {
                Logger.logError(LOG_TAG, "loadToken failed: " + message);
                retryBoot();
            }
        });
    }

    private void retryBoot() {
        if (bootAttempts >= 6 || isFinishing() || isDestroyed()) return;
        bootAttempts += 1;
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(this::resume, 2000);
    }

    /**
     * 新手引导里填的 DeepSeek 密钥在内核就绪后写入 providers.json。
     * 只有写入成功才清除待应用值；失败保留到下次启动重试。
     */
    private void applyPendingDeepSeekKey() {
        final String key = KiluxOnboardingStore.pendingDeepSeekKey(this);
        if (key.isEmpty() || applyingPendingDeepSeekKey) return;
        applyingPendingDeepSeekKey = true;
        client.providers(new KiluxClient.Callback<KiluxClient.ProvidersSnapshot>() {
            @Override
            public void onResult(KiluxClient.ProvidersSnapshot snapshot) {
                boolean exists = false;
                for (KiluxClient.ProviderInfo provider : snapshot.providers) {
                    if ("deepseek".equals(provider.id)) {
                        exists = true;
                        break;
                    }
                }
                KiluxClient.Callback<KiluxClient.ProviderInfo> done =
                    new KiluxClient.Callback<KiluxClient.ProviderInfo>() {
                        @Override
                        public void onResult(KiluxClient.ProviderInfo value) {
                            applyingPendingDeepSeekKey = false;
                            KiluxOnboardingStore.clearPendingDeepSeekKey(KiluxAgentActivity.this);
                            toast("DeepSeek 密钥已保存");
                        }

                        @Override
                        public void onError(String message) {
                            applyingPendingDeepSeekKey = false;
                            Logger.logWarn(LOG_TAG, "apply onboarding key failed: " + message);
                        }
                    };
                try {
                    JSONObject body = new JSONObject().put("apiKey", key);
                    if (exists) {
                        client.updateProvider("deepseek", body, done);
                    } else {
                        client.createProvider(body.put("id", "deepseek"), done);
                    }
                } catch (org.json.JSONException error) {
                    applyingPendingDeepSeekKey = false;
                    Logger.logWarn(LOG_TAG, "apply onboarding key: " + error.getMessage());
                }
            }

            @Override
            public void onError(String message) {
                applyingPendingDeepSeekKey = false;
                Logger.logWarn(LOG_TAG, "providers for onboarding key failed: " + message);
            }
        });
    }

    private void newSession() {
        drawerLayout.closeDrawers();
        client.createSession(new KiluxClient.Callback<String>() {
            @Override
            public void onResult(String id) {
                openSession(id, "新会话");
                refreshSessions();
            }

            @Override
            public void onError(String message) {
                toast("建会话失败：" + message);
            }
        });
    }

    private void openSession(String id, String title) {
        if (!session.isEmpty() && !session.equals(id) && transcript != null) {
            RecyclerView.LayoutManager manager = transcript.getLayoutManager();
            if (manager instanceof LinearLayoutManager) {
                int first = ((LinearLayoutManager) manager).findFirstVisibleItemPosition();
                scrollMemory.put(session, scroll.isFollowing() ? -1 : first);
            }
        }
        session = id;
        clearAttachments();
        items.clear();
        replayingSession = true;
        scroll.setFollowing(true);
        updateJumpBottom();
        historyBefore = 0;
        historyHasMore = false;
        historyLoading = true;
        historyError = false;
        stopRunningRow();
        adapter.replace(items);
        updateHistoryButton();
        int generation = ++streamGeneration;
        stream.reset();
        streamTickHandler.removeCallbacksAndMessages(null);
        runningTickHandler.removeCallbacksAndMessages(null);
        eventTime = 0;
        turnRunning = runningSessions.contains(id);
        stopRequested = false;
        updateStopButton();
        if (presetChip != null) presetChip.setVisibility(View.VISIBLE);
        emptyHint.setVisibility(View.VISIBLE);
        hideApproval();
        sessionAdapter.setCurrent(id);
        refreshPermission();
        refreshStats();
        client.markRead(id);

        client.history(id, 0, new KiluxClient.Callback<KiluxClient.HistoryPage>() {
            @Override
            public void onResult(KiluxClient.HistoryPage page) {
                if (generation != streamGeneration) return;
                historyLoading = false;
                historyError = false;
                if (page.active) {
                    // 尾页还在一轮里：历史页会得到半截正文，后续 live chunk 若再接上
                    // 会变成两条助手消息。退回批量全量回放，至少不重复/不丢顺序。
                    historyHasMore = false;
                    updateHistoryButton();
                    adapter.beginBatch();
                    replayingSession = true;
                    openStream(id, generation, 0, false);
                    return;
                }
                replayingSession = false;
                historyBefore = page.before;
                historyHasMore = page.hasMore;
                List<ChatItem> pageItems = KiluxTranscript.build(page.events, currentWorkspace);
                adapter.replace(pageItems);
                emptyHint.setVisibility(pageItems.isEmpty() ? View.VISIBLE : View.GONE);
                updateHistoryButton();
                restoreScroll(id);
                // 历史页已经由 /history 渲染；SSE 只接 tail，避免二次回放。
                openStream(id, generation, page.liveAfter, true);
            }

            @Override
            public void onError(String message) {
                if (generation != streamGeneration) return;
                replayingSession = false;
                historyLoading = false;
                historyError = true;
                updateHistoryButton();
                toast("加载会话失败：" + message);
            }
        });
    }

    /** 接 live；active 尾页用 replay=true 从 0 批量回放，否则用 live-only 从游标接。 */
    private void openStream(String id, int generation, long after, boolean liveOnly) {
        KiluxClient.EventListener listener = new KiluxClient.EventListener() {
            @Override
            public void onEvent(JSONObject event) {
                if (generation != streamGeneration) return;
                handleEvent(event);
            }

            @Override
            public void onDisconnected(String message) {
                if (generation != streamGeneration) return;
                if (replayingSession) {
                    replayingSession = false;
                    adapter.endBatch();
                    restoreScroll(id);
                }
                Logger.logWarn(LOG_TAG, "SSE: " + message);
            }
        };
        if (liveOnly) client.streamLive(id, after, listener);
        else client.stream(id, after, listener);
    }

    /** 回放完成后直接跳到上次位置；首次打开默认最后一条，不做从头的滚动动画。 */
    private void restoreScroll(String id) {
        Integer remembered = scrollMemory.get(id);
        int size = adapter.size();
        if (size == 0) {
            scroll.setFollowing(true);
            return;
        }
        int target = remembered == null || remembered < 0 ? size - 1 : remembered;
        target = Math.max(0, Math.min(target, size - 1));
        boolean follow = target >= size - 1;
        scroll.setFollowing(follow);
        if (follow) {
            scroll.scrollToTail();
            updateJumpBottom();
            return;
        }
        int bounded = target;
        transcript.post(() -> {
            if (bounded < adapter.size()) transcript.scrollToPosition(bounded);
            updateJumpBottom();
        });
    }

    private void updateHistoryButton() {
        if (adapter == null) return;
        // 入口是转录列表的第一行，随消息滚动；不要让它在聊天区顶部常驻。
        adapter.setHistoryState(historyHasMore, historyLoading, historyError);
    }

    @Override
    public void onLoadEarlier() {
        if (historyError && historyBefore == 0) openSession(session, "");
        else loadEarlier();
    }

    /** 顶部「加载更早」：取上一页完整 turn，prepend 后用首条可见行锚定。 */
    private void loadEarlier() {
        if (historyLoading || !historyHasMore || session.isEmpty()) return;
        RecyclerView.LayoutManager manager = transcript.getLayoutManager();
        LinearLayoutManager linear = manager instanceof LinearLayoutManager
            ? (LinearLayoutManager) manager : null;
        int first = linear == null ? RecyclerView.NO_POSITION : linear.findFirstVisibleItemPosition();
        ChatItem firstItem = first == RecyclerView.NO_POSITION ? null : adapter.itemAt(first);
        // 顶部入口本身也是列表行；加载时锚定它下面的第一条消息，避免新页把阅读位置顶走。
        int anchorIndex = firstItem != null && firstItem.kind == ChatItem.LOAD_MORE
            && adapter.size() > first + 1 ? first + 1 : first;
        View firstView = anchorIndex == RecyclerView.NO_POSITION
            ? null : linear.findViewByPosition(anchorIndex);
        int offset = firstView == null ? 0 : firstView.getTop() - transcript.getPaddingTop();
        ChatItem anchor = anchorIndex == RecyclerView.NO_POSITION ? null : adapter.itemAt(anchorIndex);
        int generation = streamGeneration;
        scroll.setFollowing(false);
        updateJumpBottom();
        historyLoading = true;
        historyError = false;
        updateHistoryButton();
        client.history(session, historyBefore, new KiluxClient.Callback<KiluxClient.HistoryPage>() {
            @Override
            public void onResult(KiluxClient.HistoryPage page) {
                if (generation != streamGeneration) return;
                List<ChatItem> older = KiluxTranscript.build(page.events, currentWorkspace);
                adapter.prependAll(older);
                historyBefore = page.before;
                historyHasMore = page.hasMore;
                historyLoading = false;
                historyError = false;
                updateHistoryButton();
                // 入口行可能在最后一页后消失；索引要在状态更新之后取。
                int anchorPosition = adapter.visibleIndexOf(anchor);
                if (anchorPosition >= 0 && linear != null) {
                    transcript.postDelayed(
                        () -> linear.scrollToPositionWithOffset(anchorPosition, offset), 60);
                }
            }

            @Override
            public void onError(String message) {
                if (generation != streamGeneration) return;
                historyLoading = false;
                historyError = true;
                updateHistoryButton();
                toast("加载更早失败：" + message);
            }
        });
    }

    /** 会话内切换模型走 per-session 端点；还没建会话时退回全局默认。 */
    private void selectModelForSession(String provider, String model, String effort) {
        KiluxClient.Callback<KiluxClient.RuntimeConfig> callback =
            new KiluxClient.Callback<KiluxClient.RuntimeConfig>() {
                @Override
                public void onResult(KiluxClient.RuntimeConfig config) {
                    runtime = config;
                    bindModelLabel(config);
                }

                @Override
                public void onError(String message) {
                    toast("切换模型失败：" + message);
                }
            };
        if (session == null || session.isEmpty()) {
            client.selectModel(provider, model, effort, callback);
        } else {
            client.selectSessionModel(session, provider, model, effort, callback);
        }
    }

    private void showModelMenu() {
        KiluxModelMenu.show(this, modelChip, runtime.models, runtime.provider,
            runtime.model, runtime.reasoning, runtime.subagents,
            (provider, model, effort) -> selectModelForSession(provider, model, effort),
            enabled -> patchConfig(null, null, enabled));
    }

    /** 触发器文字照 DSH：模型名 + 当前推理档位；图标之外读屏也念同一串。 */
    private void bindModelLabel(KiluxClient.RuntimeConfig config) {
        KiluxClient.RuntimeConfig value = config == null ? runtime : config;
        KiluxClient.ModelOption option = null;
        for (KiluxClient.ModelOption candidate : value.models) {
            if (candidate.provider.equals(value.provider) && candidate.id.equals(value.model)) {
                option = candidate;
                break;
            }
        }
        String name = option == null
            ? KiluxModelMenu.displayModel(value.model)
            : (option.name == null || option.name.isEmpty()
                ? KiluxModelMenu.displayModel(option.id) : option.name);
        String effort = "";
        if (option != null) {
            String id = value.reasoning == null ? "" : value.reasoning;
            if (id.isEmpty()) id = option.reasoning.defaultEffort;
            for (KiluxClient.EffortInfo level : option.reasoning.efforts) {
                if (level.id.equals(id)) {
                    effort = level.name == null || level.name.isEmpty() ? id : level.name;
                    break;
                }
            }
        }
        // 只保留机器人与折角图标；模型名/档位只在无障碍描述与菜单里出现，
        // 避免触发器把输入框挤长（用户明确要求去掉可见文字）。
        modelChip.setContentDescription(effort.isEmpty() ? name : name + " " + effort);
    }

    private void patchConfig(String model, String reasoning, Boolean subagents) {
        client.setConfig(model, reasoning, subagents, null, null, null, new KiluxClient.Callback<KiluxClient.RuntimeConfig>() {
            @Override
            public void onResult(KiluxClient.RuntimeConfig config) {
                runtime = config;
                bindModelLabel(config);
            }

            @Override
            public void onError(String message) {
                toast("设置失败：" + message);
            }
        });
    }

    /** 底部状态条：N 轮 M 步 · tokens（缓存命中）。 */
    /** 把首屏字样挪到黄金分割线上；窗口尺寸变化（旋转、分屏）时重新计算。 */
    private void placeHero() {
        if (emptyHint == null || heroWordmark == null) return;
        if (emptyHint.getHeight() == 0 || heroWordmark.getHeight() == 0) return;
        int[] location = new int[2];
        emptyHint.getLocationInWindow(location);
        int windowHeight = getWindow().getDecorView().getHeight();
        int paddingTop = KiluxHeroLayout.wordmarkTopPadding(
            windowHeight, location[1], heroWordmark.getHeight());
        if (emptyHint.getPaddingTop() == paddingTop) return;
        emptyHint.setPaddingRelative(emptyHint.getPaddingStart(), paddingTop,
            emptyHint.getPaddingEnd(), 0);
    }

    private void refreshStats() {
        if (session.isEmpty()) return;
        client.stats(session, new KiluxClient.Callback<KiluxClient.Stats>() {
            @Override
            public void onResult(KiluxClient.Stats value) {
                // 「关闭」后输入框底部不显示任何性能与用量数据，和新会话空态一致。
                if (KiluxPrefs.isPerfHidden(KiluxAgentActivity.this)) {
                    statsRow.setVisibility(View.GONE);
                    return;
                }
                boolean detailed = !"compact".equals(
                    KiluxPrefs.get(KiluxAgentActivity.this, KiluxPrefs.PERF, "detailed"));
                StringBuilder line = new StringBuilder();
                line.append(value.turns).append(" 轮 ").append(value.steps).append(" 步");
                if (detailed && value.used > 0) {
                    line.append(" · ").append(value.used).append(" tok");
                    line.append(KiluxUsageFormat.cacheHitSuffix(value.cacheHit, value.used));
                }
                statsText.setText(line.toString());
                // 上下文占比直接从统计接口恢复；只靠 live usage 事件的话，
                // 打开一个已结束的会话会一直停在默认的 0%。
                int contextPercent = KiluxUsageFormat.contextPercent(value.used, value.window);
                if (value.window > 0) {
                    contextChip.setText(contextPercent + "%");
                    contextRing.setPercent(contextPercent);
                }
                // 空会话（0 轮 0 步）不显示统计条，和 DSH 的空态一致。
                statsRow.setVisibility(value.turns == 0 && value.steps == 0 ? View.GONE : View.VISIBLE);
                if (detailed) {
                    contextRing.setVisibility(View.VISIBLE);
                    contextChip.setVisibility(View.VISIBLE);
                } else {
                    contextRing.setVisibility(View.GONE);
                    contextChip.setVisibility(View.GONE);
                }
            }

            @Override
            public void onError(String message) {
                // 统计失败不影响对话。
            }
        });
        client.config(session, new KiluxClient.Callback<KiluxClient.RuntimeConfig>() {
            @Override
            public void onResult(KiluxClient.RuntimeConfig config) {
                runtime = config;
                bindModelLabel(config);
            }

            @Override
            public void onError(String message) {
            }
        });
    }

    /** 视图选项：分组 / 排序 / 归档筛选，改完立即重排并记住。 */
    private void applyViewOption(String id) {
        switch (id) {
            case "group-workspace":
                sidebarGroup = KiluxViewOptionsMenu.GROUP_WORKSPACE;
                break;
            case "group-tree":
                sidebarGroup = KiluxViewOptionsMenu.GROUP_TREE;
                break;
            case "group-flat":
                sidebarGroup = KiluxViewOptionsMenu.GROUP_FLAT;
                break;
            case "order-manual":
                sidebarOrder = KiluxViewOptionsMenu.ORDER_MANUAL;
                toast("长按会话行拖动排序");
                break;
            case "order-updated":
                sidebarOrder = KiluxViewOptionsMenu.ORDER_UPDATED;
                break;
            case "archive-hide":
                sidebarArchive = KiluxViewOptionsMenu.ARCHIVE_HIDE;
                break;
            case "archive-show":
                sidebarArchive = KiluxViewOptionsMenu.ARCHIVE_SHOW;
                break;
            case "archive-only":
                sidebarArchive = KiluxViewOptionsMenu.ARCHIVE_ONLY;
                break;
            default:
                return;
        }
        KiluxPrefs.put(this, KiluxPrefs.SIDEBAR_GROUP, String.valueOf(sidebarGroup));
        KiluxPrefs.put(this, KiluxPrefs.SIDEBAR_ORDER, String.valueOf(sidebarOrder));
        KiluxPrefs.put(this, KiluxPrefs.SIDEBAR_ARCHIVED, String.valueOf(sidebarArchive));
        sessionAdapter.setViewOptions(sidebarGroup, sidebarOrder, sidebarArchive);
    }

    private int readIntPref(String key, int fallback) {
        try {
            return Integer.parseInt(KiluxPrefs.get(this, key, String.valueOf(fallback)));
        } catch (NumberFormatException error) {
            return fallback;
        }
    }

    /** 在该工作区目录里开新会话；侧栏工作区行的右侧按钮走这条路。 */
    private void newSessionIn(String workspace) {
        drawerLayout.closeDrawers();
        client.createSession(workspace, new KiluxClient.Callback<String>() {
            @Override
            public void onResult(String id) {
                openSession(id, "新会话");
                refreshSessions();
            }

            @Override
            public void onError(String message) {
                toast("建会话失败：" + message);
            }
        });
    }

    private void copyWorkspacePath(String path) {
        android.content.ClipboardManager clipboard =
            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("workspace", path));
        toast("已复制工作区路径");
    }

    /** 工作区显示名只改侧栏文案（DSH 的 workspace rename），目录与会话不变。 */
    private void renameWorkspace(String path, String current) {
        android.widget.EditText input = new android.widget.EditText(this);
        input.setText(current);
        input.setSelection(input.getText().length());
        input.setSingleLine(true);
        new android.app.AlertDialog.Builder(this)
            .setTitle("重命名工作区")
            .setView(input)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", (dialog, which) -> {
                String name = input.getText().toString().trim();
                if (name.isEmpty()) {
                    toast("工作区名称不能为空");
                    return;
                }
                setWorkspaceAlias(path, name);
                refreshSessions();
            })
            .show();
    }

    private String workspaceAlias(String path) {
        try {
            org.json.JSONObject map = new org.json.JSONObject(
                KiluxPrefs.get(this, KiluxPrefs.WORKSPACE_ALIASES, "{}"));
            return map.optString(path, "");
        } catch (org.json.JSONException error) {
            return "";
        }
    }

    private void setWorkspaceAlias(String path, String name) {
        try {
            org.json.JSONObject map = new org.json.JSONObject(
                KiluxPrefs.get(this, KiluxPrefs.WORKSPACE_ALIASES, "{}"));
            map.put(path, name);
            KiluxPrefs.put(this, KiluxPrefs.WORKSPACE_ALIASES, map.toString());
        } catch (org.json.JSONException error) {
            toast("保存名称失败");
        }
    }

    private void refreshSessions() {
        client.listSessionsDetailed(new KiluxClient.Callback<KiluxClient.Sessions>() {
            @Override
            public void onResult(KiluxClient.Sessions sessions) {
                // 服务端的 running 是权威值：它既清掉已结束轮次的陈旧标志，
                // 也让「在 A 等回答时切到 B」不会把 B 误判成忙。
                runningSessions.clear();
                for (KiluxClient.SessionRow row : sessions.rows) {
                    if (row.running) runningSessions.add(row.id);
                }
                turnRunning = runningSessions.contains(session);
                updateStopButton();
                if (!turnRunning) adapter.failRunningTools();
                for (KiluxClient.SessionRow row : sessions.rows) {
                    if (row.id.equals(session)) {
                        setAgentPreset(row.preset, row.presetTitle);
                        break;
                    }
                }
                sessionAdapter.submit(sessions.rows);
                // 已有工作区集合：新会话 hero 只从这里选，不做文件系统浏览。
                knownWorkspaces.clear();
                if (!sessions.workspace.isEmpty()) knownWorkspaces.add(sessions.workspace);
                for (KiluxClient.SessionRow row : sessions.rows) {
                    if (!row.workspace.isEmpty()) knownWorkspaces.add(row.workspace);
                }
                for (KiluxClient.SessionRow row : sessions.rows) {
                    if (row.id.equals(session) && !row.workspace.isEmpty()) {
                        currentWorkspace = row.workspace;
                        break;
                    }
                }
                if (currentWorkspace.isEmpty()) currentWorkspace = sessions.workspace;
                if (!currentWorkspace.isEmpty()) {
                    knownWorkspaces.add(currentWorkspace);
                    bindHeroWorkspace(currentWorkspace);
                }
            }

            @Override
            public void onError(String message) {
                // 侧栏刷新失败不影响对话。
            }
        }, null);
    }

    private void refreshPermission() {
        if (session.isEmpty()) return;
        client.permission(session, new KiluxClient.Callback<KiluxClient.Permission>() {
            @Override
            public void onResult(KiluxClient.Permission value) {
                permission = value;
                permissionLabel.setText(value.label());
                // 窄屏只留盾牌图标（DSH 的 PermissionSelect 在窄容器里退化成 icon）。
                permissionLabel.setVisibility(wideScreen ? View.VISIBLE : View.GONE);
                permissionIcon.setImageResource(presetIcon(value.current));
            }

            @Override
            public void onError(String message) {
                permissionLabel.setText("权限未知");
            }
        });
    }

    // ── 事件 ─────────────────────────────────────────────────────────────────

    /** 回放时紧挨在事件前的日志时间；实时事件为 0，用当前时钟。 */
    private long eventTime;

    /** 事件时间戳：回放取日志时间，实时取当前时钟。 */
    private long eventClock() {
        return eventTime > 0 ? eventTime : System.currentTimeMillis();
    }

    private void handleEvent(JSONObject event) {
        switch (event.optString("type")) {
            case "time":
                eventTime = event.optLong("time", 0);
                break;
            case "user":
                addUser(event.optString("text"), event.optInt("node", -1));
                break;
            case "steer": {
                // 插话属于正在跑的这一轮：只加一条用户气泡，不新开过程头。
                stream.closeStep();
                ChatItem steer = ChatItem.user(event.optString("text"));
                steer.node = event.optInt("node", -1);
                emptyHint.setVisibility(View.GONE);
                adapter.add(steer);
                scrollToEnd();
                break;
            }
            case "node_mark":
                // 每条 assistant 日志行是独立的一步：回放时不要在上一段正文上续写。
                stream.markNode(event.optInt("node", -1));
                break;
            case "reasoning":
                stream.reasoning(event.optString("text"), eventClock());
                break;
            case "chunk":
                stream.chunk(event.optString("text"), eventClock());
                break;
            case "tool":
                // 工具调用夹在两个 step 之间：之后的正文/思考必须另起一行。
                stream.toolStarted(event.optString("name"), event.optString("args"),
                    event.optString("id"), eventClock());
                break;
            case "tool_result":
                stream.toolResult(event.optString("id"), event.optString("content"), currentWorkspace);
                break;
            case "compacted":
                stream.closeStep();
                adapter.add(ChatItem.compaction(
                    event.optInt("seq"),
                    event.optInt("shadowed_item_count"),
                    event.optInt("shadowed_token_count")));
                scrollToEnd();
                break;
            case "command":
                stream.closeStep();
                adapter.add(ChatItem.note(event.optString("name") + " · " + event.optString("text")));
                scrollToEnd();
                break;
            case "usage": {
                int used = event.optInt("used");
                int window = event.optInt("window");
                if (window > 0 && !KiluxPrefs.isPerfHidden(this)) {
                    int percent = Math.min(100, used * 100 / window);
                    contextChip.setText(percent + "%");
                    contextRing.setPercent(percent);
                    statsRow.setVisibility(View.VISIBLE);
                }
                break;
            }
            case "approval": {
                JSONObject request = event.optJSONObject("request");
                if (request != null) showApproval(request);
                break;
            }
            case "approval_settled":
                hideApproval();
                break;
            case "replay_end":
                if (!replayingSession) break;
                replayingSession = false;
                adapter.endBatch();
                if (turnRunning && runningStatus.getVisibility() != View.VISIBLE) {
                    startRunningRow(System.currentTimeMillis());
                }
                restoreScroll(session);
                refreshSessions();
                break;
            case "turn_end":
                finishTurn(stream.endTurn(eventClock()));
                break;
            case "cancelled":
                stopRequested = false;
                finishTurn(stream.cancelled(eventClock()));
                break;
            case "error":
                finishTurn(stream.endTurn(eventClock()));
                adapter.add(ChatItem.error(event.optString("message")));
                scrollToEnd();
                break;
            default:
                break;
        }
    }

    private void addUser(String text, int node) {
        if (text.trim().isEmpty()) return;
        stream.closeStep();
        // 上一轮没收到 turn_end（重连/切页）时先落定它，改动卡和过程头时长都不丢。
        if (stream.turn() != null) stream.endTurn(System.currentTimeMillis());
        emptyHint.setVisibility(View.GONE);
        long started = eventClock();
        ChatItem user = ChatItem.user(text);
        user.node = node;
        user.time = started;
        adapter.add(user);
        ChatItem header = ChatItem.turnHeader(0);
        header.startedAt = started;
        stream.startTurn(header);
        eventTime = 0;
        adapter.add(header);
        startRunningRow(started);
        runningSessions.add(session);
        turnRunning = true;
        stopRequested = false;
        updateStopButton();
        scrollToEnd(true);
        KiluxScrollTrace.log("startTurn", scrollSnapshot());
        if (!replayingSession) refreshSessions();
    }

    private void finishTurn(ChatItem endedTurn) {
        KiluxScrollController.Anchor anchor = scroll.record();
        KiluxScrollTrace.log("finishTurn:begin", scrollSnapshot());
        stopRunningRow();
        boolean replay = replayingSession;
        runningSessions.remove(session);
        turnRunning = false;
        // 排队的输入只属于这个会话，按顺序发出下一条。
        java.util.ArrayDeque<String> queued = queuedBySession.get(session);
        if (queued != null && !queued.isEmpty()) {
            String next = queued.poll();
            if (next != null) submitText(next);
        }
        if (endedTurn != null) {
            // 工作步骤收起时机：回答结束后立刻收起，或等下次有新消息时再收起；
            // 「完全展开」模式下从不收起（与 DSH 的 verbose 一致）。
            boolean verbose = "verbose".equals(KiluxPrefs.get(this, KiluxPrefs.TRANSCRIPT, "detailed"));
            if (!verbose && !"next-input".equals(KiluxPrefs.get(this, KiluxPrefs.COLLAPSE, "completion"))) {
                adapter.setTurnExpanded(endedTurn, false);
            } else {
                // 运行中过程头是隐藏的（由运行指示行代替），结束后必须重绑一次才会出现。
                adapter.notifyItemChanged(endedTurn);
            }
        }
        KiluxScrollTrace.log("finishTurn:collapsed", scrollSnapshot());
        // 运行行消失、过程头出现、折叠都会改变列表高度；按内容身份恢复阅读位置。
        scroll.restore(anchor);
        updateJumpBottom();
        transcript.postDelayed(() -> {
            KiluxScrollTrace.log("finishTurn:restored", scrollSnapshot());
            updateJumpBottom();
        }, 32);
        stopRequested = false;
        eventTime = 0;
        updateStopButton();
        hideApproval();
        if (!replay) {
            client.markRead(session);
            refreshPermission();
            refreshStats();
            refreshSessions();
        }
    }

    /** 运行指示（DSH 的 RunningStatus）：固定显示在输入卡上方，结束后由过程头替换。 */
    private void startRunningRow(long startedAt) {
        runningStartedAt = startedAt;
        runningTickHandler.removeCallbacks(runningTick);
        runningText.setText("深度求索中…");
        runningStatus.setVisibility(View.VISIBLE);
        runningTickHandler.postDelayed(runningTick, RUNNING_TICK_MS);
    }

    private void stopRunningRow() {
        runningTickHandler.removeCallbacks(runningTick);
        if (runningStatus != null) runningStatus.setVisibility(View.GONE);
    }

    /** 「工作步骤」是否完全展开（DSH 的 verbose）。 */
    private boolean isVerboseTranscript() {
        return "verbose".equals(KiluxPrefs.get(this, KiluxPrefs.TRANSCRIPT, "detailed"));
    }

    /** 输入框右侧的发送/停止切换，照 DSH：空输入时主按钮变停止，有草稿时单独一个停止。 */
    private void updateStopButton() {
        if (send == null || stop == null) return;
        boolean running = !session.isEmpty() && runningSessions.contains(session);
        boolean hasText = !input.getText().toString().trim().isEmpty();
        stopMode = running && !hasText;
        send.setImageResource(stopMode ? R.drawable.ic_dsh_stop_square : R.drawable.ic_arrow_up);
        send.setContentDescription(stopMode ? "停止生成" : "发送");
        send.setAlpha(stopRequested ? 0.5f : (stopMode || hasText ? 1f : 0.45f));
        send.setEnabled(!stopRequested);
        stop.setVisibility(running && !stopMode ? View.VISIBLE : View.GONE);
        stop.setAlpha(stopRequested ? 0.5f : 1f);
        stop.setEnabled(!stopRequested);
    }

    private void cancelTurn() {
        if (session.isEmpty() || stopRequested) return;
        // 不要在点击回调里探测 7878：这里是主线程，Socket.connect 会抛
        // NetworkOnMainThreadException，被 catch 成「内核未连接」，反而把正在
        // 跑的轮次晾着、又拉起第二个内核。直接提交取消，连接失败由 client 回调处理。
        stopRequested = true;
        updateStopButton();
        client.cancel(session, new KiluxClient.Callback<Void>() {
            @Override
            public void onResult(Void value) {
                // 等内核的 cancelled 事件收尾；期间按钮保持半透明。
            }

            @Override
            public void onError(String message) {
                stopRequested = false;
                updateStopButton();
                if (isConnectionFailure(message)) {
                    recoverKernel();
                } else if (message.contains("no open turn")) {
                    toast("这一轮已经结束");
                    refreshSessions();
                } else {
                    toast("停止失败：" + message);
                }
            }
        });
    }

    private void submit() {
        String text = input.getText().toString().trim();
        boolean hasAttachments = !pendingAttachments.isEmpty();
        if (session.isEmpty() || (text.isEmpty() && !hasAttachments)) return;
        if (hasAttachments && runningSessions.contains(session)) {
            toast("当前轮还在运行，结束后再发送附件");
            return;
        }
        if (text.isEmpty()) text = "请查看附件。";
        final String prompt = text;
        List<KiluxClient.Attachment> outgoing = new ArrayList<>(pendingAttachments);
        pendingAttachments.clear();
        renderAttachments();
        input.setText("");
        if ("next-input".equals(KiluxPrefs.get(this, KiluxPrefs.COLLAPSE, "completion"))) {
            adapter.collapseTurns();
        }
        // 只看「当前会话」是否在跑；A 在跑时切到 B 发消息就是 B 的新轮次，
        // 不会被误判成对 A 插话。
        if (runningSessions.contains(session)) {
            String behavior = KiluxPrefs.get(this, KiluxPrefs.BUSY_SEND, "steer");
            if ("queue".equals(behavior)) {
                queuedBySession.computeIfAbsent(session, ignored -> new java.util.ArrayDeque<>()).add(prompt);
                toast("已排队，当前轮结束后发送");
                return;
            }
            client.interject(session, prompt, new KiluxClient.Callback<Void>() {
                @Override
                public void onResult(Void value) {
                    adapter.add(ChatItem.user(prompt));
                    scrollToEnd();
                }

                @Override
                public void onError(String message) {
                    // 服务端的轮次可能刚好结束：这时插话没有意义，直接作为
                    // 当前会话的新消息发送，而不是报「插话失败」。
                    client.sendTurn(session, prompt, new KiluxClient.Callback<Void>() {
                        @Override
                        public void onResult(Void value) {
                        }

                        @Override
                        public void onError(String error) {
                            toast("发送失败：" + error);
                        }
                    });
                }
            });
            InputMethodManager manager =
                (InputMethodManager) getSystemService(Activity.INPUT_METHOD_SERVICE);
            if (manager != null) manager.hideSoftInputFromWindow(input.getWindowToken(), 0);
            return;
        }
        client.sendTurn(session, prompt, outgoing, new KiluxClient.Callback<Void>() {
            @Override
            public void onResult(Void value) {
            }

            @Override
            public void onError(String message) {
                adapter.add(ChatItem.error(message));
                scrollToEnd();
            }
        });
        InputMethodManager manager = (InputMethodManager) getSystemService(Activity.INPUT_METHOD_SERVICE);
        if (manager != null) manager.hideSoftInputFromWindow(input.getWindowToken(), 0);
    }

    /** 直接发一段文本（排队出队时复用）。 */
    private void submitText(String text) {
        client.sendTurn(session, text, new KiluxClient.Callback<Void>() {
            @Override
            public void onResult(Void value) {
            }

            @Override
            public void onError(String message) {
                adapter.add(ChatItem.error(message));
                scrollToEnd();
            }
        });
    }

    /** 命令菜单的动作；内核没提供的项给出明确提示，而不是静默失败。 */
    private void runCommand(String id) {
        switch (id) {
            case "file":
                pickAttachment();
                break;
            case "copy-markdown":
                copySessionMarkdown(session);
                break;
            case "compact":
                toast("正在压缩…");
                client.compactSession(session, new KiluxClient.Callback<Void>() {
                    @Override
                    public void onResult(Void value) {
                        toast("已压缩");
                        openSession(session, "");
                    }

                    @Override
                    public void onError(String message) {
                        toast("压缩失败：" + message);
                    }
                });
                break;
            case "permission":
                pickPermission();
                break;
            case "model":
                showModelMenu();
                break;
            case "export":
                exportSession();
                break;
            default:
                toast("当前内核未提供该命令");
                break;
        }
    }

    /** 复制会话为 Markdown：内核把整份日志排成 DSH 的导出格式，这里只负责放进剪贴板。 */
    private void copySessionMarkdown(String id) {
        if (id == null || id.isEmpty()) {
            toast("还没有会话可复制");
            return;
        }
        client.sessionMarkdown(id, new KiluxClient.Callback<String>() {
            @Override
            public void onResult(String markdown) {
                android.content.ClipboardManager clipboard = (android.content.ClipboardManager)
                    getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                if (clipboard == null) {
                    toast("无法写入剪贴板，请检查剪贴板权限后重试");
                    return;
                }
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText(
                    "Session Markdown", markdown));
                toast("Session 已复制为 Markdown");
            }

            @Override
            public void onError(String message) {
                toast("无法读取 Session 进行复制，请重试");
            }
        });
    }

    /** 下载日志：把会话 JSONL 打成 ZIP，优先放 ~/storage/downloads，失败再退到 App 专属下载目录。 */
    private void exportSession() {
        if (session.isEmpty()) return;
        java.io.File source = new java.io.File(
            com.termux.shared.termux.TermuxConstants.TERMUX_HOME_DIR_PATH,
            ".kilux/sessions/" + session + ".jsonl");
        if (!source.isFile()) {
            toast("找不到会话日志");
            return;
        }
        java.io.File primary = new java.io.File(
            com.termux.shared.termux.TermuxConstants.TERMUX_HOME_DIR_PATH,
            "storage/downloads");
        java.io.File fallback = getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS);
        java.io.File target;
        try {
            target = writeSessionZip(source, primary);
        } catch (Exception first) {
            try {
                target = writeSessionZip(source, fallback != null ? fallback : getFilesDir());
            } catch (Exception second) {
                toast("导出失败：" + second.getMessage());
                return;
            }
        }
        android.media.MediaScannerConnection.scanFile(this,
            new String[]{target.getAbsolutePath()}, new String[]{"application/zip"}, null);
        toast("已导出到 " + target.getAbsolutePath());
    }

    private java.io.File writeSessionZip(java.io.File source, java.io.File dir) throws Exception {
        if (dir == null) throw new java.io.IOException("没有可写目录");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new java.io.IOException("无法创建 " + dir.getAbsolutePath());
        }
        java.io.File target = new java.io.File(dir, "kilux-" + session + ".zip");
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(
                new java.io.BufferedOutputStream(new java.io.FileOutputStream(target)))) {
            zip.putNextEntry(new java.util.zip.ZipEntry("kilux-" + session + "/session.jsonl"));
            java.nio.file.Files.copy(source.toPath(), zip);
            zip.closeEntry();
            zip.putNextEntry(new java.util.zip.ZipEntry("kilux-" + session + "/README.txt"));
            String readme = "Kilux session export\nid: " + session
                + "\nexported: " + new java.util.Date() + "\n";
            zip.write(readme.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return target;
    }

    /** `＋` 打开系统文件选择器；选中的文件复制进工作区的 .kilux/uploads 再以 @路径 形式带进输入。 */
    private void pickAttachment() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQUEST_ATTACH);
        } catch (Exception error) {
            toast("没有可用的文件选择器");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_WORKSPACE_TREE) {
            if (resultCode == RESULT_OK && data != null) {
                android.net.Uri uri = data.getData();
                String path = treeUriPath(uri);
                if (path == null) {
                    toast("这个文件管理器返回的目录无法转为本机路径");
                } else {
                    try {
                        getContentResolver().takePersistableUriPermission(
                            uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                                | android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                    } catch (Exception ignored) {
                        // 有些 provider 不支持持久授权；不影响本次创建。
                    }
                    if (!new java.io.File(path).isDirectory()) {
                        toast("目录不存在：" + path);
                    } else {
                        createSessionIn(path);
                    }
                }
            }
            return;
        }
        if (requestCode != REQUEST_ATTACH || resultCode != Activity.RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        String name = "attachment";
        android.database.Cursor cursor = getContentResolver().query(uri, null, null, null, null);
        if (cursor != null) {
            try {
                int index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (index >= 0 && cursor.moveToFirst()) {
                    String found = cursor.getString(index);
                    if (found != null && !found.trim().isEmpty()) name = found.trim();
                }
            } finally {
                cursor.close();
            }
        }
        String mime = getContentResolver().getType(uri);
        boolean image = KiluxAttachmentText.isImage(mime, name);
        File dir = new File(com.termux.shared.termux.TermuxConstants.TERMUX_HOME_DIR_PATH,
            ".kilux/uploads");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            toast("无法创建上传目录");
            return;
        }
        File target = new File(dir, System.currentTimeMillis() + "-"
            + name.replace('/', '_').replace('\\', '_'));
        try (java.io.InputStream in = getContentResolver().openInputStream(uri);
             java.io.FileOutputStream out = new java.io.FileOutputStream(target)) {
            if (in == null) throw new java.io.IOException("empty stream");
            byte[] chunk = new byte[64 * 1024];
            int read;
            long total = 0;
            long limit = image ? KiluxAttachmentText.MAX_IMAGE_BYTES
                : KiluxAttachmentText.MAX_FILE_BYTES;
            while ((read = in.read(chunk)) > 0) {
                total += read;
                if (total > limit) {
                    out.close();
                    target.delete();
                    toast("文件超过 " + (limit / 1024 / 1024) + " MB，未添加");
                    return;
                }
                out.write(chunk, 0, read);
            }
        } catch (Exception error) {
            target.delete();
            toast("附件写入失败：" + error.getMessage());
            return;
        }
        target.setReadOnly();
        pendingAttachments.add(new KiluxClient.Attachment(
            name, target.getAbsolutePath(), image ? mime : "application/octet-stream"));
        renderAttachments();
        toast("已添加 " + name);
    }

    private void clearAttachments() {
        pendingAttachments.clear();
        renderAttachments();
    }

    /** 输入卡上方的附件胶囊：点一下移除，发送前明确看得到会带上哪些文件。 */
    private void renderAttachments() {
        if (attachmentStrip == null || attachmentScroll == null) return;
        attachmentStrip.removeAllViews();
        attachmentScroll.setVisibility(pendingAttachments.isEmpty() ? View.GONE : View.VISIBLE);
        int padH = Math.round(8 * getResources().getDisplayMetrics().density);
        int padV = Math.round(5 * getResources().getDisplayMetrics().density);
        for (KiluxClient.Attachment attachment : new ArrayList<>(pendingAttachments)) {
            TextView chip = new TextView(this);
            chip.setText(attachment.name + "  ×");
            chip.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12);
            chip.setTextColor(getColor(R.color.kilux_text));
            chip.setBackgroundResource(R.drawable.bg_chip);
            chip.setPadding(padH, padV, padH, padV);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.rightMargin = Math.round(6 * getResources().getDisplayMetrics().density);
            chip.setLayoutParams(params);
            chip.setOnClickListener(view -> {
                pendingAttachments.remove(attachment);
                renderAttachments();
            });
            attachmentStrip.addView(chip);
        }
    }

    private void bindHeroWorkspace(String path) {
        TextView heroName = findViewById(R.id.kilux_hero_workspace_name);
        if (heroName == null || path == null || path.isEmpty()) return;
        String alias = workspaceAlias(path);
        String name = path;
        int slash = name.lastIndexOf('/');
        String fallback = slash >= 0 ? name.substring(slash + 1) : name;
        heroName.setText(alias.isEmpty() ? fallback : alias);
    }

    /** 新会话 hero 的工作区下拉：只列已有工作区，选中后改草稿会话头的 workspace。 */
    private void pickWorkspace() {
        if (knownWorkspaces.isEmpty()) {
            toast("还没有可用的工作区");
            return;
        }
        java.util.List<String> paths = new ArrayList<>(knownWorkspaces);
        java.util.List<String> labels = new ArrayList<>();
        for (String path : paths) {
            String alias = workspaceAlias(path);
            if (!alias.isEmpty()) {
                labels.add(alias);
            } else {
                int slash = path.lastIndexOf('/');
                labels.add(slash >= 0 ? path.substring(slash + 1) : path);
            }
        }
        KiluxWorkspacePickerMenu.show(this, findViewById(R.id.kilux_hero_workspace),
            paths, labels, currentWorkspace, path -> {
                if (session == null || session.isEmpty()) {
                    newSessionIn(path);
                    return;
                }
                client.setSessionWorkspace(session, path, new KiluxClient.Callback<Void>() {
                    @Override
                    public void onResult(Void value) {
                        currentWorkspace = path;
                        knownWorkspaces.add(path);
                        bindHeroWorkspace(path);
                        refreshSessions();
                    }

                    @Override
                    public void onError(String message) {
                        toast("切换工作区失败：" + message);
                    }
                });
            });
    }

    private void setAgentPreset(String id, String title) {
        if (id == null || id.isEmpty()) return;
        agentPresetId = id;
        agentPresetTitle = title == null || title.isEmpty() ? id : title;
        if (presetName != null) presetName.setText(agentPresetTitle);
        if (presetChip != null && !session.isEmpty()) presetChip.setVisibility(View.VISIBLE);
    }

    /** 新会话的 Agent 预设：列表来自 /v1/presets，选择写到当前会话。 */
    private void pickAgentPreset() {
        if (session == null || session.isEmpty()) {
            toast("先新建会话再选择预设");
            return;
        }
        client.listPresets(new KiluxClient.Callback<java.util.List<KiluxClient.PresetInfo>>() {
            @Override
            public void onResult(java.util.List<KiluxClient.PresetInfo> presets) {
                if (presets == null || presets.isEmpty()) {
                    toast("没有可用预设");
                    return;
                }
                KiluxAgentPresetMenu.show(KiluxAgentActivity.this, presetChip, presets,
                    agentPresetId, id -> {
                        String title = id;
                        for (KiluxClient.PresetInfo preset : presets) {
                            if (preset.id.equals(id)) {
                                title = preset.title;
                                break;
                            }
                        }
                        final String chosenTitle = title;
                        final String previousId = agentPresetId;
                        final String previousTitle = agentPresetTitle;
                        setAgentPreset(id, chosenTitle);
                        client.setSessionPreset(session, id, new KiluxClient.Callback<Void>() {
                            @Override
                            public void onResult(Void value) {
                                setAgentPreset(id, chosenTitle);
                            }

                            @Override
                            public void onError(String message) {
                                setAgentPreset(previousId, previousTitle);
                                toast("切换预设失败：" + message);
                            }
                        });
                    });
            }

            @Override
            public void onError(String message) {
                toast("读取预设失败：" + message);
            }
        });
    }

    private void pickPermission() {
        if (permission == null) return;
        KiluxPermissionMenu.show(this, permissionChip, permission.values, permission.labels,
            permission.current, preset -> {
                client.setPermission(session, preset, new KiluxClient.Callback<Void>() {
                    @Override
                    public void onResult(Void value) {
                        refreshPermission();
                    }

                    @Override
                    public void onError(String message) {
                        toast(message);
                    }
                });
            });
    }

    // ── 审批 / 摘要 ──────────────────────────────────────────────────────────

    private void showApproval(JSONObject request) {
        approvalId = request.optString("id");
        approvalReason.setText(request.optString("tool") + "：" + request.optString("reason"));
        approvalBox.setVisibility(View.VISIBLE);
        scrollToEnd();
    }

    private void hideApproval() {
        approvalId = null;
        approvalBox.setVisibility(View.GONE);
    }

    private void answerApproval(boolean approved) {
        String id = approvalId;
        if (id == null) return;
        hideApproval();
        client.approve(id, approved, null);
    }

    @Override
    public void onBranch(ChatItem item) {
        if (session.isEmpty()) return;
        client.fork(session, item.node, new KiluxClient.Callback<String>() {
            @Override
            public void onResult(String id) {
                toast("已分支");
                refreshSessions();
                openSession(id, "分支会话");
            }

            @Override
            public void onError(String message) {
                toast("分支失败：" + message);
            }
        });
    }

    @Override
    public void onOpenCompaction(ChatItem item) {
        if (item == null || item.compactionSeq < 0) return;
        client.compactionSummary(session, item.compactionSeq, new KiluxClient.Callback<String>() {
            @Override
            public void onResult(String summary) {
                showSummary(summary);
            }

            @Override
            public void onError(String message) {
                toast("读不到摘要：" + message);
            }
        });
    }

    private void showSummary(String summary) {
        TextView body = new TextView(this);
        body.setText(KiluxMarkdown.render(summary));
        body.setTextColor(getColor(R.color.kilux_text));
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        body.setPadding(pad, pad / 2, pad, pad);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        new android.app.AlertDialog.Builder(this)
            .setTitle("上下文摘要")
            .setView(scroll)
            .setPositiveButton("关闭", null)
            .show();
    }

    // ── 杂项 ─────────────────────────────────────────────────────────────────

    private void scrollToEnd() {
        scrollToEnd(false);
    }

    private void scrollToEnd(boolean force) {
        if (replayingSession) return;
        if (!force && !scroll.isFollowing()) return;
        scroll.follow();
        updateJumpBottom();
    }

    /** DSH 的 toBottom：不在底部且列表非空时显示。 */
    private void updateJumpBottom() {
        if (jumpBottom == null || scroll == null || adapter == null) return;
        boolean show = !replayingSession && adapter.size() > 0 && !scroll.isFollowing();
        jumpBottom.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    /** 一行滚动快照，供 debug 日志对照 finishTurn 前后的视口位置。 */
    private String scrollSnapshot() {
        RecyclerView.LayoutManager manager = transcript.getLayoutManager();
        if (!(manager instanceof LinearLayoutManager)) return "no-lm";
        LinearLayoutManager linear = (LinearLayoutManager) manager;
        int first = linear.findFirstVisibleItemPosition();
        int last = linear.findLastVisibleItemPosition();
        View firstView = first == RecyclerView.NO_POSITION ? null : linear.findViewByPosition(first);
        View lastView = last == RecyclerView.NO_POSITION ? null : linear.findViewByPosition(last);
        return "follow=" + (scroll != null && scroll.isFollowing())
            + " state=" + transcript.getScrollState()
            + " size=" + adapter.size()
            + " first=" + first + "@" + (firstView == null ? "-" : firstView.getTop())
            + " last=" + last + "@" + (lastView == null ? "-" : lastView.getBottom())
            + " viewport=" + transcript.getHeight()
            + " padBottom=" + transcript.getPaddingBottom();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    /** 内核是独立进程，可能被系统回收；端口不通时自动拉起并重连。 */
    /** 连续探活失败次数：单次失败可能只是内核忙/瞬时抖动，不直接杀进程重启。 */
    private int kernelProbeFailures;

    private final Runnable kernelWatchdog = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) return;
            new Thread(() -> {
                boolean open = portOpen() || portOpen();
                runOnUiThread(() -> {
                    if (open) {
                        kernelProbeFailures = 0;
                        kernelRestarting = false;
                        return;
                    }
                    kernelProbeFailures += 1;
                    if (kernelProbeFailures >= 2) {
                        recoverKernel();
                    }
                });
            }, "kilux-kernel-watch").start();
            kernelWatch.postDelayed(this, 5_000);
        }
    };

    private void recoverKernel() {
        if (kernelRestarting || isFinishing() || isDestroyed()) return;
        kernelRestarting = true;
        kernelProbeFailures = 0;
        Logger.logWarn(LOG_TAG, "kilux-agent port closed after repeated probes; restarting");
        toast("内核未连接，正在重启…");
        startAgentService();
        bootAttempts = 0;
        kernelWatch.postDelayed(() -> {
            kernelRestarting = false;
            retryBoot();
        }, 3_000);
    }

    private static boolean isConnectionFailure(String message) {
        if (message == null) return false;
        String lower = message.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("failed to connect") || lower.contains("connection refused")
            || lower.contains("connect timed out") || lower.contains("7878")
            || lower.contains("econnrefused");
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (drawerLayout != null) {
            // Reordering back from Termux must not leave a half-open drawer
            // that intercepts every tap.
            drawerLayout.closeDrawer(android.view.Gravity.START, false);
        }
        hideTerminalSplash();
        // 从终端/设置回来时窗口可能仍带着上一个页面的系统栏状态，重新按当前主题刷一遍。
        tintSystemBars();
        // 从设置页回来：字号/展示模式可能变了，立即重排。
        if (adapter != null && adapter.reloadPreferences()) {
            adapter.notifyItemRangeChanged(0, adapter.getItemCount());
        }
        // 收起时机改回「回答结束后」时立刻生效，不用等下一轮。
        String mode = KiluxPrefs.get(this, KiluxPrefs.COLLAPSE, "completion");
        if (lastCollapseMode != null && !lastCollapseMode.equals(mode)
            && "completion".equals(mode)
            && !"verbose".equals(KiluxPrefs.get(this, KiluxPrefs.TRANSCRIPT, "detailed"))) {
            adapter.collapseTurns();
        }
        lastCollapseMode = mode;
        refreshStats();
        refreshSessions();
        // 从设置里的新手引导返回时，内核通常已经就绪，立即写入待应用密钥。
        if (client.hasToken()) applyPendingDeepSeekKey();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        // singleTask 复用时不会再走 onCreate：从自动化任务页再跳过来要在原地处理两个 extra。
        String requestedSession = intent.getStringExtra("kilux_session");
        String requestedPrompt = intent.getStringExtra("kilux_prompt");
        if (requestedSession != null && !requestedSession.isEmpty()) {
            openSession(requestedSession, "会话");
        }
        if (requestedPrompt != null && !requestedPrompt.isEmpty()) {
            input.setText(requestedPrompt);
            input.setSelection(input.getText().length());
            input.requestFocus();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        // 临时调试：离开界面时立即推一次日志，不用等 15 秒周期。
        KiluxDebugLog.log("activity", "onStop " + session);
        KiluxDebugLog.uploadNow();
    }

    @Override
    protected void onDestroy() {
        kernelWatch.removeCallbacksAndMessages(null);
        streamTickHandler.removeCallbacksAndMessages(null);
        runningTickHandler.removeCallbacksAndMessages(null);
        client.shutdown();
        super.onDestroy();
    }

    /** 三档 preset 各自的 DSH 盾牌图形。 */
    private static int presetIcon(String preset) {
        if (preset == null) return R.drawable.ic_perm_workspace_write;
        switch (preset) {
            case "read-only":
                return R.drawable.ic_perm_read_only;
            case "danger-full-access":
                return R.drawable.ic_perm_full_access;
            default:
                return R.drawable.ic_perm_workspace_write;
        }
    }

    /** 侧栏「添加工作区」：用系统文件管理器选目录（SAF），选完在该目录开新会话。 */
    private void pickWorkspaceFolder() {
        android.content.Intent intent = new android.content.Intent(
            android.content.Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            | android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            | android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQUEST_WORKSPACE_TREE);
        } catch (android.content.ActivityNotFoundException error) {
            toast("没有可用的文件管理器");
        }
    }

    /** SAF tree URI -> 内核能用的绝对路径；Termux 自己的 DocumentsProvider 直接暴露绝对路径。 */
    private static String treeUriPath(android.net.Uri uri) {
        if (uri == null) return null;
        String docId;
        try {
            docId = android.provider.DocumentsContract.getTreeDocumentId(uri);
        } catch (Exception error) {
            return null;
        }
        if (docId == null || docId.isEmpty()) return null;
        if (docId.startsWith("/")) return docId;
        if (docId.startsWith("raw:")) return docId.substring(4);
        if (docId.startsWith("primary:")) {
            return android.os.Environment.getExternalStorageDirectory()
                + "/" + docId.substring("primary:".length());
        }
        if (docId.startsWith("home:")) {
            return android.os.Environment.getExternalStoragePublicDirectory(
                android.os.Environment.DIRECTORY_DOCUMENTS)
                + "/" + docId.substring("home:".length());
        }
        return null;
    }

    private void createSessionIn(String path) {
        client.createSession(path, new KiluxClient.Callback<String>() {
            @Override
            public void onResult(String id) {
                drawerLayout.closeDrawers();
                openSession(id, "新会话");
                refreshSessions();
            }

            @Override
            public void onError(String message) {
                toast("建会话失败：" + message);
            }
        });
    }

    /** 旧的工作区目录选择器（工作区胶囊仍用它）。 */
    private void showDirPicker(String path) {
        client.listDirs(path, new KiluxClient.Callback<KiluxClient.DirListing>() {
            @Override
            public void onResult(KiluxClient.DirListing listing) {
                java.util.List<String> labels = new ArrayList<>();
                java.util.List<String> paths = new ArrayList<>();
                if (!listing.parent.isEmpty()) {
                    labels.add("⬆  上一级");
                    paths.add(listing.parent);
                }
                for (String[] dir : listing.dirs) {
                    labels.add(dir[0]);
                    paths.add(dir[1]);
                }
                new android.app.AlertDialog.Builder(KiluxAgentActivity.this)
                    .setTitle(listing.path)
                    .setItems(labels.toArray(new String[0]), (dialog, which) ->
                        showDirPicker(paths.get(which)))
                    .setNeutralButton("在此新建会话", (dialog, which) ->
                        createSessionIn(listing.path))
                    .setNegativeButton("取消", null)
                    .show();
            }

            @Override
            public void onError(String message) {
                toast("读目录失败：" + message);
            }
        });
    }

    /** DSH 侧栏的时间标签：刚刚 / N分 / N小时 / N天 / 日期。 */
    private static String relativeTime(long updatedAt) {
        long delta = System.currentTimeMillis() - updatedAt;
        if (delta < 60_000) return "刚刚";
        if (delta < 3_600_000) return (delta / 60_000) + "分";
        if (delta < 86_400_000L) return (delta / 3_600_000) + "小时";
        if (delta < 30 * 86_400_000L) return (delta / 86_400_000L) + "天";
        return new java.text.SimpleDateFormat("M月d日", java.util.Locale.getDefault())
            .format(new java.util.Date(updatedAt));
    }

    /** 会话行的菜单动作：置顶 / 重命名 / 分叉 / 复制 ID / 在应用中打开 / 归档。 */
    private void onSessionAction(KiluxClient.SessionRow row, int action) {
        switch (action) {
            case KiluxSessionMenu.ACTION_PIN:
                patchSession(row, null, !row.pinned, null);
                break;
            case KiluxSessionMenu.ACTION_RENAME:
                renameSession(row);
                break;
            case KiluxSessionMenu.ACTION_FORK:
                client.fork(row.id, -1, new KiluxClient.Callback<String>() {
                    @Override
                    public void onResult(String id) {
                        toast("已分叉");
                        refreshSessions();
                        openSession(id, "分叉会话");
                    }

                    @Override
                    public void onError(String message) {
                        toast("分叉失败：" + message);
                    }
                });
                break;
            case KiluxSessionMenu.ACTION_COPY_MARKDOWN:
                copySessionMarkdown(row.id);
                break;
            case KiluxSessionMenu.ACTION_COPY_ID: {
                android.content.ClipboardManager clipboard = (android.content.ClipboardManager)
                    getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                if (clipboard != null) {
                    clipboard.setPrimaryClip(
                        android.content.ClipData.newPlainText("Session ID", row.id));
                    toast("已复制 " + row.id);
                }
                break;
            }
            case KiluxSessionMenu.ACTION_OPEN_IN_APP: {
                Intent intent = new Intent(this, FileManagerActivity.class);
                if (!row.workspace.isEmpty()) {
                    intent.putExtra(FileManagerActivity.EXTRA_START_DIR, row.workspace);
                }
                startActivity(intent);
                break;
            }
            default:
                patchSession(row, null, null, !row.archived);
                break;
        }
    }

    private void patchSession(KiluxClient.SessionRow row, String title, Boolean pinned,
                              Boolean archived) {
        client.patchSession(row.id, title, pinned, archived, new KiluxClient.Callback<Void>() {
            @Override
            public void onResult(Void value) {
                refreshSessions();
            }

            @Override
            public void onError(String message) {
                toast(message);
            }
        });
    }

    private void renameSession(KiluxClient.SessionRow row) {
        EditText field = new EditText(this);
        field.setText(row.title);
        field.setSelection(field.getText().length());
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        field.setPadding(pad, pad / 2, pad, pad / 2);
        new android.app.AlertDialog.Builder(this)
            .setTitle("重命名会话")
            .setView(field)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", (dialog, which) ->
                patchSession(row, field.getText().toString(), null, null))
            .show();
    }

    private void confirmDelete(KiluxClient.SessionRow row) {
        new android.app.AlertDialog.Builder(this)
            .setTitle("删除会话？")
            .setMessage(row.title)
            .setNegativeButton("取消", null)
            .setPositiveButton("删除", (dialog, which) -> client.deleteSession(row.id,
                new KiluxClient.Callback<Void>() {
                    @Override
                    public void onResult(Void value) {
                        if (row.id.equals(session)) {
                            session = "";
                            newSession();
                        }
                        refreshSessions();
                    }

                    @Override
                    public void onError(String message) {
                        toast(message);
                    }
                }))
            .show();
    }

        /** 侧栏会话列表：按工作区分组，行内带状态点与删除/置顶动作。 */
    private final class KiluxSessionAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private static final int TYPE_GROUP = 100;
        private final List<Object> entries = new ArrayList<>();
        private final List<KiluxClient.SessionRow> rows = new ArrayList<>();
        private final java.util.Set<String> collapsed = new java.util.HashSet<>();
        private final java.util.Map<String, Integer> manualOrder = new java.util.HashMap<>();
        private String current = "";
        private String filterText = "";
        private int groupBy = KiluxViewOptionsMenu.GROUP_WORKSPACE;
        private int orderBy = KiluxViewOptionsMenu.ORDER_UPDATED;
        private int archivedFilter = KiluxViewOptionsMenu.ARCHIVE_HIDE;

        /** 分组标题行：key 负责折叠，label 显示，depth 用于「按工作区树」的缩进。 */
        private final class GroupHeader {
            final String key;
            final String label;
            final int depth;
            /** 真实工作区的目录；没有对应目录的伪分组为 null。 */
            final String workspace;

            GroupHeader(String key, String label, int depth, String workspace) {
                this.key = key;
                this.label = label;
                this.depth = depth;
                this.workspace = workspace;
            }
        }

        void submit(List<KiluxClient.SessionRow> next) {
            rows.clear();
            rows.addAll(next);
            rebuild();
            notifyDataSetChanged();
        }

        void setCurrent(String id) {
            current = id;
            notifyDataSetChanged();
        }

        void filter(String needle) {
            filterText = needle;
            rebuild();
            notifyDataSetChanged();
        }

        /** 分组 / 排序 / 归档筛选（DSH 的视图选项）。 */
        void setViewOptions(int groupBy, int orderBy, int archivedFilter) {
            this.groupBy = groupBy;
            this.orderBy = orderBy;
            this.archivedFilter = archivedFilter;
            rebuild();
            notifyDataSetChanged();
        }

        /** 手动排序：逗号分隔的会话 id，按出现顺序排。 */
        void setManualOrder(String csv) {
            manualOrder.clear();
            if (csv == null || csv.isEmpty()) return;
            String[] ids = csv.split(",");
            for (int index = 0; index < ids.length; index += 1) {
                String id = ids[index].trim();
                if (!id.isEmpty()) manualOrder.put(id, index);
            }
        }

        /** 路径最后一段，DSH 的「按工作区」标题。 */
        private String lastSegment(KiluxClient.SessionRow row) {
            String name = row.workspace.isEmpty() ? "workspace" : row.workspace;
            int slash = name.lastIndexOf('/');
            return slash >= 0 ? name.substring(slash + 1) : name;
        }

        /** 相对 home 的路径（`~` / `~/kilux-workspace`），DSH 的「按工作区树」标题。 */
        private String relativePath(KiluxClient.SessionRow row) {
            String workspace = row.workspace;
            if (workspace.isEmpty()) return "workspace";
            String home = com.termux.shared.termux.TermuxConstants.TERMUX_HOME_DIR_PATH;
            if (workspace.equals(home)) return "~";
            if (workspace.startsWith(home + "/")) return "~/" + workspace.substring(home.length() + 1);
            return workspace;
        }

        private String groupKey(KiluxClient.SessionRow row) {
            switch (groupBy) {
                case KiluxViewOptionsMenu.GROUP_TREE:
                    return relativePath(row);
                case KiluxViewOptionsMenu.GROUP_FLAT:
                    return "";
                default:
                    return lastSegment(row);
            }
        }

        private int treeDepth(String label) {
            int depth = 0;
            for (int index = 0; index < label.length(); index += 1) {
                if (label.charAt(index) == '/') depth += 1;
            }
            return Math.min(depth, 4);
        }

        private boolean archivedVisible(KiluxClient.SessionRow row) {
            if (archivedFilter == KiluxViewOptionsMenu.ARCHIVE_HIDE) return !row.archived;
            if (archivedFilter == KiluxViewOptionsMenu.ARCHIVE_ONLY) return row.archived;
            return true;
        }

        /** 置顶优先；手动排序按记录的顺序，其余按最近更新。 */
        private int compareRows(KiluxClient.SessionRow left, KiluxClient.SessionRow right) {
            if (left.pinned != right.pinned) return left.pinned ? -1 : 1;
            if (orderBy == KiluxViewOptionsMenu.ORDER_MANUAL) {
                int leftIndex = manualOrder.getOrDefault(left.id, Integer.MAX_VALUE);
                int rightIndex = manualOrder.getOrDefault(right.id, Integer.MAX_VALUE);
                if (leftIndex != rightIndex) return Integer.compare(leftIndex, rightIndex);
            }
            return Long.compare(right.updatedAt, left.updatedAt);
        }

        /** 当前会话是否在这个分组里（决定文件夹图标的蓝色高亮）。 */
        private boolean groupActive(String key) {
            for (KiluxClient.SessionRow row : rows) {
                if (!row.id.equals(current)) continue;
                return key.equals(groupKey(row));
            }
            return false;
        }

        /** 先按归档筛选与搜索过滤，再按分组 / 排序摊平成条目；收起的分组只留标题行。 */
        private void rebuild() {
            entries.clear();
            List<KiluxClient.SessionRow> visible = new ArrayList<>();
            for (KiluxClient.SessionRow row : rows) {
                if (!archivedVisible(row)) continue;
                if (!filterText.isEmpty()
                    && !row.title.toLowerCase(java.util.Locale.ROOT).contains(filterText)) continue;
                visible.add(row);
            }
            if (groupBy == KiluxViewOptionsMenu.GROUP_FLAT) {
                visible.sort(this::compareRows);
                entries.addAll(visible);
                return;
            }
            java.util.LinkedHashMap<String, List<KiluxClient.SessionRow>> groups =
                new java.util.LinkedHashMap<>();
            for (KiluxClient.SessionRow row : visible) {
                groups.computeIfAbsent(groupKey(row), key -> new ArrayList<>()).add(row);
            }
            List<String> keys = new ArrayList<>(groups.keySet());
            if (groupBy == KiluxViewOptionsMenu.GROUP_TREE) {
                // 父目录排在子目录前，读起来才是树。
                keys.sort(String::compareTo);
            }
            for (String key : keys) {
                List<KiluxClient.SessionRow> members = groups.get(key);
                members.sort(this::compareRows);
                KiluxClient.SessionRow first = members.get(0);
                String baseLabel = groupBy == KiluxViewOptionsMenu.GROUP_TREE
                    ? relativePath(first) : lastSegment(first);
                String alias = workspaceAlias(first.workspace);
                String label = groupBy == KiluxViewOptionsMenu.GROUP_TREE || alias.isEmpty()
                    ? baseLabel : alias;
                entries.add(new GroupHeader(key, label,
                    groupBy == KiluxViewOptionsMenu.GROUP_TREE ? treeDepth(label) : 0,
                    first.workspace));
                // 搜索时强制展开，否则折叠的分组只显示标题。
                if (!filterText.isEmpty() || !collapsed.contains(key)) {
                    entries.addAll(members);
                }
            }
        }

        /** 拖动换位：只允许同一分组、同一置顶段内的会话互换，并记住新顺序。 */
        boolean moveRow(int from, int to) {
            if (from < 0 || to < 0 || from >= entries.size() || to >= entries.size()) return false;
            if (from == to) return true;
            Object source = entries.get(from);
            Object target = entries.get(to);
            if (!(source instanceof KiluxClient.SessionRow)
                || !(target instanceof KiluxClient.SessionRow)) return false;
            KiluxClient.SessionRow left = (KiluxClient.SessionRow) source;
            KiluxClient.SessionRow right = (KiluxClient.SessionRow) target;
            if (left.pinned != right.pinned) return false;
            String key = groupKey(left);
            if (!key.equals(groupKey(right))) return false;
            entries.add(to, entries.remove(from));
            int index = 0;
            for (Object entry : entries) {
                if (!(entry instanceof KiluxClient.SessionRow)) continue;
                KiluxClient.SessionRow row = (KiluxClient.SessionRow) entry;
                if (key.equals(groupKey(row))) manualOrder.put(row.id, index++);
            }
            persistManualOrder();
            notifyItemMoved(from, to);
            return true;
        }

        /** 把手动顺序写回偏好：按当前顺序排好的会话 id 列表。 */
        private void persistManualOrder() {
            List<KiluxClient.SessionRow> ordered = new ArrayList<>(rows);
            ordered.sort((left, right) -> Integer.compare(
                manualOrder.getOrDefault(left.id, Integer.MAX_VALUE),
                manualOrder.getOrDefault(right.id, Integer.MAX_VALUE)));
            StringBuilder csv = new StringBuilder();
            for (KiluxClient.SessionRow row : ordered) {
                if (!manualOrder.containsKey(row.id)) continue;
                if (csv.length() > 0) csv.append(',');
                csv.append(row.id);
            }
            KiluxPrefs.put(KiluxAgentActivity.this, KiluxPrefs.SIDEBAR_MANUAL, csv.toString());
        }

        private int dp(float value) {
            return Math.round(value * getResources().getDisplayMetrics().density);
        }

        @Override
        public int getItemViewType(int position) {
            return entries.get(position) instanceof GroupHeader ? TYPE_GROUP : 0;
        }

        @Override
        public int getItemCount() {
            return entries.size();
        }

        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            if (viewType == TYPE_GROUP) {
                return new RecyclerView.ViewHolder(
                    getLayoutInflater().inflate(R.layout.item_workspace_group, parent, false)) {
                };
            }
            return new RecyclerView.ViewHolder(
                getLayoutInflater().inflate(R.layout.item_session, parent, false)) {
            };
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
            Object entry = entries.get(position);
            if (entry instanceof GroupHeader) {
                GroupHeader header = (GroupHeader) entry;
                View group = holder.itemView;
                ((TextView) group.findViewById(R.id.kilux_group_name)).setText(header.label);
                // 「按工作区树」按路径深度缩进，父目录在最左边。
                group.setPadding(dp(16 + header.depth * 12), dp(6), dp(8), dp(6));
                // 三种状态：展开且在用的工作区分组是蓝色打开的文件夹，展开但不在用是灰色打开的，
                // 收起是灰色闭合的（DSH 的 folderActive / folder-open / folder-close）。
                boolean open = !filterText.isEmpty() || !collapsed.contains(header.key);
                boolean active = open && groupActive(header.key);
                ImageView icon = group.findViewById(R.id.kilux_group_icon);
                icon.setImageResource(open ? R.drawable.ic_dsh_folder_open : R.drawable.ic_dsh_folder_close);
                icon.setColorFilter(getColor(active
                    ? R.color.kilux_workspace_active : R.color.kilux_secondary));
                group.setContentDescription(
                    (open ? "收起工作区 " : "展开工作区 ") + header.label);
                View workspaceMenu = group.findViewById(R.id.kilux_group_menu);
                View workspaceNew = group.findViewById(R.id.kilux_group_new);
                boolean realWorkspace = header.workspace != null && !header.workspace.isEmpty();
                workspaceMenu.setVisibility(realWorkspace ? View.VISIBLE : View.GONE);
                workspaceNew.setVisibility(realWorkspace ? View.VISIBLE : View.GONE);
                if (realWorkspace) {
                    ((android.widget.ImageButton) workspaceMenu)
                        .setColorFilter(getColor(R.color.kilux_secondary));
                    ((android.widget.ImageButton) workspaceNew)
                        .setColorFilter(getColor(R.color.kilux_secondary));
                    workspaceMenu.setOnClickListener(view -> KiluxWorkspaceMenu.show(
                        KiluxAgentActivity.this, workspaceMenu,
                        action -> {
                            if (action == KiluxWorkspaceMenu.ACTION_NEW) {
                                newSessionIn(header.workspace);
                            } else if (action == KiluxWorkspaceMenu.ACTION_COPY) {
                                copyWorkspacePath(header.workspace);
                            } else if (action == KiluxWorkspaceMenu.ACTION_RENAME) {
                                renameWorkspace(header.workspace, header.label);
                            }
                        }));
                    workspaceNew.setOnClickListener(view -> newSessionIn(header.workspace));
                }
                group.setOnClickListener(view -> {
                    if (!filterText.isEmpty()) return;
                    if (!collapsed.remove(header.key)) collapsed.add(header.key);
                    rebuild();
                    notifyDataSetChanged();
                });
                return;
            }
            KiluxClient.SessionRow row = (KiluxClient.SessionRow) entry;
            View root = holder.itemView;
            TextView title = root.findViewById(R.id.kilux_session_title);
            title.setText(row.title);
            title.setTextColor(getColor(row.archived ? R.color.kilux_tertiary : R.color.kilux_text));
            boolean active = row.id.equals(current);
            root.setBackgroundResource(active ? R.drawable.bg_session_active : 0);

            // 状态点：等待审批 → 琥珀；运行中 → 旋转圆环；有未读 → 绿；否则不显示。
            KiluxStatusDotView dot = root.findViewById(R.id.kilux_session_dot);
            if (row.pendingApproval) {
                dot.setState(KiluxStatusDotView.STATE_WARNING);
            } else if (row.running) {
                dot.setState(KiluxStatusDotView.STATE_ONGOING);
            } else if (row.unread && !active) {
                // 正在看的会话永远不显示未读点：DSH 的当前会话就是已读。
                dot.setState(KiluxStatusDotView.STATE_DONE);
            } else {
                dot.setState(KiluxStatusDotView.STATE_NONE);
            }

            // 静止内容：相对时间 + 置顶标记。
            TextView time = root.findViewById(R.id.kilux_session_time);
            time.setText(relativeTime(row.updatedAt));
            time.setVisibility(active ? View.GONE : View.VISIBLE);
            root.findViewById(R.id.kilux_session_pin_resting)
                .setVisibility(row.pinned && !active ? View.VISIBLE : View.GONE);

            // 行内动作：选中时出现（DSH 的 rowActions）。
            View more = root.findViewById(R.id.kilux_session_more);
            View archive = root.findViewById(R.id.kilux_session_archive);
            ImageButton pin = root.findViewById(R.id.kilux_session_pin);
            more.setVisibility(active ? View.VISIBLE : View.GONE);
            archive.setVisibility(active ? View.VISIBLE : View.GONE);
            pin.setVisibility(active ? View.VISIBLE : View.GONE);
            pin.setImageResource(KiluxPin.iconRes(row.pinned));
            pin.setContentDescription(KiluxPin.actionLabel(row.pinned));
            more.setOnClickListener(view -> KiluxSessionMenu.show(
                KiluxAgentActivity.this, root, row.pinned, row.archived,
                action -> onSessionAction(row, action)));
            archive.setOnClickListener(view -> patchSession(row, null, null, true));
            pin.setOnClickListener(view -> patchSession(row, null, !row.pinned, null));

            root.setOnClickListener(view -> {
                drawerLayout.closeDrawers();
                openSession(row.id, row.title);
            });
            if (orderBy == KiluxViewOptionsMenu.ORDER_MANUAL) {
                // 手动排序模式下长按用于拖动换位，不再弹会话菜单。
                root.setOnLongClickListener(null);
                root.setLongClickable(false);
            } else {
                root.setLongClickable(true);
                root.setOnLongClickListener(view -> {
                    KiluxSessionMenu.show(KiluxAgentActivity.this, root, row.pinned, row.archived,
                        action -> onSessionAction(row, action));
                    return true;
                });
            }
        }
    }
}
