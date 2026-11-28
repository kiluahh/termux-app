package com.termux.app;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * kilux-agent 的本地客户端：JSON 请求 + SSE 订阅，全部在后台线程，回调切回主线程。
 *
 * <p>这是原生界面取代 WebView 后的唯一数据通道；接口与 kilux-agent 的 `/v1` 一一对应。
 */
class KiluxClient {

    private static final String BASE = "http://127.0.0.1:7878";
    private static final int TIMEOUT_MS = 15_000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private String token = "";
    private volatile HttpURLConnection streamConnection;

    interface Callback<T> {
        void onResult(T value);

        void onError(String message);
    }

    /** 一次会话摘要。 */
    static final class SessionRow {
        final String id;
        final String title;
        final long updatedAt;
        final boolean pinned;
        final boolean archived;
        final String workspace;
        final boolean running;
        final boolean pendingApproval;
        final boolean unread;
        /** 会话创建时记录的 Agent 预设（服务端已解析成 id/title）。 */
        final String preset;
        final String presetTitle;

        SessionRow(String id, String title, long updatedAt, boolean pinned, boolean archived,
                   String workspace, boolean running, boolean pendingApproval, boolean unread,
                   String preset, String presetTitle) {
            this.id = id;
            this.title = title;
            this.updatedAt = updatedAt;
            this.pinned = pinned;
            this.archived = archived;
            this.workspace = workspace;
            this.running = running;
            this.pendingApproval = pendingApproval;
            this.unread = unread;
            this.preset = preset;
            this.presetTitle = presetTitle;
        }
    }

    /** 一条待发送附件：内核只收名字和本机路径，内容在拼请求时读取。 */
    static final class Attachment {
        final String name;
        final String path;
        final String mime;

        Attachment(String name, String path) {
            this(name, path, "");
        }

        Attachment(String name, String path, String mime) {
            this.name = name;
            this.path = path;
            this.mime = mime == null ? "" : mime;
        }
    }

    /** 权限目录与当前选择。 */
    static final class Permission {
        final String current;
        final String sandbox;
        final List<String> values = new ArrayList<>();
        final List<String> labels = new ArrayList<>();

        Permission(String current, String sandbox) {
            this.current = current;
            this.sandbox = sandbox;
        }

        String label() {
            int index = values.indexOf(current);
            return index < 0 ? current : labels.get(index);
        }
    }

    void shutdown() {
        pool.shutdownNow();
        closeStream();
    }

    /** 令牌是否已经从内核文件读到；新手引导保存的密钥要等它之后才能写。 */
    boolean hasToken() {
        return !token.isEmpty();
    }

    // ── HTTP ─────────────────────────────────────────────────────────────────

    /** 先读 kilux-agent 写在 `~/.kilux/token` 的令牌，读不到再退回 /debug 页。 */
    void loadToken(Callback<String> callback) {
        pool.execute(() -> {
            try {
                String fromFile = readTokenFile();
                if (!fromFile.isEmpty()) {
                    token = fromFile;
                    ok(callback, fromFile);
                    return;
                }
                String body = request("GET", "/debug", null, false);
                String found = "";
                for (String line : body.split("\n")) {
                    int index = line.indexOf("token: ");
                    if (index >= 0) {
                        found = line.substring(index + 7).trim();
                        break;
                    }
                }
                if (found.isEmpty()) throw new IOException("no token on /debug");
                token = found;
                ok(callback, found);
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    /** /v1/sessions 的完整响应：会话行 + 当前工作区。 */
    static final class Sessions {
        final List<SessionRow> rows = new ArrayList<>();
        String workspace = "";
    }

    void listSessions(Callback<List<SessionRow>> callback) {
        listSessionsDetailed(new Callback<Sessions>() {
            @Override
            public void onResult(Sessions value) {
                callback.onResult(value.rows);
            }

            @Override
            public void onError(String message) {
                callback.onError(message);
            }
        }, callback);
    }

    void listSessionsDetailed(Callback<Sessions> callback, Callback<List<SessionRow>> errors) {
        pool.execute(() -> {
            try {
                JSONObject body = new JSONObject(request("GET", "/v1/sessions", null, true));
                JSONArray items = body.optJSONArray("items");
                Sessions sessions = new Sessions();
                sessions.workspace = body.optString("workspace");
                List<SessionRow> rows = sessions.rows;
                if (items != null) {
                    for (int index = 0; index < items.length(); index += 1) {
                        JSONObject item = items.getJSONObject(index);
                        rows.add(new SessionRow(
                            item.optString("id"),
                            item.optString("title", "新会话"),
                            item.optLong("updatedAt"),
                            item.optBoolean("pinned"),
                            item.optBoolean("archived"),
                            item.optString("workspace"),
                            item.optBoolean("running"),
                            item.optBoolean("pendingApproval"),
                            item.optBoolean("unread"),
                            item.optString("preset"),
                            item.optString("presetTitle")));
                    }
                }
                ok(callback, sessions);
            } catch (Exception error) {
                fail(errors, error);
            }
        });
    }

    void createSession(Callback<String> callback) {
        createSession(null, callback);
    }

    /** 在指定工作区建会话；`workspace` 为空则用 daemon 默认值。 */
    void createSession(String workspace, Callback<String> callback) {
        pool.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                if (workspace != null && !workspace.isEmpty()) payload.put("workspace", workspace);
                JSONObject body = new JSONObject(request("POST", "/v1/sessions", payload.toString(), true));
                ok(callback, body.optString("id"));
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    /** 一页完整历史 turn。 */
    static final class HistoryPage {
        final List<JSONObject> events;
        final long before;
        final boolean hasMore;
        final long liveAfter;
        final boolean active;

        HistoryPage(List<JSONObject> events, long before, boolean hasMore, long liveAfter,
                    boolean active) {
            this.events = events;
            this.before = before;
            this.hasMore = hasMore;
            this.liveAfter = liveAfter;
            this.active = active;
        }
    }

    /** 一个目录的浏览结果：当前路径、上级路径、子目录。 */
    static final class DirListing {
        String path = "";
        String parent = "";
        final List<String[]> dirs = new ArrayList<>();
    }

    void listDirs(String path, Callback<DirListing> callback) {
        pool.execute(() -> {
            try {
                String suffix = path == null || path.isEmpty()
                    ? "" : "?path=" + encode(path);
                JSONObject body = new JSONObject(request("GET", "/v1/fs/dirs" + suffix, null, true));
                DirListing listing = new DirListing();
                listing.path = body.optString("path");
                listing.parent = body.optString("parent");
                org.json.JSONArray items = body.optJSONArray("items");
                if (items != null) {
                    for (int index = 0; index < items.length(); index += 1) {
                        JSONObject item = items.getJSONObject(index);
                        listing.dirs.add(new String[]{
                            item.optString("name"), item.optString("path")});
                    }
                }
                ok(callback, listing);
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    /** 尾页/向前一页：只取完整 turn，before=0 表示从末尾开始。 */
    void history(String session, long before, Callback<HistoryPage> callback) {
        pool.execute(() -> {
            Exception last = null;
            // 刚被 App 拉起时内核可能还在写新 token；旧 token 会 401。重读 token
            // 后短暂重试，避免首屏直接停在「加载失败」。
            for (int attempt = 0; attempt < 5; attempt += 1) {
                try {
                    String suffix = before > 0 ? "&before=" + before : "";
                    JSONObject body = new JSONObject(request(
                        "GET", "/v1/sessions/" + encode(session) + "/history?turns=2" + suffix,
                        null, true));
                    List<JSONObject> events = new ArrayList<>();
                    JSONArray array = body.optJSONArray("events");
                    if (array != null) {
                        for (int i = 0; i < array.length(); i += 1) {
                            events.add(array.getJSONObject(i));
                        }
                    }
                    ok(callback, new HistoryPage(
                        events,
                        body.optLong("before", 0),
                        body.optBoolean("has_more", false),
                        body.optLong("live_after", 0),
                        body.optBoolean("active", false)));
                    return;
                } catch (Exception error) {
                    last = error;
                    String message = String.valueOf(error.getMessage());
                    if (!message.startsWith("HTTP 401") || attempt == 4) break;
                    try {
                        Thread.sleep(400);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
            fail(callback, last == null ? new IOException("history failed") : last);
        });
    }

    void sendTurn(String session, String input, Callback<Void> callback) {
        sendTurn(session, input, new ArrayList<>(), callback);
    }

    void sendTurn(String session, String input, List<Attachment> attachments,
                  Callback<Void> callback) {
        pool.execute(() -> {
            try {
                String body = turnPayload(input, attachments).toString();
                request("POST", "/v1/sessions/" + encode(session) + "/turns", body, true);
                ok(callback, null);
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    /** 请求体单独抽出来，单测可以检查附件字段而不真的发 HTTP。 */
    static JSONObject turnPayload(String input, List<Attachment> attachments) throws Exception {
        JSONObject body = new JSONObject().put("input", input);
        if (attachments != null && !attachments.isEmpty()) {
            JSONArray rows = new JSONArray();
            for (Attachment attachment : attachments) {
                JSONObject row = new JSONObject()
                    .put("name", attachment.name)
                    .put("path", attachment.path);
                if (!attachment.mime.isEmpty()) row.put("mime", attachment.mime);
                rows.put(row);
            }
            body.put("attachments", rows);
        }
        return body;
    }

    void permission(String session, Callback<Permission> callback) {
        pool.execute(() -> {
            try {
                JSONObject body = new JSONObject(
                    request("GET", "/v1/sessions/" + encode(session) + "/permission", null, true));
                Permission permission = new Permission(
                    body.optString("currentValue"), body.optString("sandbox"));
                JSONArray options = body.optJSONArray("options");
                if (options != null) {
                    for (int index = 0; index < options.length(); index += 1) {
                        JSONObject option = options.getJSONObject(index);
                        String value = option.optString("value");
                        permission.values.add(value);
                        permission.labels.add(presetLabel(value, option.optString("name", value)));
                    }
                }
                ok(callback, permission);
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    /** 切权限：走和 DSH 一样的 `/permission <preset>` 命令行。 */
    void setPermission(String session, String preset, Callback<Void> callback) {
        sendTurn(session, "/permission " + preset, callback);
    }

    /** 给草稿会话换工作区（重写会话头的 workspace 字段）。 */
    void setSessionWorkspace(String session, String workspace, Callback<Void> callback) {
        pool.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("workspace", workspace);
                request("POST", "/v1/sessions/" + encode(session) + "/workspace",
                    payload.toString(), true);
                ok(callback, null);
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    /** 给当前会话换 Agent 预设（下一轮装配生效，旧会话不跟默认值走）。 */
    void setSessionPreset(String session, String preset, Callback<Void> callback) {
        pool.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("preset", preset);
                request("POST", "/v1/sessions/" + encode(session) + "/preset",
                    payload.toString(), true);
                ok(callback, null);
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    /** 重命名 / 置顶 / 归档；只提交非空字段。 */
    void patchSession(String session, String title, Boolean pinned, Boolean archived,
                      Callback<Void> callback) {
        pool.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                if (title != null) body.put("title", title);
                if (pinned != null) body.put("pinned", pinned);
                if (archived != null) body.put("archived", archived);
                request("PATCH", "/v1/sessions/" + encode(session), body.toString(), true);
                ok(callback, null);
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    /** 告诉 daemon 这个会话已经展示过：侧栏的未读点随之消失。 */
    void markRead(String session) {
        pool.execute(() -> {
            try {
                request("POST", "/v1/sessions/" + encode(session) + "/read", "{}", true);
            } catch (Exception ignored) {
                // 未读标记失败不影响阅读。
            }
        });
    }

    void deleteSession(String session, Callback<Void> callback) {
        pool.execute(() -> {
            try {
                request("DELETE", "/v1/sessions/" + encode(session), null, true);
                ok(callback, null);
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    /** 从某条消息分支出一个新会话；`through` 为日志行下标，-1 表示整段。 */
    void fork(String session, int through, Callback<String> callback) {
        pool.execute(() -> {
            try {
                String body = new JSONObject().put("through", through).toString();
                JSONObject result = new JSONObject(request(
                    "POST", "/v1/sessions/" + encode(session) + "/fork", body, true));
                ok(callback, result.optString("id"));
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    void approve(String id, boolean approved, Callback<Void> callback) {
        pool.execute(() -> {
            try {
                String body = new JSONObject().put("id", id).put("approved", approved).toString();
                request("POST", "/v1/approvals", body, true);
                ok(callback, null);
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    /** 会话规模：轮数/步数/最近一次 prompt tokens/缓存命中。 */
    static final class Stats {
        int turns;
        int steps;
        int used;
        int cacheHit;
        /** 当前模型的上下文窗口；0 表示内核没给，界面不画占比。 */
        int window;
    }

    void stats(String session, Callback<Stats> callback) {
        pool.execute(() -> {
            try {
                JSONObject body = new JSONObject(
                    request("GET", "/v1/sessions/" + encode(session) + "/stats", null, true));
                Stats stats = new Stats();
                stats.turns = body.optInt("turns");
                stats.steps = body.optInt("steps");
                stats.used = body.optInt("used");
                stats.cacheHit = body.optInt("cacheHit");
                stats.window = body.optInt("window");
                ok(callback, stats);
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    /** 运行期配置：提供商、模型、推理等级、子代理开关、API 地址、密钥是否已配置、默认权限。 */
    static final class RuntimeConfig {
        String provider = "";
        String model = "";
        String reasoning = "";
        boolean subagents = true;
        String baseUrl = "";
        boolean apiKeyConfigured;
        String preset = "";
        final List<ModelOption> models = new ArrayList<>();
    }

    /** 模型的一个推理档位（DSH 的 reasoning.efforts 项）。 */
    static final class EffortInfo {
        String id = "";
        String name = "";
        String description = "";
    }

    /** 模型可用的推理档位与默认档位。 */
    static final class ReasoningInfo {
        final List<EffortInfo> efforts = new ArrayList<>();
        String defaultEffort = "";
    }

    /** 模型选择器里的一项：提供商、模型、展示名与推理档位。 */
    static final class ModelOption {
        String provider = "";
        String providerName = "";
        String id = "";
        String name = "";
        ReasoningInfo reasoning = new ReasoningInfo();
    }

    /** 模型目录里的一行。 */
    static final class ProviderModel {
        String id = "";
        String name = "";
        long contextWindow;
        long maxTokens;
        final List<String> input = new ArrayList<>();
        ReasoningInfo reasoning = new ReasoningInfo();
    }

    /** 提供商的请求重试策略。 */
    static final class RetryPolicyInfo {
        boolean customized;
        String mode = "normal";
        int maxRetries = 5;
        long initialDelayMs = 500;
        long maxDelayMs = 10_000;
        double jitterRatio = 0.1;
        final List<String> retryableCodes = new ArrayList<>();
    }

    /** 设置页与聊天页共用的提供商视图。 */
    static final class ProviderInfo {
        String id = "";
        String displayName = "";
        String protocol = "openai-completions";
        String baseUrl = "";
        String defaultBaseUrl = "";
        String apiKeyEnv = "";
        String keySource = "missing";
        boolean keyConfigured;
        boolean envDetected;
        boolean removable;
        boolean declared;
        boolean modelsCustomized;
        boolean baseUrlConfigured;
        final List<String> apiKeyEnvNames = new ArrayList<>();
        final List<String> baseUrlEnv = new ArrayList<>();
        final List<ProviderModel> models = new ArrayList<>();
        final List<ProviderModel> defaultModels = new ArrayList<>();
        ReasoningInfo reasoning = new ReasoningInfo();
        RetryPolicyInfo retryPolicy = new RetryPolicyInfo();
    }

    /** 尚未添加的内置提供商目录项。 */
    static final class CatalogProviderInfo {
        String id = "";
        String displayName = "";
        String protocol = "openai-completions";
        String defaultBaseUrl = "";
        String apiKeyEnv = "";
        final List<String> apiKeyEnvNames = new ArrayList<>();
        final List<String> baseUrlEnv = new ArrayList<>();
    }

    /** `/v1/providers` 的快照：已添加的提供商 + 可添加的目录项。 */
    static final class ProvidersSnapshot {
        final List<ProviderInfo> providers = new ArrayList<>();
        final List<CatalogProviderInfo> catalog = new ArrayList<>();
    }

    void config(Callback<RuntimeConfig> callback) {
        config(null, callback);
    }

    /** 带会话的配置：模型/推理等级取该会话记录的选择，其余仍是全局值。 */
    void config(String session, Callback<RuntimeConfig> callback) {
        pool.execute(() -> {
            try {
                String path = "/v1/config";
                if (session != null && !session.isEmpty()) path += "?session=" + encode(session);
                JSONObject body = new JSONObject(request("GET", path, null, true));
                ok(callback, readConfig(body));
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    /** DSH 的 per-session 模型选择：只写该会话，不改进程默认值。 */
    void selectSessionModel(String session, String provider, String model, String reasoning,
                            Callback<RuntimeConfig> callback) {
        pool.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                if (provider != null) payload.put("provider", provider);
                if (model != null) payload.put("model", model);
                if (reasoning != null) payload.put("reasoning", reasoning);
                JSONObject body = new JSONObject(request(
                    "POST", "/v1/sessions/" + encode(session) + "/model",
                    payload.toString(), true));
                ok(callback, readConfig(body));
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    /** 改模型 / 推理等级 / 子代理开关 / API 地址 / 密钥 / 默认权限；只提交非空字段。 */
    void setConfig(String model, String reasoning, Boolean subagents, String baseUrl,
                   String apiKey, String preset, Callback<RuntimeConfig> callback) {
        pool.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                if (model != null) payload.put("model", model);
                if (reasoning != null) payload.put("reasoning", reasoning);
                if (subagents != null) payload.put("subagents", subagents);
                if (baseUrl != null) payload.put("baseUrl", baseUrl);
                if (apiKey != null) payload.put("apiKey", apiKey);
                if (preset != null) payload.put("preset", preset);
                JSONObject body = new JSONObject(request(
                    "PATCH", "/v1/config", payload.toString(), true));
                ok(callback, readConfig(body));
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    private static RuntimeConfig readConfig(JSONObject body) throws org.json.JSONException {
        RuntimeConfig config = new RuntimeConfig();
        config.provider = body.optString("provider");
        config.model = body.optString("model");
        config.reasoning = body.isNull("reasoning") ? "" : body.optString("reasoning");
        config.subagents = body.optBoolean("subagents", true);
        config.baseUrl = body.optString("baseUrl");
        config.apiKeyConfigured = body.optBoolean("apiKeyConfigured");
        config.preset = body.optString("preset");
        JSONArray models = body.optJSONArray("models");
        if (models != null) {
            for (int index = 0; index < models.length(); index += 1) {
                JSONObject item = models.optJSONObject(index);
                if (item == null) continue;
                ModelOption model = new ModelOption();
                model.provider = item.optString("provider");
                model.providerName = item.optString("providerName", model.provider);
                model.id = item.optString("id");
                model.name = item.optString("name", model.id);
                model.reasoning = readReasoning(item.optJSONObject("reasoning"));
                config.models.add(model);
            }
        }
        return config;
    }

    private static ReasoningInfo readReasoning(JSONObject body) {
        ReasoningInfo reasoning = new ReasoningInfo();
        if (body == null) return reasoning;
        reasoning.defaultEffort = body.optString("defaultEffort");
        JSONArray efforts = body.optJSONArray("efforts");
        if (efforts == null) return reasoning;
        for (int index = 0; index < efforts.length(); index += 1) {
            JSONObject item = efforts.optJSONObject(index);
            if (item == null) continue;
            EffortInfo effort = new EffortInfo();
            effort.id = item.optString("id");
            effort.name = item.optString("name", effort.id);
            effort.description = item.optString("description");
            reasoning.efforts.add(effort);
        }
        return reasoning;
    }

    private static List<ProviderModel> readProviderModels(JSONArray array) {
        List<ProviderModel> models = new ArrayList<>();
        if (array == null) return models;
        for (int index = 0; index < array.length(); index += 1) {
            JSONObject item = array.optJSONObject(index);
            if (item == null) continue;
            ProviderModel model = new ProviderModel();
            model.id = item.optString("id");
            model.name = item.optString("displayName", model.id);
            model.contextWindow = item.optLong("contextWindow");
            model.maxTokens = item.optLong("maxTokens");
            JSONArray input = item.optJSONArray("input");
            if (input != null) {
                for (int at = 0; at < input.length(); at += 1) {
                    model.input.add(input.optString(at));
                }
            }
            model.reasoning = readReasoning(item.optJSONObject("reasoning"));
            models.add(model);
        }
        return models;
    }

    private static ProviderInfo readProvider(JSONObject body) {
        ProviderInfo provider = new ProviderInfo();
        if (body == null) return provider;
        provider.id = body.optString("id");
        provider.displayName = body.optString("displayName", provider.id);
        provider.protocol = body.optString("protocol", "openai-completions");
        provider.baseUrl = body.optString("baseUrl");
        provider.defaultBaseUrl = body.optString("defaultBaseUrl");
        provider.apiKeyEnv = body.optString("apiKeyEnv");
        provider.keySource = body.optString("keySource", "missing");
        provider.keyConfigured = body.optBoolean("keyConfigured");
        provider.envDetected = body.optBoolean("envDetected");
        provider.removable = body.optBoolean("removable");
        provider.declared = body.optBoolean("declared");
        provider.modelsCustomized = body.optBoolean("modelsCustomized");
        provider.baseUrlConfigured = body.optBoolean("baseUrlConfigured");
        JSONArray env = body.optJSONArray("apiKeyEnvNames");
        if (env != null) {
            for (int index = 0; index < env.length(); index += 1) {
                provider.apiKeyEnvNames.add(env.optString(index));
            }
        }
        JSONArray baseEnv = body.optJSONArray("baseUrlEnv");
        if (baseEnv != null) {
            for (int index = 0; index < baseEnv.length(); index += 1) {
                provider.baseUrlEnv.add(baseEnv.optString(index));
            }
        }
        provider.models.addAll(readProviderModels(body.optJSONArray("models")));
        provider.defaultModels.addAll(readProviderModels(body.optJSONArray("defaultModels")));
        provider.reasoning = readReasoning(body.optJSONObject("reasoning"));
        JSONObject retry = body.optJSONObject("retryPolicy");
        provider.retryPolicy.customized = body.optBoolean("retryCustomized");
        if (retry != null) {
            provider.retryPolicy.mode = retry.optString("mode", "normal");
            provider.retryPolicy.maxRetries = retry.optInt("maxRetries", 5);
            JSONObject backoff = retry.optJSONObject("backoff");
            if (backoff != null) {
                provider.retryPolicy.initialDelayMs = backoff.optLong("initialDelayMs", 500);
                provider.retryPolicy.maxDelayMs = backoff.optLong("maxDelayMs", 10_000);
                provider.retryPolicy.jitterRatio = backoff.optDouble("jitterRatio", 0.1);
            }
            JSONArray codes = retry.optJSONArray("retryableCodes");
            if (codes != null) {
                for (int index = 0; index < codes.length(); index += 1) {
                    provider.retryPolicy.retryableCodes.add(codes.optString(index));
                }
            }
        }
        return provider;
    }

    /** 全部提供商与可添加的内置目录项。 */
    void providers(Callback<ProvidersSnapshot> callback) {
        pool.execute(() -> {
            try {
                JSONObject body = new JSONObject(request("GET", "/v1/providers", null, true));
                ProvidersSnapshot snapshot = new ProvidersSnapshot();
                JSONArray rows = body.optJSONArray("providers");
                if (rows != null) {
                    for (int index = 0; index < rows.length(); index += 1) {
                        snapshot.providers.add(readProvider(rows.optJSONObject(index)));
                    }
                }
                JSONArray catalog = body.optJSONArray("catalog");
                if (catalog != null) {
                    for (int index = 0; index < catalog.length(); index += 1) {
                        JSONObject item = catalog.optJSONObject(index);
                        if (item == null) continue;
                        CatalogProviderInfo entry = new CatalogProviderInfo();
                        entry.id = item.optString("id");
                        entry.displayName = item.optString("displayName", entry.id);
                        entry.protocol = item.optString("protocol");
                        entry.defaultBaseUrl = item.optString("defaultBaseUrl");
                        entry.apiKeyEnv = item.optString("apiKeyEnv");
                        snapshot.catalog.add(entry);
                    }
                }
                ok(callback, snapshot);
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    void createProvider(JSONObject body, Callback<ProviderInfo> callback) {
        pool.execute(() -> {
            try {
                JSONObject response = new JSONObject(request("POST", "/v1/providers", body.toString(), true));
                ok(callback, readProvider(response.optJSONObject("provider")));
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    void updateProvider(String id, JSONObject body, Callback<ProviderInfo> callback) {
        pool.execute(() -> {
            try {
                JSONObject response = new JSONObject(request(
                    "PATCH", "/v1/providers/" + encode(id), body.toString(), true));
                ok(callback, readProvider(response.optJSONObject("provider")));
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    void deleteProvider(String id, Callback<Void> callback) {
        pool.execute(() -> {
            try {
                request("DELETE", "/v1/providers/" + encode(id), null, true);
                ok(callback, null);
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    /** 询问提供商可用模型；草稿地址/密钥可覆盖已存值。 */
    void fetchProviderModels(String id, String protocol, String baseUrl, String apiKey,
                             Callback<List<ProviderModel>> callback) {
        pool.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                if (protocol != null && !protocol.trim().isEmpty()) payload.put("protocol", protocol.trim());
                if (baseUrl != null && !baseUrl.trim().isEmpty()) payload.put("baseUrl", baseUrl.trim());
                if (apiKey != null && !apiKey.trim().isEmpty()) payload.put("apiKey", apiKey.trim());
                JSONObject body = new JSONObject(request(
                    "POST", "/v1/providers/" + encode(id) + "/fetch-models", payload.toString(), true));
                ok(callback, readProviderModels(body.optJSONArray("models")));
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    /** 选模型/推理等级：一次提交 provider + model + reasoning。 */
    void selectModel(String provider, String model, String reasoning,
                     Callback<RuntimeConfig> callback) {
        pool.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                if (provider != null) payload.put("provider", provider);
                if (model != null) payload.put("model", model);
                if (reasoning != null) payload.put("reasoning", reasoning);
                JSONObject body = new JSONObject(request("PATCH", "/v1/config", payload.toString(), true));
                ok(callback, readConfig(body));
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    /** 停止当前轮：内核取消流式请求并拒绝等待中的审批。 */
    void cancel(String session, Callback<Void> callback) {
        pool.execute(() -> {
            try {
                request("POST", "/v1/sessions/" + encode(session) + "/cancel", null, true);
                ok(callback, null);
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    /** 插话：会话正在跑时把这条消息追加给运行中的轮次。 */
    void interject(String session, String text, Callback<Void> callback) {
        pool.execute(() -> {
            try {
                request("POST", "/v1/sessions/" + encode(session) + "/interject",
                    new JSONObject().put("input", text).toString(), true);
                ok(callback, null);
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    /** 触发一次压缩（等价于 `/compact`）。 */
    void compactSession(String session, Callback<Void> callback) {
        pool.execute(() -> {
            try {
                request("POST", "/v1/sessions/" + encode(session) + "/compact", "{}", true);
                ok(callback, null);
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    void compactionSummary(String session, int seq, Callback<String> callback) {
        pool.execute(() -> {
            try {
                JSONObject body = new JSONObject(request(
                    "GET", "/v1/sessions/" + encode(session) + "/compaction?seq=" + seq, null, true));
                ok(callback, body.optString("summary"));
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    /** 整个会话的 Markdown 副本（内核按 DSH 的导出格式生成）。 */
    void sessionMarkdown(String session, Callback<String> callback) {
        pool.execute(() -> {
            try {
                String text = request(
                    "GET", "/v1/sessions/" + encode(session) + "/markdown", null, true);
                int end = text.length();
                while (end > 0 && text.charAt(end - 1) == '\n') end -= 1;
                ok(callback, text.substring(0, end) + "\n");
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    // ── 插件 ─────────────────────────────────────────────────────────────────

    /** 插件声明的一项能力：`support` 为 native 或 none（JS 工具在原生界面不可用）。 */
    static final class Capability {
        final String kind;
        final String label;
        final String support;
        final String detail;

        Capability(String kind, String label, String support, String detail) {
            this.kind = kind;
            this.label = label;
            this.support = support;
            this.detail = detail;
        }

        boolean nativeSupport() {
            return "native".equals(support);
        }
    }

    /** 插件根目录里的一个 DSH 插件；`skills` 只含真正可被 Agent 用到的那部分。 */
    static final class PluginInfo {
        final String id;
        final String name;
        final String title;
        final String description;
        final String version;
        final String dir;
        final String compat;
        /** 开关状态会在界面上改，所以不是 final。 */
        boolean enabled;
        final List<Capability> capabilities = new ArrayList<>();
        /** 每个技能一行：「名字 — 描述」，详情弹层按行截断展示。 */
        final List<String> skillLines = new ArrayList<>();
        final List<String> rows = new ArrayList<>();

        PluginInfo(String id, String name, String title, String description, String version,
                   String dir, String compat, boolean enabled) {
            this.id = id;
            this.name = name;
            this.title = title;
            this.description = description;
            this.version = version;
            this.dir = dir;
            this.compat = compat;
            this.enabled = enabled;
        }
    }

    void listPlugins(Callback<List<PluginInfo>> callback) {
        pool.execute(() -> {
            try {
                JSONObject body = new JSONObject(request("GET", "/v1/plugins", null, true));
                List<PluginInfo> plugins = new ArrayList<>();
                JSONArray items = body.optJSONArray("plugins");
                if (items != null) {
                    for (int index = 0; index < items.length(); index += 1) {
                        plugins.add(readPlugin(items.getJSONObject(index)));
                    }
                }
                ok(callback, plugins);
            } catch (Exception error) {
                fail(callback, error);
            }
        });
    }

    /** 开关一个插件；切换后它的技能在下一轮请求生效。 */
    void togglePlugin(String id, boolean enabled, Callback<Void> callback) {
        pool.execute(() -> {
            try {
                String body = new JSONObject().put("id", id).put("enabled", enabled).toString();
                request("POST", "/v1/plugins/toggle", body, true);
                ok(callback, null);
            } catch (Exception error) {
                failPlugin(callback, error);
            }
        });
    }

    /** 从任意目录安装一个 DSH bundle，返回内核分配的插件 id。 */
    void installPlugin(String dir, Callback<String> callback) {
        pool.execute(() -> {
            try {
                String body = new JSONObject().put("dir", dir).toString();
                JSONObject result = new JSONObject(request(
                    "POST", "/v1/plugins/install", body, true));
                ok(callback, result.optString("id"));
            } catch (Exception error) {
                failPlugin(callback, error);
            }
        });
    }

    /** 只删除插件根目录里的那份拷贝，不动源目录。 */
    void uninstallPlugin(String id, Callback<Void> callback) {
        pool.execute(() -> {
            try {
                String body = new JSONObject().put("id", id).toString();
                request("POST", "/v1/plugins/uninstall", body, true);
                ok(callback, null);
            } catch (Exception error) {
                failPlugin(callback, error);
            }
        });
    }

    private static PluginInfo readPlugin(JSONObject item) throws org.json.JSONException {
        PluginInfo plugin = new PluginInfo(
            item.optString("id"),
            item.optString("name"),
            item.optString("title"),
            item.optString("description"),
            item.optString("version"),
            item.optString("dir"),
            item.optString("compat", "none"),
            item.optBoolean("enabled"));
        JSONArray capabilities = item.optJSONArray("capabilities");
        if (capabilities != null) {
            for (int index = 0; index < capabilities.length(); index += 1) {
                JSONObject capability = capabilities.getJSONObject(index);
                plugin.capabilities.add(new Capability(
                    capability.optString("kind"),
                    capability.optString("label"),
                    capability.optString("support"),
                    capability.optString("detail")));
            }
        }
        JSONArray skills = item.optJSONArray("skills");
        if (skills != null) {
            for (int index = 0; index < skills.length(); index += 1) {
                JSONObject skill = skills.getJSONObject(index);
                String name = skill.optString("name");
                String description = skill.optString("description");
                plugin.skillLines.add(description.isEmpty() ? name : name + " — " + description);
            }
        }
        JSONArray rows = item.optJSONArray("rows");
        if (rows != null) {
            for (int index = 0; index < rows.length(); index += 1) {
                plugin.rows.add(rows.optString(index));
            }
        }
        return plugin;
    }

    /** 插件的 400 响应体带 `{error}`：把这句话抽出来给界面 toast，而不是整段 HTTP 文本。 */
    private void failPlugin(Callback<?> callback, Exception error) {
        String message = String.valueOf(error.getMessage());
        int brace = message.indexOf('{');
        if (brace >= 0) {
            try {
                String detail = new JSONObject(message.substring(brace).trim()).optString("error");
                if (!detail.isEmpty()) message = detail;
            } catch (Exception ignored) {
                // 不是 JSON 错误体，保留原始消息。
            }
        }
        if (callback != null) {
            String text = message;
            main.post(() -> callback.onError(text));
        }
    }

    // ── 自动化任务 ───────────────────────────────────────────────────────────

    /** 一条自动化任务；`nextFireAt` 为 0 表示不会再跑（一次性已执行，或任务被暂停）。 */
    static final class ScheduleInfo {
        final String id;
        final String title;
        final String prompt;
        final String rrule;
        /** IANA 时区，只用于界面显示与编辑回填。 */
        final String timeZone;
        /** `new_once` 首次运行建会话并复用，`new` 每次运行新建会话。 */
        final String target;
        /** 关联工作区路径；空串表示默认工作区。 */
        final String workspace;
        /** 开关状态会在界面上改，所以不是 final。 */
        boolean enabled;
        final long nextFireAt;
        final long lastFiredAt;
        final String lastSessionId;
        final String lastError;
        /** 最近若干次投递留痕（内核最多保留 20 条）。 */
        final List<ScheduleRecord> records = new ArrayList<>();

        ScheduleInfo(String id, String title, String prompt, String rrule, String timeZone,
                     String target, String workspace, boolean enabled,
                     long nextFireAt, long lastFiredAt, String lastSessionId, String lastError) {
            this.id = id;
            this.title = title;
            this.prompt = prompt;
            this.rrule = rrule;
            this.timeZone = timeZone;
            this.target = target;
            this.workspace = workspace;
            this.enabled = enabled;
            this.nextFireAt = nextFireAt;
            this.lastFiredAt = lastFiredAt;
            this.lastSessionId = lastSessionId;
            this.lastError = lastError;
        }

        /**
         * 状态只有三档，和 DSH 的任务页一致：暂停（关掉排期）、已结束（不会再跑）、
         * 已开启（有未来的排期）。一次性任务跑完后内核保留 `enabled=true` 但把
         * `nextFireAt` 归零，所以「没有下次」就是已结束。
         */
        String status() {
            if (!enabled) return "paused";
            if (nextFireAt == 0) return "ended";
            return "active";
        }
    }

    /** 一次投递的留痕：什么时候、投进了哪个会话、有没有真的跑起来。 */
    static final class ScheduleRecord {
        final long time;
        final String sessionId;
        final boolean ok;

        ScheduleRecord(long time, String sessionId, boolean ok) {
            this.time = time;
            this.sessionId = sessionId;
            this.ok = ok;
        }
    }

    /** 内核里的全部任务，已按「下次触发」升序（不会再跑的排在最后）。 */
    void listSchedules(Callback<List<ScheduleInfo>> callback) {
        pool.execute(() -> {
            try {
                JSONObject body = new JSONObject(request("GET", "/v1/schedules", null, true));
                List<ScheduleInfo> schedules = new ArrayList<>();
                JSONArray items = body.optJSONArray("schedules");
                if (items != null) {
                    for (int index = 0; index < items.length(); index += 1) {
                        schedules.add(readSchedule(items.getJSONObject(index)));
                    }
                }
                ok(callback, schedules);
            } catch (Exception error) {
                failSchedule(callback, error);
            }
        });
    }

    /** 新建任务；`rrule` 的 DTSTART 由界面按设备本地时区换算成 epoch 毫秒。 */
    void createSchedule(String title, String prompt, String rrule, boolean enabled,
                        String timeZone, String target, String workspace,
                        Callback<ScheduleInfo> callback) {
        pool.execute(() -> {
            try {
                JSONObject payload = new JSONObject()
                    .put("title", title)
                    .put("prompt", prompt)
                    .put("rrule", rrule)
                    .put("enabled", enabled)
                    .put("timeZone", timeZone)
                    .put("target", target)
                    .put("workspace", workspace);
                JSONObject body = new JSONObject(request("POST", "/v1/schedules", payload.toString(), true));
                ok(callback, readSchedule(body.getJSONObject("schedule")));
            } catch (Exception error) {
                failSchedule(callback, error);
            }
        });
    }

    /** 改任务；`null` 的字段不提交（契约：只改给出的字段，其余保持不变）。 */
    void updateSchedule(String id, String title, String prompt, String rrule, Boolean enabled,
                        String timeZone, String target, String workspace,
                        Callback<ScheduleInfo> callback) {
        pool.execute(() -> {
            try {
                JSONObject payload = new JSONObject().put("id", id);
                if (title != null) payload.put("title", title);
                if (prompt != null) payload.put("prompt", prompt);
                if (rrule != null) payload.put("rrule", rrule);
                if (enabled != null) payload.put("enabled", enabled);
                if (timeZone != null) payload.put("timeZone", timeZone);
                if (target != null) payload.put("target", target);
                if (workspace != null) payload.put("workspace", workspace);
                JSONObject body = new JSONObject(request("PATCH", "/v1/schedules", payload.toString(), true));
                ok(callback, readSchedule(body.getJSONObject("schedule")));
            } catch (Exception error) {
                failSchedule(callback, error);
            }
        });
    }

    /** 立即投递一次（不动排期），返回投递进去的会话 id；目标会话忙时服务端回 409。 */
    void runSchedule(String id, Callback<String> callback) {
        pool.execute(() -> {
            try {
                JSONObject payload = new JSONObject().put("id", id);
                JSONObject body = new JSONObject(request(
                    "POST", "/v1/schedules/run", payload.toString(), true));
                ok(callback, body.optString("sessionId"));
            } catch (Exception error) {
                failSchedule(callback, error);
            }
        });
    }

    /** 删除任务；已经由它产生的会话保留。 */
    void deleteSchedule(String id, Callback<Void> callback) {
        pool.execute(() -> {
            try {
                JSONObject payload = new JSONObject().put("id", id);
                request("POST", "/v1/schedules/delete", payload.toString(), true);
                ok(callback, null);
            } catch (Exception error) {
                failSchedule(callback, error);
            }
        });
    }

    private static ScheduleInfo readSchedule(JSONObject item) throws org.json.JSONException {
        ScheduleInfo schedule = new ScheduleInfo(
            item.optString("id"),
            item.optString("title"),
            item.optString("prompt"),
            item.optString("rrule"),
            item.optString("timeZone"),
            item.optString("target", "new_once"),
            item.optString("workspace"),
            item.optBoolean("enabled"),
            item.optLong("nextFireAt"),
            item.optLong("lastFiredAt"),
            item.optString("lastSessionId"),
            item.optString("lastError"));
        JSONArray records = item.optJSONArray("records");
        if (records != null) {
            for (int index = 0; index < records.length(); index += 1) {
                JSONObject record = records.optJSONObject(index);
                if (record == null) continue;
                schedule.records.add(new ScheduleRecord(
                    record.optLong("time"),
                    record.optString("sessionId"),
                    record.optBoolean("ok")));
            }
        }
        return schedule;
    }

    /** 任务的 400 响应体带 `{error}`：把这句话抽出来给界面 toast，而不是整段 HTTP 文本。 */
    private void failSchedule(Callback<?> callback, Exception error) {
        String message = String.valueOf(error.getMessage());
        int brace = message.indexOf('{');
        if (brace >= 0) {
            try {
                String detail = new JSONObject(message.substring(brace).trim()).optString("error");
                if (!detail.isEmpty()) message = detail;
            } catch (Exception ignored) {
                // 不是 JSON 错误体，保留原始消息。
            }
        }
        if (callback != null) {
            String text = message;
            main.post(() -> callback.onError(text));
        }
    }

    // ── 组合：内置能力（内置插件页）+ Agent 预设 ─────────────────────────────
    //
    // 契约见 docs/agent/composition-api.md。内建能力没有用户开关：是否装配
    // 完全由 Agent 预设的 mounts 决定，页面只展示能力与挂载它的预设。

    /**
     * 内置能力（内置插件页的一行）。
     *
     * <p>故意不叫 {@code Capability}：上面插件部分的 {@link Capability} 是插件声明的一项
     * 能力（kind/label/support），两者字段完全不同，重名会让调用处读不懂。
     */
    static final class BuiltinCapability {
        final String id;
        /** 只有 `session` / `global` 两个值，对应页面的两个分组。 */
        final String group;
        final String title;
        final String description;
        /** 等宽小字，内置能力就是能力的 id。 */
        final String tag;
        /** 这个能力被哪些预设挂载（只做展示）；`global` 能力为空数组。 */
        final List<String> mountedBy = new ArrayList<>();

        BuiltinCapability(String id, String group, String title, String description, String tag) {
            this.id = id;
            this.group = group;
            this.title = title;
            this.description = description;
            this.tag = tag;
        }

        boolean sessionGroup() {
            return "session".equals(group);
        }
    }

    /** 一个 Agent 预设：一组能力 + 角色设定。`badge` 为 builtin / custom。 */
    static final class PresetInfo {
        final String id;
        final String title;
        final String badge;
        final String tag;
        final String description;
        final String persona;
        /** 内核返回的 DSH 形状 YAML（id/name/description + plugins）。 */
        final String config;
        final List<String> mounts = new ArrayList<>();
        /** 是否是「新会话默认」；切换默认后列表中只有一个是 true。 */
        boolean isDefault;

        PresetInfo(String id, String title, String badge, String tag, String description,
                   String persona, String config, boolean isDefault) {
            this.id = id;
            this.title = title;
            this.badge = badge;
            this.tag = tag;
            this.description = description;
            this.persona = persona;
            this.config = config;
            this.isDefault = isDefault;
        }

        boolean builtin() {
            return "builtin".equals(badge);
        }
    }

    /** 内置能力列表；`group` 决定落在「会话插件」还是「全局插件」分组。 */
    void listCapabilities(Callback<List<BuiltinCapability>> callback) {
        pool.execute(() -> {
            try {
                JSONObject body = new JSONObject(request("GET", "/v1/capabilities", null, true));
                List<BuiltinCapability> capabilities = new ArrayList<>();
                JSONArray items = body.optJSONArray("capabilities");
                if (items != null) {
                    for (int index = 0; index < items.length(); index += 1) {
                        capabilities.add(readBuiltinCapability(items.getJSONObject(index)));
                    }
                }
                ok(callback, capabilities);
            } catch (Exception error) {
                failComposition(callback, error);
            }
        });
    }

    /**
     * 预设列表。响应顶层的 `default` 会折进每一项的 {@link PresetInfo#isDefault}，
     * 所以调用方从列表里直接就能拿到当前默认（不用再维护一个第二返回值）。
     */
    void listPresets(Callback<List<PresetInfo>> callback) {
        pool.execute(() -> {
            try {
                JSONObject body = new JSONObject(request("GET", "/v1/presets", null, true));
                String defaultId = body.optString("default");
                List<PresetInfo> presets = new ArrayList<>();
                JSONArray items = body.optJSONArray("presets");
                if (items != null) {
                    for (int index = 0; index < items.length(); index += 1) {
                        presets.add(readPreset(items.getJSONObject(index), defaultId));
                    }
                }
                ok(callback, presets);
            } catch (Exception error) {
                failComposition(callback, error);
            }
        });
    }

    /** 新建自定义预设；返回内核分配好 id 的完整预设。 */
    void createPreset(String title, String description, String persona, List<String> mounts,
                      Callback<PresetInfo> callback) {
        pool.execute(() -> {
            try {
                JSONObject payload = new JSONObject()
                    .put("title", title)
                    .put("description", description == null ? "" : description)
                    .put("persona", persona == null ? "" : persona)
                    .put("mounts", mounts == null ? new JSONArray() : new JSONArray(mounts));
                JSONObject body = new JSONObject(request("POST", "/v1/presets", payload.toString(), true));
                ok(callback, readPreset(body.getJSONObject("preset"), ""));
            } catch (Exception error) {
                failComposition(callback, error);
            }
        });
    }

    /**
     * 编辑预设；`null` 的字段不提交（契约：只改给出的字段，其余保持不变）。
     * `mounts` 传空列表是「清空挂载」，传 null 才是「不动」。
     */
    void updatePreset(String id, String title, String description, String persona,
                      List<String> mounts, Callback<PresetInfo> callback) {
        pool.execute(() -> {
            try {
                JSONObject payload = new JSONObject().put("id", id);
                if (title != null) payload.put("title", title);
                if (description != null) payload.put("description", description);
                if (persona != null) payload.put("persona", persona);
                if (mounts != null) payload.put("mounts", new JSONArray(mounts));
                JSONObject body = new JSONObject(request("PATCH", "/v1/presets", payload.toString(), true));
                ok(callback, readPreset(body.getJSONObject("preset"), ""));
            } catch (Exception error) {
                failComposition(callback, error);
            }
        });
    }

    /** 删除自定义预设；删掉当前默认时内核会把默认回退到 standard。 */
    void deletePreset(String id, Callback<Void> callback) {
        pool.execute(() -> {
            try {
                String payload = new JSONObject().put("id", id).toString();
                request("POST", "/v1/presets/delete", payload, true);
                ok(callback, null);
            } catch (Exception error) {
                failComposition(callback, error);
            }
        });
    }

    /** 把某个预设设为新会话默认；已有会话记录了自己的预设，不受影响。 */
    void setDefaultPreset(String id, Callback<Void> callback) {
        pool.execute(() -> {
            try {
                String payload = new JSONObject().put("id", id).toString();
                request("POST", "/v1/presets/default", payload, true);
                ok(callback, null);
            } catch (Exception error) {
                failComposition(callback, error);
            }
        });
    }

    private static BuiltinCapability readBuiltinCapability(JSONObject item)
        throws org.json.JSONException {
        BuiltinCapability capability = new BuiltinCapability(
            item.optString("id"),
            item.optString("group", "session"),
            item.optString("title"),
            item.optString("description"),
            item.optString("tag"));
        JSONArray mountedBy = item.optJSONArray("mountedBy");
        if (mountedBy != null) {
            for (int index = 0; index < mountedBy.length(); index += 1) {
                capability.mountedBy.add(mountedBy.optString(index));
            }
        }
        return capability;
    }

    private static PresetInfo readPreset(JSONObject item, String defaultId)
        throws org.json.JSONException {
        String id = item.optString("id");
        PresetInfo preset = new PresetInfo(
            id,
            item.optString("title"),
            item.optString("badge", "custom"),
            item.optString("tag"),
            item.optString("description"),
            item.optString("persona"),
            item.optString("config"),
            // 顶层 default 是权威值；旧内核只给每项的 isDefault 时也能用。
            item.optBoolean("isDefault") || (!defaultId.isEmpty() && defaultId.equals(id)));
        JSONArray mounts = item.optJSONArray("mounts");
        if (mounts != null) {
            for (int index = 0; index < mounts.length(); index += 1) {
                preset.mounts.add(mounts.optString(index));
            }
        }
        return preset;
    }

    /** 组合接口的 400 响应体带 `{error}`：抽出来给界面 toast，而不是整段 HTTP 文本。 */
    private void failComposition(Callback<?> callback, Exception error) {
        String message = String.valueOf(error.getMessage());
        int brace = message.indexOf('{');
        if (brace >= 0) {
            try {
                String detail = new JSONObject(message.substring(brace).trim()).optString("error");
                if (!detail.isEmpty()) message = detail;
            } catch (Exception ignored) {
                // 不是 JSON 错误体，保留原始消息。
            }
        }
        if (callback != null) {
            String text = message;
            main.post(() -> callback.onError(text));
        }
    }

    // ── SSE ──────────────────────────────────────────────────────────────────

    /** 一条 SSE 事件；`type` 决定界面怎么处理。 */
    interface EventListener {
        void onEvent(JSONObject event);

        void onDisconnected(String message);
    }

    /** 订阅会话事件；`after` 是事件游标，0 表示从头回放（新界面正是要这个）。 */
    void stream(String session, long after, EventListener listener) {
        stream(session, after, false, listener);
    }

    /** 分页打开会话时只接 live，历史页已经走 `/history`。 */
    void streamLive(String session, long after, EventListener listener) {
        stream(session, after, true, listener);
    }

    private void stream(String session, long after, boolean live, EventListener listener) {
        closeStream();
        pool.execute(() -> {
            HttpURLConnection connection = null;
            KiluxEventCoalescer coalescer = new KiluxEventCoalescer();
            // 增量（chunk/reasoning）只在边界事件时才被 accept 冲出去；生成过程中没有边界，
            // 所以再开一条定时冲刷线程，让正文/思考在 50ms 内就能到 UI。
            final java.util.concurrent.atomic.AtomicBoolean streaming =
                new java.util.concurrent.atomic.AtomicBoolean(true);
            final long flushEveryMs = 50;
            Thread flusher = new Thread(() -> {
                while (streaming.get()) {
                    try {
                        Thread.sleep(flushEveryMs);
                    } catch (InterruptedException interrupted) {
                        return;
                    }
                    flushChunks(coalescer, listener);
                }
            }, "kilux-sse-flush");
            flusher.setDaemon(true);
            flusher.start();
            try {
                URL url = new URL(BASE + "/v1/events?session=" + encode(session) + "&after=" + after
                    + (live ? "&live=true" : ""));
                connection = (HttpURLConnection) url.openConnection();
                connection.setRequestProperty("Accept", "text/event-stream");
                connection.setRequestProperty("Authorization", "Bearer " + token);
                connection.setReadTimeout(0);
                connection.setConnectTimeout(TIMEOUT_MS);
                streamConnection = connection;
                if (connection.getResponseCode() != 200) {
                    throw new IOException("events: HTTP " + connection.getResponseCode());
                }
                try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                    StringBuilder data = new StringBuilder();
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.isEmpty()) {
                            if (data.length() > 0) {
                                dispatch(data.toString(), coalescer, listener);
                                data.setLength(0);
                            }
                            continue;
                        }
                        if (line.startsWith("data:")) {
                            data.append(line.substring(5).trim());
                        }
                    }
                }
                streaming.set(false);
                flusher.interrupt();
                flushChunks(coalescer, listener);
                main.post(() -> listener.onDisconnected("连接已断开"));
            } catch (Exception error) {
                streaming.set(false);
                flusher.interrupt();
                if (!Thread.currentThread().isInterrupted()) {
                    flushChunks(coalescer, listener);
                    String message = String.valueOf(error.getMessage());
                    main.post(() -> listener.onDisconnected(message));
                }
            } finally {
                streaming.set(false);
                flusher.interrupt();
                if (connection != null) connection.disconnect();
            }
        });
    }

    private void dispatch(String payload, KiluxEventCoalescer coalescer, EventListener listener) {
        try {
            JSONObject event = new JSONObject(payload);
            coalescer.accept(event, queued -> main.post(() -> listener.onEvent(queued)));
        } catch (Exception ignored) {
            // 非 JSON 帧（keep-alive 之类）直接跳过。
        }
    }

    /** SSE 结束时把最后一批正文先投到主线程，再投断线回调，保持顺序。 */
    private void flushChunks(KiluxEventCoalescer coalescer, EventListener listener) {
        coalescer.flush(queued -> main.post(() -> listener.onEvent(queued)));
    }

    void closeStream() {
        HttpURLConnection connection = streamConnection;
        streamConnection = null;
        if (connection != null) {
            try {
                connection.disconnect();
            } catch (Exception ignored) {
                // 已经断开。
            }
        }
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    /** kilux-agent 启动时把令牌写进 `$HOME/.kilux/token`，同 uid 的应用可以直接读。 */
    private static String readTokenFile() {
        try {
            java.io.File file = new java.io.File(
                com.termux.shared.termux.TermuxConstants.TERMUX_HOME_DIR_PATH, ".kilux/token");
            if (!file.isFile()) return "";
            return new String(java.nio.file.Files.readAllBytes(file.toPath()),
                StandardCharsets.UTF_8).trim();
        } catch (Exception ignored) {
            return "";
        }
    }

    /** 401 说明 kilux-agent 重启换了令牌：重读文件并重试一次。 */
    private String request(String method, String path, String body, boolean authorized) throws IOException {
        try {
            return requestOnce(method, path, body, authorized);
        } catch (IOException error) {
            if (!authorized || !String.valueOf(error.getMessage()).startsWith("HTTP 401")) throw error;
            String refreshed = readTokenFile();
            if (refreshed.isEmpty() || refreshed.equals(token)) throw error;
            token = refreshed;
            return requestOnce(method, path, body, authorized);
        }
    }

    private String requestOnce(String method, String path, String body, boolean authorized) throws IOException {
        if (authorized && token.isEmpty()) token = readTokenFile();
        HttpURLConnection connection = (HttpURLConnection) new URL(BASE + path).openConnection();
        connection.setRequestMethod(method);
        connection.setConnectTimeout(TIMEOUT_MS);
        connection.setReadTimeout(TIMEOUT_MS);
        connection.setRequestProperty("Accept", "application/json");
        if (authorized) connection.setRequestProperty("Authorization", "Bearer " + token);
        if (body != null) {
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json");
            try (OutputStream out = connection.getOutputStream()) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
        }
        int status = connection.getResponseCode();
        InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
        StringBuilder text = new StringBuilder();
        if (stream != null) {
            try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) text.append(line).append('\n');
            }
        }
        connection.disconnect();
        if (status >= 400) throw new IOException("HTTP " + status + ": " + text);
        return text.toString();
    }

    /** DSH 的中文档位名；未知 preset 用服务端给的 name。 */
    private static String presetLabel(String value, String fallback) {
        switch (value) {
            case "read-only":
                return "仅可查看";
            case "workspace-write":
                return "工作区内修改";
            case "danger-full-access":
                return "完全权限";
            default:
                return fallback;
        }
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (Exception error) {
            return value;
        }
    }

    private <T> void ok(Callback<T> callback, T value) {
        if (callback != null) main.post(() -> callback.onResult(value));
    }

    private void fail(Callback<?> callback, Exception error) {
        String message = error.getMessage() == null ? error.toString() : error.getMessage();
        if (callback != null) main.post(() -> callback.onError(message));
    }
}
