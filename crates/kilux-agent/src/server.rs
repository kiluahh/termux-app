//! `serve`: HTTP + SSE API for the future Android WebView front end.

use crate::agent::{self, AgentEvent, EventSink};
use crate::approval::{ApprovalRequest, Gate};
use crate::config::Config;
use crate::permission;
use crate::provider::Provider;
use crate::providers::{Registry, Resolved};
use crate::session::Session;
use anyhow::{Context, Result};
use axum::{
    extract::{Path, Query, Request, State},
    http::{header, HeaderMap, StatusCode},
    middleware::{self, Next},
    response::{
        sse::{Event as SseEvent, KeepAlive, Sse},
        IntoResponse, Response,
    },
    routing::{get, post},
    Json, Router,
};
use futures_util::{stream, Stream, StreamExt};
use serde::Deserialize;
use serde_json::{json, Value};
use std::{
    collections::{HashMap, HashSet},
    convert::Infallible,
    sync::{Arc, Mutex},
    time::{Duration, SystemTime, UNIX_EPOCH},
};
use tokio::sync::{broadcast, oneshot};
use tower_http::cors::CorsLayer;

/// 启动本地 HTTP/SSE 服务；端口为 0 时由系统分配。
pub async fn serve(cfg: Config, port: u16) -> Result<()> {
    let token = make_token();
    let listener = tokio::net::TcpListener::bind(("127.0.0.1", port))
        .await
        .with_context(|| format!("bind 127.0.0.1:{port}"))?;
    let addr = listener.local_addr().context("read listener address")?;

    let token_path = cfg.state_dir().join("token");
    let settings = crate::settings::load();
    let registry = Registry::load(&cfg.home)?;
    let state = AppState {
        cfg: Arc::new(cfg),
        registry: Arc::new(Mutex::new(registry)),
        cancellations: Arc::new(Mutex::new(HashMap::new())),
        settings: Arc::new(Mutex::new(settings)),
        token: token.clone(),
        events: EventLog::new(),
        approvals: Approvals::default(),
        busy: BusySessions::default(),
        steers: Arc::new(Mutex::new(HashMap::new())),
    };
    // The in-app client reads this file instead of scraping an HTTP page; it
    // lives beside the config, mode 600, owned by the same uid as the app.
    if let Err(err) = std::fs::write(&token_path, format!("{token}\n")) {
        eprintln!("kilux-agent: cannot write {}: {err}", token_path.display());
    } else {
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let _ = std::fs::set_permissions(&token_path, std::fs::Permissions::from_mode(0o600));
        }
    }
    eprintln!("http://127.0.0.1:{}/?token={token}", addr.port());
    eprintln!("token: {token}");

    // 自动化任务的调度循环：进程活着就一直扫，进程一停排期也不会丢（落盘）。
    spawn_scheduler(state.clone());

    axum::serve(listener, router(state))
        .await
        .context("run http server")?;
    Ok(())
}

/// 随机 token：纳秒时间戳 + 进程 id，够本地调试用。
fn make_token() -> String {
    let nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(0);
    format!("{nanos:x}{:x}", std::process::id())
}

#[derive(Clone)]
pub(crate) struct AppState {
    cfg: Arc<Config>,
    /// Provider routes and their editable model catalogs.
    registry: Arc<Mutex<Registry>>,
    /// Cancellation flags for turns currently in flight, keyed by session.
    cancellations: Arc<Mutex<HashMap<String, Arc<std::sync::atomic::AtomicBool>>>>,
    /// This server's runtime settings snapshot (provider/model/reasoning/…).
    settings: Arc<Mutex<crate::settings::Settings>>,
    token: String,
    events: EventLog,
    approvals: Approvals,
    busy: BusySessions,
    /// 插话队列，按会话分开：请求进来只入队，正在跑的轮次在步骤边界取走。
    steers: Arc<Mutex<HashMap<String, crate::agent::SteerQueue>>>,
}

impl AppState {
    /// 该会话的插话队列；第一次用到时创建，turn 结束后清空但保留句柄。
    fn steer(&self, id: &str) -> crate::agent::SteerQueue {
        self.steers
            .lock()
            .unwrap_or_else(|poison| poison.into_inner())
            .entry(id.to_string())
            .or_default()
            .clone()
    }

    /// Effective selection for one Session: its recorded model wins over the
    /// global default, so switching models in A does not repoint B.
    fn selection(&self, session: Option<&Session>) -> (Option<String>, Option<String>, Option<String>) {
        let settings = self.settings.lock().unwrap().clone();
        let recorded = session.and_then(|session| session.model_selection());
        let provider = recorded.as_ref().map(|selection| selection.provider.clone())
            .or(settings.provider);
        let model = recorded.as_ref().map(|selection| selection.model.clone())
            .or(settings.model);
        let reasoning = recorded.as_ref().and_then(|selection| selection.reasoning.clone())
            .or(settings.reasoning);
        (provider, model, reasoning)
    }

    /// The route the given Session's selection names.
    fn selected_route_for(&self, session: Option<&Session>) -> Result<Resolved> {
        let (provider_id, model_id, reasoning) = self.selection(session);
        let registry = self.registry.lock().unwrap();
        if let Some(id) = provider_id.as_deref() {
            if registry.get(id).is_none() {
                anyhow::bail!("model provider {id} is no longer configured");
            }
        }
        let (provider, model) = registry
            .selected(provider_id.as_deref(), model_id.as_deref())
            .ok_or_else(|| anyhow::anyhow!("no model provider is configured"))?;
        registry.resolve(&provider.id, &model, reasoning.as_deref())
    }

    /// The global default route (settings only).
    fn selected_route(&self) -> Result<Resolved> {
        self.selected_route_for(None)
    }

    /// A provider client bound to one Session's route.
    fn route_provider_for(&self, session: Option<&Session>) -> Result<Provider> {
        let route = self.selected_route_for(session)?;
        let mut provider = Provider::from_route(
            &route,
            route.max_tokens.unwrap_or(self.cfg.max_output_tokens),
        );
        provider.verbose = false;
        Ok(provider)
    }
}

/// Requests waiting for a UI answer, plus answers that arrived first.
///
/// A client can decide faster than the turn registers its waiter, so a
/// decision is remembered until the waiter collects it.
#[derive(Clone, Default)]
struct Approvals {
    inner: Arc<Mutex<ApprovalsInner>>,
}

#[derive(Default)]
struct ApprovalsInner {
    waiting: HashMap<String, oneshot::Sender<bool>>,
    decided: HashMap<String, bool>,
}

impl Approvals {
    /// True while some request of `session` still waits for an answer.
    ///
    /// Approval ids are `"{session}-{timestamp}"`, so the prefix identifies the
    /// owning session without carrying a second field through the agent loop.
    fn pending_for(&self, session: &str) -> bool {
        let prefix = format!("{session}-");
        self.inner
            .lock()
            .unwrap()
            .waiting
            .keys()
            .any(|id| id.starts_with(&prefix))
    }

    /// Record a decision; returns whether a live waiter received it.
    fn decide(&self, id: &str, approved: bool) -> bool {
        let mut inner = self.inner.lock().unwrap();
        match inner.waiting.remove(id) {
            Some(sender) => sender.send(approved).is_ok(),
            None => {
                inner.decided.insert(id.to_string(), approved);
                true
            }
        }
    }

    /// Deny every pending request of one session (the user stopped its turn).
    fn deny_session(&self, session: &str) {
        let prefix = format!("{session}-");
        let mut inner = self.inner.lock().unwrap();
        let ids: Vec<String> = inner
            .waiting
            .keys()
            .filter(|id| id.starts_with(&prefix))
            .cloned()
            .collect();
        for id in ids {
            if let Some(sender) = inner.waiting.remove(&id) {
                let _ = sender.send(false);
            }
        }
    }

    /// Wait for one decision; a timeout or a dropped client denies.
    async fn wait(&self, id: &str, timeout: Duration) -> bool {
        let receiver = {
            let mut inner = self.inner.lock().unwrap();
            if let Some(approved) = inner.decided.remove(id) {
                return approved;
            }
            let (sender, receiver) = oneshot::channel();
            inner.waiting.insert(id.to_string(), sender);
            receiver
        };
        match tokio::time::timeout(timeout, receiver).await {
            Ok(Ok(approved)) => approved,
            // Dropped waiter or a timeout denies, like an unanswered prompt.
            _ => false,
        }
    }

    /// The gate this process mounts for one turn.
    fn gate(&self) -> Gate {
        let approvals = self.clone();
        Arc::new(move |request: ApprovalRequest| {
            let approvals = approvals.clone();
            Box::pin(async move { approvals.wait(&request.id, Duration::from_secs(300)).await })
        })
    }
}

/// Sessions with a turn in flight; a second turn is refused, as DSH does.
#[derive(Clone, Default)]
struct BusySessions {
    inner: Arc<Mutex<HashSet<String>>>,
}

impl BusySessions {
    /// Mark a session busy; `false` when it already was.
    fn enter(&self, id: &str) -> bool {
        self.inner.lock().unwrap().insert(id.to_string())
    }

    fn leave(&self, id: &str) {
        self.inner.lock().unwrap().remove(id);
    }

    fn contains(&self, id: &str) -> bool {
        self.inner.lock().unwrap().contains(id)
    }
}

/// 进程内事件缓冲 + 广播；SSE 先读缓冲，再等广播唤醒。
#[derive(Clone)]
struct EventLog {
    buffer: Arc<Mutex<HashMap<String, Vec<Event>>>>,
    tx: broadcast::Sender<(String, Event)>,
}

impl EventLog {
    fn new() -> Self {
        let (tx, _) = broadcast::channel(256);
        Self {
            buffer: Arc::new(Mutex::new(HashMap::new())),
            tx,
        }
    }

    fn push(&self, session: &str, event: Event) {
        let mut buffer = self.buffer.lock().unwrap();
        buffer
            .entry(session.to_string())
            .or_default()
            .push(event.clone());
        drop(buffer);
        let _ = self.tx.send((session.to_string(), event));
    }

    /// 某会话从 `after` 起的所有事件（含全局下标，用于断线重连）。
    fn since(&self, session: &str, after: usize) -> Vec<(usize, Event)> {
        let buffer = self.buffer.lock().unwrap();
        buffer
            .get(session)
            .map(|events| {
                events
                    .iter()
                    .enumerate()
                    .skip(after)
                    .map(|(index, event)| (index, event.clone()))
                    .collect()
            })
            .unwrap_or_default()
    }
}

/// 推送事件；`type` 字段由 serde 打上。
#[derive(Debug, Clone, serde::Serialize)]
#[serde(tag = "type", rename_all = "snake_case")]
enum Event {
    /// `node` is the log index of the row this event came from; the client
    /// keeps it so a message can be forked at.
    User { text: String, node: usize },
    /// A steering message appended to the running turn (DSH's `steer`).
    Steer { text: String, node: usize },
    /// The user stopped the running turn from the composer.
    Cancelled,
    TurnStart,
    Chunk { text: String },
    Tool { name: String, args: String, #[serde(default)] id: String },
    ToolResult { name: String, content: String, #[serde(default)] id: String },
    Approval { request: ApprovalRequest },
    ApprovalSettled { id: String, approved: bool },
    Compacted {
        seq: usize,
        summary_event_seq: usize,
        shadowed_item_count: usize,
        shadowed_token_count: usize,
        time: u64,
    },
    Usage {
        used: usize,
        threshold: usize,
        window: usize,
        #[serde(default)]
        turns: usize,
        #[serde(default)]
        steps: usize,
        #[serde(default)]
        cache_hit: usize,
    },
    Command { name: String, text: String, ok: bool },
    /// Marks the log row the following assistant content belongs to.
    NodeMark { node: usize },
    /// Replay-only clock for the next item; live streams use the client clock.
    Time { time: u64 },
    /// Chain-of-thought delta.
    Reasoning { text: String },
    TurnEnd,
    Error { message: String },
}

impl From<AgentEvent> for Event {
    fn from(event: AgentEvent) -> Self {
        match event {
            AgentEvent::Chunk(text) => Event::Chunk { text },
            AgentEvent::Reasoning(text) => Event::Reasoning { text },
            AgentEvent::Tool { name, args, id } => Event::Tool { name, args, id },
            AgentEvent::ToolResult { name, content, id } => Event::ToolResult { name, content, id },
            AgentEvent::Approval { request } => Event::Approval { request },
            AgentEvent::ApprovalSettled { id, approved } => Event::ApprovalSettled { id, approved },
            AgentEvent::Compacted { compaction } => Event::Compacted {
                seq: compaction.seq,
                summary_event_seq: compaction.seq,
                shadowed_item_count: compaction.shadowed_items,
                shadowed_token_count: compaction.shadowed_tokens,
                time: compaction.time,
            },
            AgentEvent::Usage { used, threshold, window } => Event::Usage {
                used,
                threshold,
                window,
                turns: 0,
                steps: 0,
                cache_hit: 0,
            },
            AgentEvent::TurnEnd => Event::TurnEnd,
        }
    }
}

fn router(state: AppState) -> Router {
    let api = Router::new()
        .route("/sessions", get(list_sessions).post(create_session))
        .route("/sessions/:id/turns", post(create_turn))
        .route("/sessions/:id/interject", post(interject))
        .route("/sessions/:id/permission", get(get_permission).post(set_permission))
        .route("/sessions/:id/compact", post(compact_session))
        .route("/sessions/:id/fork", post(fork_session))
        .route("/sessions/:id", axum::routing::patch(patch_session).delete(delete_session))
        .route("/sessions/:id/stats", get(get_stats))
        .route("/sessions/:id/history", get(get_history))
        .route("/sessions/:id/read", post(mark_read))
        .route("/sessions/:id/model", post(select_session_model))
        .route("/sessions/:id/cancel", post(cancel_session))
        .route("/sessions/:id/workspace", post(set_session_workspace))
        .route("/sessions/:id/compaction", get(get_compaction))
        .route("/sessions/:id/markdown", get(get_session_markdown))
        .route("/permission", get(get_permission_catalog))
        .route("/approvals", post(decide_approval))
        .route("/events", get(get_events))
        .route("/config", get(get_config).patch(patch_config))
        .route("/providers", get(list_providers).post(create_provider))
        .route("/providers/:id", axum::routing::patch(update_provider).delete(delete_provider))
        .route("/providers/:id/fetch-models", post(fetch_provider_models))
        .route("/fs/dirs", get(list_dirs))
        .route("/plugins", get(list_plugins))
        .route("/plugins/toggle", post(toggle_plugin))
        .route("/plugins/install", post(install_plugin))
        .route("/plugins/uninstall", post(uninstall_plugin))
        .route("/capabilities", get(list_capabilities))
        .route("/presets", get(list_presets).post(create_preset).patch(patch_preset))
        .route("/presets/delete", post(delete_preset))
        .route("/presets/default", post(default_preset))
        .route("/sessions/:id/preset", post(set_session_preset))
        .route(
            "/schedules",
            get(list_schedules).post(create_schedule).patch(patch_schedule),
        )
        .route("/schedules/run", post(run_schedule))
        .route("/schedules/delete", post(delete_schedule))
        .layer(middleware::from_fn_with_state(state.clone(), require_token));

    Router::new()
        .route("/", get(index))
        .route("/debug", get(root))
        .route("/assets/*path", get(asset))
        .nest("/v1", api)
        .layer(CorsLayer::permissive())
        .with_state(state)
}

fn authorized(headers: &HeaderMap, token: &str) -> bool {
    headers
        .get(header::AUTHORIZATION)
        .and_then(|value| value.to_str().ok())
        .and_then(|value| value.strip_prefix("Bearer "))
        .map(|value| value.trim() == token)
        .unwrap_or(false)
}

async fn require_token(State(state): State<AppState>, request: Request, next: Next) -> Response {
    if authorized(request.headers(), &state.token) {
        next.run(request).await
    } else {
        error(StatusCode::UNAUTHORIZED, "missing or invalid bearer token")
    }
}

/// Serve the built frontend at `/`, injecting the run's token and API base.
///
/// The page is same-origin with the API once kilux-agent hosts it, so the injected
/// base is empty and no proxy is needed. Without a UI directory the debug page
/// stays available at `/debug` and this route says so.
async fn index(State(state): State<AppState>) -> Response {
    let file = state.cfg.ui_dir.join("index.html");
    let Ok(html) = std::fs::read_to_string(&file) else {
        return (StatusCode::NOT_FOUND, format!(
            "kilux-agent: no frontend at {} (build it and copy kilux-dist there, or set KILUX_UI_DIR). The debug page is at /debug\n",
            file.display()
        )).into_response();
    };
    let inject = format!(
        "<script>window.__KILUX_TOKEN__={};window.__KILUX_API__=\"\";</script></head>",
        serde_json::to_string(&state.token).unwrap_or_else(|_| "\"\"".to_string())
    );
    let body = if html.contains("</head>") {
        html.replacen("</head>", &inject, 1)
    } else {
        html
    };
    ([(header::CONTENT_TYPE, "text/html; charset=utf-8"),
      (header::CACHE_CONTROL, "no-store")], body).into_response()
}

/// Serve one file from the frontend's `assets/` directory.
///
/// Paths are resolved inside the UI directory only: `..` and absolute segments
/// are rejected before touching the filesystem.
async fn asset(State(state): State<AppState>, Path(path): Path<String>) -> Response {
    if path.split('/').any(|segment| segment == ".." || segment.is_empty()) {
        return error(StatusCode::BAD_REQUEST, "invalid asset path");
    }
    let file = state.cfg.ui_dir.join("assets").join(&path);
    let Ok(bytes) = std::fs::read(&file) else {
        return error(StatusCode::NOT_FOUND, "no such asset");
    };
    let content_type = content_type_of(&path);
    ([(header::CONTENT_TYPE, content_type),
      (header::CACHE_CONTROL, "public, max-age=31536000, immutable")], bytes).into_response()
}

/// Minimal extension-to-content-type map for built frontend files.
fn content_type_of(path: &str) -> &'static str {
    match path.rsplit('.').next().unwrap_or_default() {
        "js" | "mjs" => "text/javascript; charset=utf-8",
        "css" => "text/css; charset=utf-8",
        "json" => "application/json",
        "svg" => "image/svg+xml",
        "png" => "image/png",
        "jpg" | "jpeg" => "image/jpeg",
        "webp" => "image/webp",
        "gif" => "image/gif",
        "woff" => "font/woff",
        "woff2" => "font/woff2",
        "ttf" => "font/ttf",
        "wasm" => "application/wasm",
        "html" => "text/html; charset=utf-8",
        "txt" | "map" => "text/plain; charset=utf-8",
        _ => "application/octet-stream",
    }
}

/// 本地调试页：明文 token，便于手工 curl。
async fn root(State(state): State<AppState>) -> String {
    format!(
        "kilux-agent serve (debug page)\n\n\
         GET /debug?token={token}\n\
         token: {token}\n\n\
         API (Authorization: Bearer <token>):\n\
         POST /v1/sessions\n\
         GET  /v1/sessions\n\
         POST /v1/sessions/<id>/turns  {{\"input\": \"...\"}}\n\
         GET  /v1/sessions\n\
         GET  /v1/sessions/<id>/permission\n\
         POST /v1/sessions/<id>/permission  {{\"preset\": \"workspace-write\"}}\n\
         POST /v1/sessions/<id>/compact\n\
         GET  /v1/sessions/<id>/compaction?seq=<n>\n\
         POST /v1/approvals  {{\"id\": \"...\", \"approved\": true}}\n\
         GET  /v1/events?session=<id>&after=0\n\
         GET  /v1/config\n",
        token = state.token
    )
}

#[derive(Debug, serde::Deserialize, Default)]
struct CreateSessionBody {
    /// Project directory for this Session; defaults to the daemon workspace.
    workspace: Option<String>,
    /// Agent 预设 id；省略时用 `presets.json` 的默认值。
    preset: Option<String>,
}

async fn create_session(
    State(state): State<AppState>,
    body: Option<Json<CreateSessionBody>>,
) -> Response {
    let body = body.map(|Json(body)| body).unwrap_or_default();
    // 预设先校验：不能建出一个「Preset 不存在」的会话。
    if let Some(preset) = body.preset.as_deref() {
        if crate::preset::get(&state.cfg, preset.trim()).is_none() {
            return error(StatusCode::BAD_REQUEST, format!("unknown preset: {preset}"));
        }
    }
    let requested = body.workspace;
    let workspace = match requested {
        Some(path) if !path.trim().is_empty() => {
            let path = std::path::PathBuf::from(path.trim());
            if !path.is_dir() {
                return error(StatusCode::BAD_REQUEST, format!("not a directory: {}", path.display()));
            }
            std::fs::canonicalize(&path).unwrap_or(path)
        }
        _ => state.cfg.workspace.clone(),
    };
    // 复用同一工作区里已经存在的空会话（DSH 的 reuse-or-create）：连点「新会话」
    // 不会攒出一堆空壳；同一轮里把其它空壳一并删掉。
    let state_dir = state.cfg.state_dir();
    let mut reused = None;
    for id in Session::list(&state_dir).unwrap_or_default() {
        let Ok(existing) = Session::open(&state_dir, &id) else { continue };
        if !existing.is_blank() {
            continue;
        }
        let same_workspace = existing.workspace(&state.cfg.workspace) == workspace;
        if reused.is_none() && same_workspace {
            reused = Some(existing);
        } else {
            let _ = std::fs::remove_file(&existing.path);
        }
    }
    match reused.map(Ok).unwrap_or_else(|| Session::create(&state_dir, &workspace)) {
        Ok(session) => {
            // The settings screen's 权限 row decides the knobs new sessions start with.
            let preset_owned = state.settings.lock().unwrap().preset.clone();
            if let Some(preset) = preset_owned.as_deref() {
                if let Err(err) = permission::set(&state.cfg, &session, preset) {
                    eprintln!("kilux-agent: new session preset {} not applied: {err}", preset);
                }
            }
            // Agent 预设在建会话时就记下来：之后改默认值不会改写已有会话。
            let agent_preset = body
                .preset
                .as_deref()
                .map(str::trim)
                .filter(|id| !id.is_empty())
                .map(str::to_string)
                .unwrap_or_else(|| crate::preset::default_id(&state.cfg));
            if let Err(err) = session.append(&json!({
                "type": "agent/preset",
                "data": {"preset": agent_preset},
            })) {
                eprintln!("kilux-agent: cannot record agent preset {agent_preset}: {err:#}");
            }
            (StatusCode::CREATED, Json(json!({
                "id": session.id,
                "workspace": workspace.display().to_string(),
                "preset": agent_preset,
            }))).into_response()
        }
        Err(err) => error(StatusCode::INTERNAL_SERVER_ERROR, err),
    }
}

/// One directory row for the app's project picker.
async fn list_dirs(State(state): State<AppState>, Query(query): Query<DirQuery>) -> Response {
    let requested = query.path.unwrap_or_else(|| state.cfg.workspace.display().to_string());
    let root = std::path::PathBuf::from(requested);
    let root = std::fs::canonicalize(&root).unwrap_or(root);
    let Ok(entries) = std::fs::read_dir(&root) else {
        return error(StatusCode::BAD_REQUEST, format!("cannot read {}", root.display()));
    };
    let mut items: Vec<Value> = entries
        .flatten()
        .filter(|entry| entry.file_type().map(|kind| kind.is_dir()).unwrap_or(false))
        .filter_map(|entry| {
            let name = entry.file_name().to_string_lossy().to_string();
            if name.starts_with('.') {
                return None;
            }
            Some(json!({ "name": name, "path": entry.path().display().to_string() }))
        })
        .collect();
    items.sort_by(|left, right| left["name"].as_str().cmp(&right["name"].as_str()));
    let parent = root.parent().map(|path| path.display().to_string());
    Json(json!({ "path": root.display().to_string(), "parent": parent, "items": items })).into_response()
}

/// 插件报告：插件列表、兼容结论、真正生效的技能数。
async fn list_plugins(State(state): State<AppState>) -> Response {
    Json(crate::plugin::report(&state.cfg)).into_response()
}

#[derive(Deserialize)]
struct TogglePluginBody {
    id: String,
    enabled: bool,
}

/// 开/关一个插件；状态写进 `settings.json`，下一轮请求生效。
async fn toggle_plugin(
    State(state): State<AppState>,
    Json(body): Json<TogglePluginBody>,
) -> Response {
    match crate::plugin::set_enabled(&state.cfg, &body.id, body.enabled) {
        Ok(()) => Json(json!({"ok": true})).into_response(),
        Err(err) => error(StatusCode::BAD_REQUEST, err),
    }
}

#[derive(Deserialize)]
struct InstallPluginBody {
    dir: String,
}

/// 从设备上的目录安装一个 DSH bundle（拷贝进 `~/.kilux/plugins`）。
async fn install_plugin(
    State(state): State<AppState>,
    Json(body): Json<InstallPluginBody>,
) -> Response {
    let source = std::path::PathBuf::from(body.dir.trim());
    match crate::plugin::install(&state.cfg, &source) {
        Ok(id) => Json(json!({"ok": true, "id": id})).into_response(),
        Err(err) => error(StatusCode::BAD_REQUEST, err),
    }
}

#[derive(Deserialize)]
struct UninstallPluginBody {
    id: String,
}

/// 删掉插件根目录里的那份拷贝。
async fn uninstall_plugin(
    State(state): State<AppState>,
    Json(body): Json<UninstallPluginBody>,
) -> Response {
    match crate::plugin::uninstall(&state.cfg, &body.id) {
        Ok(()) => Json(json!({"ok": true})).into_response(),
        Err(err) => error(StatusCode::BAD_REQUEST, err),
    }
}

// ── 自动化任务 ──────────────────────────────────────────────────────────────

/// 任务列表 + 内核当前时间（客户端拿 `now` 判断「下次」是否已经过）。
async fn list_schedules(State(state): State<AppState>) -> Response {
    Json(crate::schedule::report(&state.cfg)).into_response()
}

#[derive(Deserialize)]
struct CreateScheduleBody {
    title: String,
    prompt: String,
    rrule: String,
    /// 省略时默认启用：新建一个任务就是要它跑。
    #[serde(default = "enabled_by_default")]
    enabled: bool,
    /// IANA 时区，只用于界面显示与编辑回填。
    #[serde(default, rename = "timeZone")]
    time_zone: String,
    /// 执行位置：`new_once`（默认）或 `new`。
    #[serde(default)]
    target: String,
    /// 关联工作区路径；空串表示默认工作区。
    #[serde(default)]
    workspace: String,
}

fn enabled_by_default() -> bool {
    true
}

/// 新建任务；标题/指令为空、标题超长、rrule 非法都是 400。
async fn create_schedule(
    State(state): State<AppState>,
    Json(body): Json<CreateScheduleBody>,
) -> Response {
    let meta = crate::schedule::Meta {
        time_zone: body.time_zone,
        target: body.target,
        workspace: body.workspace,
    };
    match crate::schedule::create_with(
        &state.cfg,
        &body.title,
        &body.prompt,
        &body.rrule,
        body.enabled,
        &meta,
    ) {
        Ok(schedule) => (StatusCode::CREATED, Json(json!({"schedule": schedule}))).into_response(),
        Err(err) => error(StatusCode::BAD_REQUEST, err),
    }
}

#[derive(Deserialize)]
struct SchedulePatchBody {
    id: String,
    #[serde(default)]
    title: Option<String>,
    #[serde(default)]
    prompt: Option<String>,
    #[serde(default)]
    rrule: Option<String>,
    #[serde(default)]
    enabled: Option<bool>,
    #[serde(default, rename = "timeZone")]
    time_zone: Option<String>,
    #[serde(default)]
    target: Option<String>,
    #[serde(default)]
    workspace: Option<String>,
}

/// 只改给出的字段；改 rrule 或重新启用会重算排期。
async fn patch_schedule(
    State(state): State<AppState>,
    Json(body): Json<SchedulePatchBody>,
) -> Response {
    let patch = crate::schedule::Patch {
        title: body.title,
        prompt: body.prompt,
        rrule: body.rrule,
        enabled: body.enabled,
        time_zone: body.time_zone,
        target: body.target,
        workspace: body.workspace,
    };
    match crate::schedule::update(&state.cfg, &body.id, &patch) {
        Ok(schedule) => Json(json!({"schedule": schedule})).into_response(),
        Err(err) => error(StatusCode::BAD_REQUEST, err),
    }
}

#[derive(Deserialize)]
struct ScheduleIdBody {
    id: String,
}

/// 立刻投递一次：和定时投递走同一条 `start_turn` 路径，但不动排期。
///
/// 用户主动点「立即运行」时审批照常走界面（和普通回合一样）；只有定时投递才用
/// 一律拒绝的 Gate，因为那时候没有界面在等审批。
async fn run_schedule(
    State(state): State<AppState>,
    Json(body): Json<ScheduleIdBody>,
) -> Response {
    let Some(schedule) = crate::schedule::find(&state.cfg, &body.id) else {
        return error(StatusCode::BAD_REQUEST, format!("unknown schedule: {}", body.id));
    };
    let last = if schedule.target == "new" {
        ""
    } else {
        schedule.last_session_id.as_str()
    };
    let session = match target_session(&state.cfg, last) {
        Ok(session) => session,
        Err(err) => return error(StatusCode::INTERNAL_SERVER_ERROR, err),
    };
    if state.busy.contains(&session.id) {
        return error(StatusCode::CONFLICT, "target session is busy");
    }
    let gate = state.approvals.gate();
    if !start_turn(&state, &session, schedule.prompt.clone(), Vec::new(), gate).await {
        return error(StatusCode::CONFLICT, "target session is busy");
    }
    // 立即运行也留一条投递记录（用户能看到「刚刚跑过」），但 nextFireAt 保持原样。
    let mut updated = schedule.clone();
    crate::schedule::mark_fired(
        &mut updated,
        crate::session::now_ms(),
        &session.id,
        true,
        "",
    );
    if let Err(err) = crate::schedule::save_one(&state.cfg, &updated) {
        eprintln!("kilux-agent: cannot save schedule {}: {err:#}", updated.id);
    }
    Json(json!({"ok": true, "sessionId": session.id})).into_response()
}

/// 删除任务：只删任务表，已经由它产生的会话保留。
async fn delete_schedule(
    State(state): State<AppState>,
    Json(body): Json<ScheduleIdBody>,
) -> Response {
    match crate::schedule::delete(&state.cfg, &body.id) {
        Ok(()) => Json(json!({"ok": true})).into_response(),
        Err(err) => error(StatusCode::BAD_REQUEST, err),
    }
}

/// 启动调度循环：每 15 秒扫一次，到点的任务投递一轮。
///
/// 用固定轮询而不是「每任务一个定时器」，是因为任务也会被外部改动（用户操作、
/// 进程重启后的旧文件）；每次都以磁盘为准，内存里不会留下过期排期。
fn spawn_scheduler(state: AppState) {
    // 启动时先修好无法自愈的排期；过期任务留给第一次扫描补投一次。
    if let Err(err) = crate::schedule::normalize(&state.cfg) {
        eprintln!("kilux-agent: cannot normalize schedules: {err:#}");
    }
    tokio::spawn(async move {
        loop {
            tokio::time::sleep(Duration::from_secs(15)).await;
            tick_schedules(&state).await;
        }
    });
}

/// 一次扫描：把到点（`nextFireAt <= now`）的任务各投递一次，然后推进排期。
///
/// 错过多次只补一次：这里不遍历每一个错过时刻，`advance` 直接把排期跳到下一个
/// 未来时刻（和 DSH 一样只投递最近一次）。
async fn tick_schedules(state: &AppState) {
    let now = crate::session::now_ms();
    let due: Vec<crate::schedule::Schedule> = crate::schedule::list(&state.cfg)
        .into_iter()
        .filter(|schedule| {
            schedule.enabled && schedule.next_fire_at != 0 && schedule.next_fire_at <= now
        })
        .collect();
    for mut schedule in due {
        // 「每次新建会话」不复用旧会话；「新建会话并复用」和过去一样接着上次的会话跑。
        let last = if schedule.target == "new" {
            ""
        } else {
            schedule.last_session_id.as_str()
        };
        // 目标的会话可能已经被用户删了：新建一个，别让任务一直报错。
        let result = match target_session(&state.cfg, last) {
            Ok(session) => {
                let gate: Gate = Arc::new(|_request| Box::pin(async { false }));
                if start_turn(state, &session, schedule.prompt.clone(), Vec::new(), gate).await {
                    Ok(session.id)
                } else {
                    Err((session.id, "target session is busy".to_string()))
                }
            }
            Err(err) => Err((String::new(), format!("cannot open a session: {err:#}"))),
        };
        let at = crate::session::now_ms();
        match result {
            Ok(session_id) => crate::schedule::mark_fired(&mut schedule, at, &session_id, true, ""),
            Err((session_id, message)) => {
                crate::schedule::mark_fired(&mut schedule, at, &session_id, false, &message)
            }
        }
        // 目标忙也要照常推进排期，否则这个任务会每 15 秒撞一次。
        crate::schedule::advance(&mut schedule, at);
        if let Err(err) = crate::schedule::save_one(&state.cfg, &schedule) {
            eprintln!("kilux-agent: cannot save schedule {}: {err:#}", schedule.id);
        }
    }
}

/// 任务的投递目标：上次的会话还在就复用，否则新建一个。
///
/// 新建的会话沿用设置页的默认权限，和手动 `POST /v1/sessions` 一致。
fn target_session(cfg: &Config, last_session_id: &str) -> Result<Session> {
    if !last_session_id.is_empty() {
        if let Ok(session) = Session::open(&cfg.state_dir(), last_session_id) {
            return Ok(session);
        }
    }
    let session = Session::create(&cfg.state_dir(), &cfg.workspace)?;
    if let Some(preset) = crate::settings::current().preset.as_deref() {
        if let Err(err) = permission::set(cfg, &session, preset) {
            eprintln!("kilux-agent: scheduled session preset {} not applied: {err}", preset);
        }
    }
    Ok(session)
}

// ── 组合系统：内置插件（能力）与 Agent 预设 ───────────────────────────────

/// 内置插件页的数据：默认预设 + 每个能力被哪些预设挂载。
async fn list_capabilities(State(state): State<AppState>) -> Response {
    Json(crate::capability::report(&state.cfg)).into_response()
}

/// Agent 预设页的数据：默认预设 + 全部预设（内置在前、自定义在后）。
async fn list_presets(State(state): State<AppState>) -> Response {
    Json(crate::preset::report(&state.cfg)).into_response()
}

#[derive(Deserialize)]
struct CreatePresetBody {
    title: String,
    #[serde(default)]
    description: String,
    #[serde(default)]
    persona: String,
    #[serde(default)]
    mounts: Vec<String>,
}

/// 新建自定义预设。
async fn create_preset(
    State(state): State<AppState>,
    Json(body): Json<CreatePresetBody>,
) -> Response {
    match crate::preset::create(
        &state.cfg,
        &body.title,
        &body.description,
        &body.persona,
        &body.mounts,
    ) {
        Ok(preset) => (StatusCode::CREATED, Json(json!({"preset": preset_json(&preset)}))).into_response(),
        Err(err) => error(StatusCode::BAD_REQUEST, err),
    }
}

#[derive(Deserialize)]
struct PatchPresetBody {
    id: String,
    #[serde(default)]
    title: Option<String>,
    #[serde(default)]
    description: Option<String>,
    #[serde(default)]
    persona: Option<String>,
    #[serde(default)]
    mounts: Option<Vec<String>>,
}

/// 只改给出的字段；内置预设不可改（它们随二进制发布）。
async fn patch_preset(State(state): State<AppState>, Json(body): Json<PatchPresetBody>) -> Response {
    match crate::preset::update(
        &state.cfg,
        &body.id,
        body.title.as_deref(),
        body.description.as_deref(),
        body.persona.as_deref(),
        body.mounts.as_deref(),
    ) {
        Ok(preset) => Json(json!({"preset": preset_json(&preset)})).into_response(),
        Err(err) => error(StatusCode::BAD_REQUEST, err),
    }
}

#[derive(Deserialize)]
struct PresetIdBody {
    id: String,
}

/// 删掉自定义预设；已产生的会话保留它记录的预设 id（装配时回退默认）。
async fn delete_preset(State(state): State<AppState>, Json(body): Json<PresetIdBody>) -> Response {
    match crate::preset::delete(&state.cfg, &body.id) {
        Ok(()) => Json(json!({"ok": true})).into_response(),
        Err(err) => error(StatusCode::BAD_REQUEST, err),
    }
}

/// 把某个预设设为新会话的默认值。
async fn default_preset(State(state): State<AppState>, Json(body): Json<PresetIdBody>) -> Response {
    match crate::preset::set_default(&state.cfg, &body.id) {
        Ok(()) => Json(json!({"ok": true, "default": crate::preset::default_id(&state.cfg)})).into_response(),
        Err(err) => error(StatusCode::BAD_REQUEST, err),
    }
}

#[derive(Deserialize)]
struct SessionWorkspaceBody {
    workspace: String,
}

/// Point a draft session at another existing workspace.
async fn set_session_workspace(
    State(state): State<AppState>,
    Path(id): Path<String>,
    Json(body): Json<SessionWorkspaceBody>,
) -> Response {
    let requested = body.workspace.trim();
    if requested.is_empty() {
        return error(StatusCode::BAD_REQUEST, "workspace is empty");
    }
    let path = match std::fs::canonicalize(requested) {
        Ok(path) if path.is_dir() => path,
        _ => return error(StatusCode::BAD_REQUEST, format!("not a directory: {requested}")),
    };
    let session = match Session::open(&state.cfg.state_dir(), &id) {
        Ok(session) => session,
        Err(err) => return error(StatusCode::NOT_FOUND, err),
    };
    match session.set_workspace(&path) {
        Ok(()) => Json(json!({
            "ok": true,
            "workspace": path.display().to_string(),
        }))
        .into_response(),
        Err(err) => error(StatusCode::INTERNAL_SERVER_ERROR, err),
    }
}

#[derive(Deserialize)]
struct SessionPresetBody {
    preset: String,
}

/// 给已有会话换 Agent 预设：记一个旋钮，下一轮装配生效。
async fn set_session_preset(
    State(state): State<AppState>,
    Path(id): Path<String>,
    Json(body): Json<SessionPresetBody>,
) -> Response {
    let preset = body.preset.trim();
    if crate::preset::get(&state.cfg, preset).is_none() {
        return error(StatusCode::BAD_REQUEST, format!("unknown preset: {preset}"));
    }
    let session = match Session::open(&state.cfg.state_dir(), &id) {
        Ok(session) => session,
        Err(err) => return error(StatusCode::NOT_FOUND, err),
    };
    // 校验 + 记旋钮都在 preset::select 里，别在这里重写一遍行格式。
    match crate::preset::select(&state.cfg, &session, preset) {
        Ok(selected) => Json(json!({"ok": true, "preset": selected.id})).into_response(),
        Err(err) => error(StatusCode::BAD_REQUEST, err),
    }
}

/// 预设的 HTTP 形状（新建/修改接口返回用，与 `GET /v1/presets` 的单条一致）。
fn preset_json(preset: &crate::preset::Preset) -> Value {
    json!({
        "id": preset.id,
        "title": preset.title,
        "badge": preset.badge,
        "tag": preset.tag,
        "description": preset.description,
        "mounts": preset.mounts,
        "persona": preset.persona,
        "isDefault": preset.is_default,
    })
}

async fn list_sessions(State(state): State<AppState>) -> Response {    let dir = state.cfg.state_dir();
    match Session::list(&dir) {
        Ok(sessions) => {
            // `items` carries what a sidebar needs; `sessions` stays for older clients.
            let mut items = Session::summaries(&dir).unwrap_or_default();
            for item in items.iter_mut() {
                let id = item.get("id").and_then(Value::as_str).unwrap_or_default().to_string();
                let opened = Session::open(&dir, &id).ok();
                let unread = opened.as_ref().map(|session| session.unread()).unwrap_or(false);
                // 会话会记录创建时的 Agent 预设；没有记录的旧会话按默认值解析。
                let recorded = opened
                    .as_ref()
                    .and_then(|session| session.knobs().agent_preset);
                let preset = crate::preset::resolve(&state.cfg, recorded.as_deref());
                if let Some(object) = item.as_object_mut() {
                    object.insert("running".to_string(), json!(state.busy.contains(&id)));
                    object.insert("pendingApproval".to_string(), json!(state.approvals.pending_for(&id)));
                    object.insert("unread".to_string(), json!(unread));
                    object.insert("preset".to_string(), json!(preset.id));
                    object.insert("presetTitle".to_string(), json!(preset.title));
                }
            }
            // Every Session runs in the daemon's workspace, so the sidebar can
            // group them under that one project.
            let workspace = state.cfg.workspace.display().to_string();
            Json(json!({"sessions": sessions, "items": items, "workspace": workspace})).into_response()
        }
        Err(err) => error(StatusCode::INTERNAL_SERVER_ERROR, err),
    }
}

#[derive(Deserialize)]
struct TurnBody {
    input: String,
    /// Files the app already copied into `~/.kilux/uploads`; the kernel reads
    /// them when it builds the provider request, so a path never appears in
    /// the conversation itself.
    #[serde(default)]
    attachments: Vec<crate::agent::Attachment>,
}

/// 插话：会话正在跑时，把用户消息写进日志，运行中的轮次在下一步读到它。
///
/// 轮次循环每一步都重新从会话日志拼 `messages`，所以追加一行就等于 DSH 的 steer，
/// 不需要额外的队列或通道。
async fn interject(
    State(state): State<AppState>,
    Path(id): Path<String>,
    Json(body): Json<TurnBody>,
) -> Response {
    let input = body.input.trim().to_string();
    if input.is_empty() {
        return error(StatusCode::BAD_REQUEST, "input is empty");
    }
    // 只用来确认会话存在：插话本身不写日志，落库交给正在跑的轮次。
    if let Err(err) = Session::open(&state.cfg.state_dir(), &id) {
        return error(StatusCode::NOT_FOUND, err);
    }
    if !state.busy.contains(&id) {
        return error(StatusCode::CONFLICT, "no open turn to interject into");
    }
    // 和 DSH 的 steer 一样只入队：轮次在下一个步骤边界统一落库。若在这里直接
    // 写日志，这一行会落进 `tool_calls` 和它的 tool_result 中间，provider 会以
    // 「each tool_use must have a single result」拒掉整条历史。
    state.steer(&id).lock().unwrap_or_else(|poison| poison.into_inner()).push(input.clone());
    // 这里不发 Steer 事件：这一行还没进日志，报不出 node；界面上由客户端在
    // POST 成功后自己插入气泡，重开会话时再按日志里的真实位置重建。
    (StatusCode::ACCEPTED, Json(json!({"ok": true, "steer": true}))).into_response()
}

#[derive(Debug, Deserialize)]
struct DirQuery {
    path: Option<String>,
}

async fn create_turn(
    State(state): State<AppState>,
    Path(id): Path<String>,
    Json(body): Json<TurnBody>,
) -> Response {
    let input = body.input.trim().to_string();
    if input.is_empty() {
        return error(StatusCode::BAD_REQUEST, "input is empty");
    }
    let session = match Session::open(&state.cfg.state_dir(), &id) {
        Ok(session) => session,
        Err(err) => return error(StatusCode::NOT_FOUND, err),
    };

    let mut cfg = (*state.cfg).clone();
    cfg.workspace = session.workspace(&state.cfg.workspace);

    // A leading slash is a client command, not a model turn: DSH routes these
    // through its command registry instead of the transcript.
    if let Some(command) = input.strip_prefix('/') {
        let (name, rest) = match command.split_once(char::is_whitespace) {
            Some((name, rest)) => (name.to_string(), rest.trim().to_string()),
            None => (command.trim().to_string(), String::new()),
        };
        let (text, ok) = run_command(&state, &cfg, &session, &name, &rest).await;
        state.events.push(&id, Event::Command { name, text, ok });
        return (StatusCode::ACCEPTED, Json(json!({"ok": true, "command": true}))).into_response();
    }

    let gate = state.approvals.gate();
    if !start_turn(&state, &session, input, body.attachments, gate).await {
        return error(StatusCode::CONFLICT, "this session already has an open turn");
    }
    (StatusCode::ACCEPTED, Json(json!({"ok": true}))).into_response()
}

/// 一条用户消息 + 一轮后台 Agent；目标会话正忙时返回 `false`，什么都不改。
///
/// 从 `create_turn` 抽出来，是因为**定时投递必须走完全相同的路径**：事件、busy 标志、
/// 会话头都一致，用户点开会话才看得到那条消息。两处各抄一份迟早会走偏。
pub(crate) async fn start_turn(
    state: &AppState,
    session: &Session,
    input: String,
    attachments: Vec<crate::agent::Attachment>,
    gate: Gate,
) -> bool {
    let session_id = session.id.clone();
    if !state.busy.enter(&session_id) {
        return false;
    }
    let node = session.log().len();
    state.events.push(&session_id, Event::User { text: input.clone(), node });
    state.events.push(&session_id, Event::TurnStart);
    let events = state.events.clone();
    let busy = state.busy.clone();
    let cancellations = state.cancellations.clone();
    let route = match state.selected_route_for(Some(session)) {
        Ok(route) => route,
        Err(err) => {
            events.push(&session_id, Event::Error { message: format!("{err:#}") });
            busy.leave(&session_id);
            return true;
        }
    };
    if route.api_key.is_empty() {
        let env = {
            let registry = state.registry.lock().unwrap();
            registry
                .get(&route.provider)
                .map(|provider| provider.api_key_env.join(" / "))
                .unwrap_or_default()
        };
        let message = if env.is_empty() {
            format!("{} 未配置 API 密钥；请在「设置 → 模型」中填写。", route.display_name)
        } else {
            format!(
                "{} 未配置 API 密钥；请在「设置 → 模型」中填写，或设置环境变量 {env}。",
                route.display_name
            )
        };
        events.push(&session_id, Event::Error { message });
        busy.leave(&session_id);
        return true;
    }
    let provider = std::sync::Arc::new(Provider::from_route(
        &route,
        route.max_tokens.unwrap_or(state.cfg.max_output_tokens),
    ));
    let cancel = Arc::new(std::sync::atomic::AtomicBool::new(false));
    state
        .cancellations
        .lock()
        .unwrap()
        .insert(session_id.clone(), cancel.clone());
    let mut cfg = (*state.cfg).clone();
    if let Some(window) = route.context_window {
        cfg.context_window = window;
    }
    cfg.workspace = session.workspace(&state.cfg.workspace);
    // Session 只是「id + 文件路径」的句柄：复制一份交给后台任务，句柄之间没有共享状态。
    let owned = Session {
        id: session_id.clone(),
        path: session.path.clone(),
    };

    let steer_queue = state.steer(&session_id);

    // 立即返回，turn 在后台跑，结果只走 SSE。
    tokio::spawn(async move {
        let sink_events = events.clone();
        let sink_session = session_id.clone();
        let sink: EventSink = Arc::new(move |event: AgentEvent| {
            sink_events.push(&sink_session, event.into());
        });
        let result = agent::run(
            &cfg,
            &provider,
            &owned,
            &input,
            &attachments,
            Some(sink),
            gate,
            Some(cancel.clone()),
            Some(steer_queue),
        )
        .await;
        if let Err(err) = result {
            if err.downcast_ref::<crate::agent::Cancelled>().is_some() {
                let _ = owned.append(&json!({
                    "type": "cancelled",
                    "data": {"time": crate::session::now_ms()},
                }));
                events.push(&session_id, Event::Cancelled);
            } else {
                let message = format!("{err:#}");
                // 把失败也写进会话日志：重开会话时用户仍能看到这一轮为什么停。
                let _ = owned.append(&json!({
                    "type": "error",
                    "data": {"message": message.clone(), "time": crate::session::now_ms()},
                }));
                events.push(&session_id, Event::Error { message });
            }
        }
        cancellations.lock().unwrap().remove(&session_id);
        busy.leave(&session_id);
    });
    true
}

/// Run one client command and return the settlement text a client shows.
async fn run_command(
    state: &AppState,
    cfg: &Config,
    session: &Session,
    name: &str,
    rest: &str,
) -> (String, bool) {
    match name {
        "permission" => {
            if rest.is_empty() {
                let access = permission::current(cfg, session);
                let names = permission::PRESETS
                    .iter()
                    .map(|preset| preset.key)
                    .collect::<Vec<_>>()
                    .join(", ");
                return (format!("current preset {} (available: {names})", access.preset), true);
            }
            match permission::set(cfg, session, rest) {
                Ok(access) => (format!("preset {}", access.preset), true),
                Err(err) => (format!("{err:#}"), false),
            }
        }
        "compact" => {
            let sink: EventSink = {
                let events = state.events.clone();
                let id = session.id.clone();
                Arc::new(move |event: AgentEvent| events.push(&id, event.into()))
            };
            let provider = match state.route_provider_for(Some(session)) {
                Ok(provider) => provider,
                Err(err) => return (format!("{err:#}"), false),
            };
            match agent::compact(cfg, &provider, session, &sink, None).await {
                Ok(Some(record)) => {
                    state.events.push(&session.id, Event::Compacted {
                        seq: record.seq,
                        summary_event_seq: record.seq,
                        shadowed_item_count: record.shadowed_items,
                        shadowed_token_count: record.shadowed_tokens,
                        time: record.time,
                    });
                    (format!("compacted {} messages", record.shadowed_items), true)
                }
                Ok(None) => ("nothing to compact".to_string(), true),
                Err(err) => (format!("{err:#}"), false),
            }
        }
        other => (format!("unknown command \"/{other}\""), false),
    }
}

/// One session's permission catalog plus its effective selection.
async fn get_permission(State(state): State<AppState>, Path(id): Path<String>) -> Response {
    let session = match Session::open(&state.cfg.state_dir(), &id) {
        Ok(session) => session,
        Err(err) => return error(StatusCode::NOT_FOUND, err),
    };
    let access = permission::current(&state.cfg, &session);
    let mut catalog = permission::catalog(&state.cfg);
    catalog["currentValue"] = json!(access.preset);
    catalog["sandbox"] = json!(access.sandbox.as_str());
    catalog["approval"] = json!(access.approval.as_str());
    Json(catalog).into_response()
}

/// The process catalog, without a session selection.
async fn get_permission_catalog(State(state): State<AppState>) -> Json<Value> {
    Json(permission::catalog(&state.cfg))
}

#[derive(Deserialize)]
struct PermissionBody {
    preset: String,
}

async fn set_permission(
    State(state): State<AppState>,
    Path(id): Path<String>,
    Json(body): Json<PermissionBody>,
) -> Response {
    let session = match Session::open(&state.cfg.state_dir(), &id) {
        Ok(session) => session,
        Err(err) => return error(StatusCode::NOT_FOUND, err),
    };
    match permission::set(&state.cfg, &session, body.preset.trim()) {
        Ok(access) => Json(json!({
            "currentValue": access.preset,
            "sandbox": access.sandbox.as_str(),
            "approval": access.approval.as_str(),
        }))
        .into_response(),
        Err(err) => error(StatusCode::BAD_REQUEST, err),
    }
}

/// 客户端刚把这个会话显示出来：记一个已读时间点，侧栏的未读点随之消失。
async fn mark_read(State(state): State<AppState>, Path(id): Path<String>) -> Response {
    let session = match Session::open(&state.cfg.state_dir(), &id) {
        Ok(session) => session,
        Err(err) => return error(StatusCode::NOT_FOUND, err),
    };
    let now = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|duration| duration.as_millis() as u64)
        .unwrap_or(0);
    match session.mark_read(now) {
        Ok(()) => Json(json!({"ok": true, "readAt": now})).into_response(),
        Err(err) => error(StatusCode::INTERNAL_SERVER_ERROR, err),
    }
}

async fn get_stats(State(state): State<AppState>, Path(id): Path<String>) -> Response {
    match Session::open(&state.cfg.state_dir(), &id) {
        Ok(session) => {
            // 上下文占比 = used / window。window 不在会话日志里，由服务端补上，客户端
            // 恢复历史时也能直接画出占比，不用等新事件。分母必须取这个会话所用模型的
            // 上下文窗口（start_turn 用的也是它），否则会拿全局默认 131072 去除 1M 窗口
            // 的模型，占比被放大 8 倍，和 DSH 的 ContextMeter 对不上。
            let window = state
                .selected_route_for(Some(&session))
                .ok()
                .and_then(|route| route.context_window)
                .unwrap_or(state.cfg.context_window);
            let mut stats = session.stats();
            stats["window"] = json!(window);
            Json(stats).into_response()
        }
        Err(err) => error(StatusCode::NOT_FOUND, err),
    }
}

#[derive(Deserialize)]
struct PatchBody {
    /// New title, `null`/absent to keep the current one.
    #[serde(default)]
    title: Option<String>,
    /// Pin flag; absent keeps the current one.
    #[serde(default)]
    pinned: Option<bool>,
    /// Archive flag; absent keeps the current one.
    #[serde(default)]
    archived: Option<bool>,
}

/// Rename / pin / archive one session (sidebar row actions).
async fn patch_session(
    State(state): State<AppState>,
    Path(id): Path<String>,
    Json(body): Json<PatchBody>,
) -> Response {
    let session = match Session::open(&state.cfg.state_dir(), &id) {
        Ok(session) => session,
        Err(err) => return error(StatusCode::NOT_FOUND, err),
    };
    if let Some(title) = body.title.as_deref() {
        let trimmed = title.trim();
        if trimmed.is_empty() {
            return error(StatusCode::BAD_REQUEST, "title is empty");
        }
        if let Err(err) = session.set_title(trimmed) {
            return error(StatusCode::INTERNAL_SERVER_ERROR, err);
        }
    }
    if let Some(pinned) = body.pinned {
        if let Err(err) = session.set_pinned(pinned) {
            return error(StatusCode::INTERNAL_SERVER_ERROR, err);
        }
    }
    if let Some(archived) = body.archived {
        if let Err(err) = session.set_archived(archived) {
            return error(StatusCode::INTERNAL_SERVER_ERROR, err);
        }
    }
    Json(session.meta()).into_response()
}

/// Delete one session file.
async fn delete_session(State(state): State<AppState>, Path(id): Path<String>) -> Response {
    let session = match Session::open(&state.cfg.state_dir(), &id) {
        Ok(session) => session,
        Err(err) => return error(StatusCode::NOT_FOUND, err),
    };
    match session.delete() {
        Ok(()) => Json(json!({"ok": true})).into_response(),
        Err(err) => error(StatusCode::INTERNAL_SERVER_ERROR, err),
    }
}

#[derive(Deserialize)]
struct ForkBody {
    /// Inclusive log index to branch at; -1 (or absent) copies everything.
    #[serde(default)]
    through: i64,
}

/// Copy a session up to one message into a fresh session (DSH's "fork here").
async fn fork_session(
    State(state): State<AppState>,
    Path(id): Path<String>,
    body: Option<Json<ForkBody>>,
) -> Response {
    let session = match Session::open(&state.cfg.state_dir(), &id) {
        Ok(session) => session,
        Err(err) => return error(StatusCode::NOT_FOUND, err),
    };
    let through = body.map(|Json(body)| body.through).unwrap_or(-1);
    let workspace = session.workspace(&state.cfg.workspace);
    match session.fork(&state.cfg.state_dir(), &workspace, through) {
        Ok(forked) => (
            StatusCode::CREATED,
            Json(json!({"id": forked.id, "from": session.id, "through": through})),
        )
            .into_response(),
        Err(err) => error(StatusCode::INTERNAL_SERVER_ERROR, err),
    }
}

#[derive(Deserialize)]
struct CompactionQuery {
    seq: Option<usize>,
}

async fn get_compaction(
    State(state): State<AppState>,
    Path(id): Path<String>,
    Query(query): Query<CompactionQuery>,
) -> Response {
    let session = match Session::open(&state.cfg.state_dir(), &id) {
        Ok(session) => session,
        Err(err) => return error(StatusCode::NOT_FOUND, err),
    };
    let record = match query.seq {
        Some(seq) => session.compaction_at(seq).ok().flatten(),
        None => session.latest_compaction().ok().flatten(),
    };
    match record {
        Some(record) => Json(json!({
            "seq": record.seq,
            "summary": record.summary,
            "shadowedItemCount": record.shadowed_items,
            "shadowedTokenCount": record.shadowed_tokens,
            "time": record.time,
        }))
        .into_response(),
        None => error(StatusCode::NOT_FOUND, "no compaction recorded"),
    }
}

/// Whole-session Markdown export (DSH's "copy session as Markdown").
async fn get_session_markdown(State(state): State<AppState>, Path(id): Path<String>) -> Response {
    let session = match Session::open(&state.cfg.state_dir(), &id) {
        Ok(session) => session,
        Err(err) => return error(StatusCode::NOT_FOUND, err),
    };
    let messages = match session.messages() {
        Ok(messages) => messages,
        Err(err) => return error(StatusCode::INTERNAL_SERVER_ERROR, err),
    };
    let path = session.path.display().to_string();
    let text = crate::markdown::format(&session.title(), &messages, Some(path.as_str()));
    (
        [(header::CONTENT_TYPE, "text/markdown; charset=utf-8")],
        text,
    )
        .into_response()
}

#[derive(Deserialize)]
struct CompactBody {
    #[serde(default)]
    #[allow(dead_code)]
    reason: Option<String>,
}

async fn compact_session(
    State(state): State<AppState>,
    Path(id): Path<String>,
    body: Option<Json<CompactBody>>,
) -> Response {
    let _ = body;
    let session = match Session::open(&state.cfg.state_dir(), &id) {
        Ok(session) => session,
        Err(err) => return error(StatusCode::NOT_FOUND, err),
    };
    if !state.busy.enter(&id) {
        return error(StatusCode::CONFLICT, "this session already has an open turn");
    }
    let mut cfg = (*state.cfg).clone();
    cfg.workspace = session.workspace(&state.cfg.workspace);
    let sink: EventSink = {
        let events = state.events.clone();
        let id = id.clone();
        Arc::new(move |event: AgentEvent| events.push(&id, event.into()))
    };
    let provider = match state.route_provider_for(Some(&session)) {
        Ok(provider) => provider,
        Err(err) => {
            state.busy.leave(&id);
            return error(StatusCode::BAD_REQUEST, err);
        }
    };
    let result = agent::compact(&cfg, &provider, &session, &sink, None).await;
    state.busy.leave(&id);
    match result {
        Ok(Some(record)) => {
            state.events.push(&id, Event::Compacted {
                seq: record.seq,
                summary_event_seq: record.seq,
                shadowed_item_count: record.shadowed_items,
                shadowed_token_count: record.shadowed_tokens,
                time: record.time,
            });
            Json(json!({"ok": true, "seq": record.seq, "shadowedItemCount": record.shadowed_items}))
                .into_response()
        }
        Ok(None) => Json(json!({"ok": true, "compacted": false})).into_response(),
        Err(err) => error(StatusCode::INTERNAL_SERVER_ERROR, err),
    }
}

#[derive(Deserialize)]
struct ApprovalBody {
    id: String,
    approved: bool,
}

async fn decide_approval(
    State(state): State<AppState>,
    Json(body): Json<ApprovalBody>,
) -> Response {
    state.approvals.decide(&body.id, body.approved);
    Json(json!({"ok": true})).into_response()
}

#[derive(Deserialize)]
struct EventsQuery {
    session: String,
    #[serde(default)]
    after: usize,
    /// 只订阅游标之后的 live 事件，不回放历史（分页接口已经给了历史页）。
    #[serde(default)]
    live: bool,
}

#[derive(Deserialize)]
struct HistoryQuery {
    #[serde(default)]
    before: Option<usize>,
    /// 一页至少包含的完整 turn 数；默认 2，和 DSH 的 turnWindow 对齐。
    #[serde(default)]
    turns: Option<usize>,
}

#[derive(serde::Serialize)]
struct HistoryPage {
    events: Vec<Event>,
    before: usize,
    has_more: bool,
    /// 从这个游标开始接 live；有内存事件时是事件数，旧磁盘会话是 0。
    live_after: usize,
    /// 尾页最后一条 turn 还没结束：客户端回退到整段流式回放，避免把半截正文
    /// 和后续 live chunk 拼成两条助手消息。
    active: bool,
}

async fn get_events(
    State(state): State<AppState>,
    Query(query): Query<EventsQuery>,
) -> Sse<impl Stream<Item = Result<SseEvent, Infallible>>> {
    // 先订阅再读缓冲，避免两者之间的窗口丢事件。
    let rx = state.events.tx.subscribe();
    let log = state.events.clone();
    let session = query.session;

    // 先把「回放」拍平成一段有界事件序列，再发 replay_end，最后接 live。
    // 客户端据此把整段历史一次性渲染并直接跳到底部，而不是逐条 notify/滚动。
    let (replay, cursor) = if query.live {
        (Vec::new(), query.after)
    } else if query.after == 0 && log.since(&session, 0).is_empty() {
        // 上一个进程留下的会话只有磁盘日志；投影成新客户端需要的 event 流。
        let events = Session::open(&state.cfg.state_dir(), &session)
            .map(|stored| recorded_events(&stored))
            .unwrap_or_default();
        (events.into_iter().enumerate().collect::<Vec<_>>(), 0)
    } else {
        let events = log.since(&session, query.after);
        let cursor = events
            .last()
            .map(|(index, _)| index + 1)
            .unwrap_or(query.after);
        (events, cursor)
    };

    let replay_stream = stream::iter(replay.into_iter().map(|(index, event)| {
        let data = serde_json::to_string(&event).unwrap_or_else(|_| "{}".to_string());
        Ok(SseEvent::default().id(index.to_string()).data(data))
    }));
    let replay_end =
        stream::once(async { Ok(SseEvent::default().data("{\"type\":\"replay_end\"}")) });

    let stream = stream::unfold(
        (cursor, rx, log, session),
        |(mut cursor, mut rx, log, session)| async move {
            loop {
                if let Some((index, event)) = log.since(&session, cursor).into_iter().next() {
                    cursor = index + 1;
                    let data = serde_json::to_string(&event).unwrap_or_else(|_| "{}".to_string());
                    let item: Result<SseEvent, Infallible> =
                        Ok(SseEvent::default().id(index.to_string()).data(data));
                    return Some((item, (cursor, rx, log, session)));
                }
                match rx.recv().await {
                    Ok(_) | Err(broadcast::error::RecvError::Lagged(_)) => {}
                    Err(broadcast::error::RecvError::Closed) => return None,
                }
            }
        },
    );

    let stream = replay_stream.chain(replay_end).chain(stream);
    Sse::new(stream).keep_alive(KeepAlive::new().interval(Duration::from_secs(15)))
}

/// 取一页完整 turn：`before=None` 表示尾页，否则取该游标之前的一页。
/// 返回 `(start, end, has_more)`，start/end 都是完整 event 序列的下标；
/// start 一定落在 TurnStart 上（没有 turn 的旧日志则从 0 开始）。
fn history_window(events: &[Event], before: Option<usize>, turns: usize) -> (usize, usize, bool) {
    let end = before.unwrap_or(events.len()).min(events.len());
    let take = turns.max(1);
    let starts: Vec<usize> = events[..end]
        .iter()
        .enumerate()
        .filter(|(_, event)| matches!(event, Event::TurnStart))
        .map(|(index, _)| index)
        .collect();
    let mut start = starts
        .get(starts.len().saturating_sub(take))
        .copied()
        .unwrap_or(0);
    // TurnStart 前面是这条用户消息（以及可能的 Time），它们属于同一页。
    if start > 0 && matches!(events[start - 1], Event::User { .. } | Event::Steer { .. }) {
        start -= 1;
        if start > 0 && matches!(events[start - 1], Event::Time { .. }) {
            start -= 1;
        }
    }
    (start, end, start > 0)
}

async fn get_history(
    State(state): State<AppState>,
    Path(id): Path<String>,
    Query(query): Query<HistoryQuery>,
) -> Response {
    let in_memory = state.events.since(&id, 0);
    let (events, live_after): (Vec<Event>, usize) = if !in_memory.is_empty() {
        let count = in_memory.len();
        (in_memory.into_iter().map(|(_, event)| event).collect(), count)
    } else {
        let events = Session::open(&state.cfg.state_dir(), &id)
            .map(|stored| recorded_events(&stored))
            .unwrap_or_default();
        (events, 0)
    };
    let (start, end, has_more) = history_window(&events, query.before, query.turns.unwrap_or(2));
    let last_turn_start = events[..end]
        .iter()
        .rposition(|event| matches!(event, Event::TurnStart));
    let last_turn_end = events[..end]
        .iter()
        .rposition(|event| matches!(event, Event::TurnEnd | Event::Cancelled | Event::Error { .. }));
    let active = last_turn_start.is_some() && last_turn_start > last_turn_end;
    Json(HistoryPage {
        events: events[start..end].to_vec(),
        before: start,
        has_more,
        live_after,
        active,
    })
    .into_response()
}

/// Text of one message's content, flattening text parts.
fn message_text(message: &Value) -> String {
    match message.get("content") {
        Some(Value::String(text)) => text.clone(),
        Some(Value::Array(parts)) => parts
            .iter()
            .filter_map(|part| part.get("text").and_then(Value::as_str))
            .collect::<Vec<_>>()
            .join(""),
        _ => String::new(),
    }
}

/// Project the recorded log onto the event stream a fresh client expects.
///
/// Tool calls, their results, compaction checkpoints and permission switches
/// all replay, so reopening a session shows the transcript it had live.
fn recorded_events(session: &Session) -> Vec<Event> {
    let mut out = Vec::new();
    let mut last_time = 0u64;
    fn push_time(out: &mut Vec<Event>, time: u64) {
        if time > 0 {
            out.push(Event::Time { time });
        }
    }
    // Tool call id → (name, arguments), so a result row can name its call.
    let mut calls: HashMap<String, (String, String)> = HashMap::new();
    let mut answered: std::collections::HashSet<String> = std::collections::HashSet::new();
    let mut open_turn = false;

    /// 没有返回结果的工具调用（回合在工具执行中被杀掉）在回放里补一条错误结果，
    /// 与请求前的修复保持一致；否则重开会话时这一行永远显示「运行中」。
    fn flush_dangling(
        out: &mut Vec<Event>,
        calls: &HashMap<String, (String, String)>,
        answered: &mut std::collections::HashSet<String>,
    ) {
        for (id, (name, _)) in calls {
            if answered.contains(id) {
                continue;
            }
            answered.insert(id.clone());
            out.push(Event::ToolResult {
                name: name.clone(),
                content: "ERROR: this tool call did not return a result (the turn was interrupted). The tool may not have run; do not assume it did.".to_string(),
                id: id.clone(),
            });
        }
    }

    for (index, row) in session.log().into_iter().enumerate() {
        match row.get("type").and_then(Value::as_str).unwrap_or_default() {
            "message" => {
                let Some(message) = row.get("message") else { continue };
                match message.get("role").and_then(Value::as_str).unwrap_or_default() {
                    "user" => {
                        let time = row.get("time").and_then(Value::as_u64).unwrap_or(0);
                        last_time = last_time.max(time);
                        push_time(&mut out, time);
                        if message.get("steer").and_then(Value::as_bool).unwrap_or(false) {
                            out.push(Event::Steer { text: message_text(message), node: index });
                        } else {
                            flush_dangling(&mut out, &calls, &mut answered);
                            out.push(Event::User { text: message_text(message), node: index });
                            out.push(Event::TurnStart);
                            open_turn = true;
                        }
                    }
                    "assistant" => {
                        flush_dangling(&mut out, &calls, &mut answered);
                        let time = row.get("time").and_then(Value::as_u64).unwrap_or(0);
                        last_time = last_time.max(time);
                        push_time(&mut out, time);
                        let text = message_text(message);
                        if !text.is_empty() {
                            out.push(Event::NodeMark { node: index });
                            out.push(Event::Chunk { text });
                        }
                        if let Some(list) = message.get("tool_calls").and_then(Value::as_array) {
                            for call in list {
                                let id = call.get("id").and_then(Value::as_str).unwrap_or_default();
                                let function = call.get("function");
                                let name = function
                                    .and_then(|f| f.get("name"))
                                    .and_then(Value::as_str)
                                    .unwrap_or("tool")
                                    .to_string();
                                let args = function
                                    .and_then(|f| f.get("arguments"))
                                    .and_then(Value::as_str)
                                    .unwrap_or("{}")
                                    .to_string();
                                calls.insert(id.to_string(), (name.clone(), args.clone()));
                                out.push(Event::Tool { name, args, id: id.to_string() });
                            }
                        } else if open_turn {
                            out.push(Event::TurnEnd);
                            open_turn = false;
                        }
                    }
                    "tool" => {
                        let id = message.get("tool_call_id").and_then(Value::as_str).unwrap_or_default();
                        answered.insert(id.to_string());
                        let (name, _) = calls
                            .get(id)
                            .cloned()
                            .unwrap_or_else(|| ("tool".to_string(), "{}".to_string()));
                        out.push(Event::ToolResult {
                            name,
                            content: message_text(message),
                            id: id.to_string(),
                        });
                    }
                    _ => {}
                }
            }
            "permission/preset" => {
                if let Some(preset) = row.get("data").and_then(|data| data.get("preset")).and_then(Value::as_str) {
                    out.push(Event::Command {
                        name: "permission".to_string(),
                        text: format!("preset {preset}"),
                        ok: true,
                    });
                }
            }
            "reasoning" => {
                if let Some(text) = row.get("data").and_then(|d| d.get("text")).and_then(Value::as_str) {
                    let time = row
                        .get("data")
                        .and_then(|data| data.get("time"))
                        .and_then(Value::as_u64)
                        .unwrap_or(0);
                    last_time = last_time.max(time);
                    push_time(&mut out, time);
                    out.push(Event::Reasoning { text: text.to_string() });
                }
            }
            "error" => {
                if let Some(message) = row.get("data").and_then(|d| d.get("message")).and_then(Value::as_str) {
                    let time = row
                        .get("data")
                        .and_then(|data| data.get("time"))
                        .and_then(Value::as_u64)
                        .unwrap_or(0);
                    last_time = last_time.max(time);
                    push_time(&mut out, time);
                    out.push(Event::Error { message: message.to_string() });
                }
            }
            "cancelled" => {
                let time = row
                    .get("data")
                    .and_then(|data| data.get("time"))
                    .and_then(Value::as_u64)
                    .unwrap_or(0);
                last_time = last_time.max(time);
                push_time(&mut out, time);
                out.push(Event::Cancelled);
            }
            "usage" => {
                let data = row.get("data");
                let stats = session.stats();
                out.push(Event::Usage {
                    used: data.and_then(|d| d.get("used")).and_then(Value::as_u64).unwrap_or(0) as usize,
                    threshold: data.and_then(|d| d.get("threshold")).and_then(Value::as_u64).unwrap_or(0) as usize,
                    window: data.and_then(|d| d.get("window")).and_then(Value::as_u64).unwrap_or(0) as usize,
                    turns: stats["turns"].as_u64().unwrap_or(0) as usize,
                    steps: stats["steps"].as_u64().unwrap_or(0) as usize,
                    cache_hit: data.and_then(|d| d.get("cacheHit")).and_then(Value::as_u64).unwrap_or(0) as usize,
                });
            }
            "compaction" => {
                let data = row.get("data");
                out.push(Event::Compacted {
                    seq: index,
                    summary_event_seq: index,
                    shadowed_item_count: data
                        .and_then(|data| data.get("shadowedItems"))
                        .and_then(Value::as_u64)
                        .unwrap_or(0) as usize,
                    shadowed_token_count: data
                        .and_then(|data| data.get("shadowedTokens"))
                        .and_then(Value::as_u64)
                        .unwrap_or(0) as usize,
                    time: data
                        .and_then(|data| data.get("time"))
                        .and_then(Value::as_u64)
                        .unwrap_or(0),
                });
            }
            _ => {}
        }
    }
    flush_dangling(&mut out, &calls, &mut answered);
    if open_turn {
        push_time(&mut out, last_time);
        out.push(Event::TurnEnd);
    }
    out
}

#[derive(Debug, serde::Deserialize, Default)]
struct PatchConfigBody {
    /// Provider route the model belongs to.
    #[serde(default)]
    provider: Option<String>,
    #[serde(default)]
    model: Option<String>,
    #[serde(default)]
    reasoning: Option<String>,
    #[serde(default)]
    subagents: Option<bool>,
    /// Legacy endpoint write; applies to the selected provider.
    #[serde(default, rename = "baseUrl")]
    base_url: Option<String>,
    /// Legacy credential write; an empty string clears the stored key.
    #[serde(default, rename = "apiKey")]
    api_key: Option<String>,
    /// Preset new sessions start from; an empty string restores the config default.
    #[serde(default)]
    preset: Option<String>,
}

/// 当前选择 + 各提供商目录；模型列表完全由注册表给出，不再写死。
fn config_json(state: &AppState, session: Option<&Session>) -> Value {
    let settings = state.settings.lock().unwrap().clone();
    let spec = crate::compaction::spec(&state.cfg);
    let (provider_id_choice, model_choice, reasoning_choice) = state.selection(session);
    let registry = state.registry.lock().unwrap();
    let mut provider_id = String::new();
    let mut model = String::new();
    let mut reasoning = String::new();
    let mut base_url = String::new();
    let mut key_configured = false;
    if let Some((provider, selected)) =
        registry.selected(provider_id_choice.as_deref(), model_choice.as_deref())
    {
        let levels = provider.resolved_reasoning(&selected);
        reasoning = levels.effective(reasoning_choice.as_deref());
        let default = crate::providers::catalog_provider(&provider.id)
            .map(|entry| entry.default_base_url);
        base_url = provider.effective_base_url(default);
        key_configured = provider.key_state().1;
        provider_id = provider.id.clone();
        model = selected;
    }
    json!({
        "provider": provider_id,
        "model": model,
        "reasoning": reasoning,
        "subagents": settings.subagents,
        "baseUrl": base_url,
        "apiKeyConfigured": key_configured,
        "models": registry.models_view(),
        "workspace": state.cfg.workspace.display().to_string(),
        "sandbox": state.cfg.default_sandbox.as_str(),
        "approval": state.cfg.default_approval.as_str(),
        "preset": settings.preset.unwrap_or_else(|| permission::default_preset(&state.cfg).to_string()),
        "contextWindow": state.cfg.context_window,
        "compactThreshold": spec.threshold_tokens,
        "compactRetain": spec.retain_tokens,
    })
}

/// 运行期设置：提供商、模型、推理等级、子代理开关；写盘后立即生效。
async fn patch_config(
    State(state): State<AppState>,
    Json(body): Json<PatchConfigBody>,
) -> Response {
    // Absent field = leave alone; an explicitly empty string = clear it.
    let provider = body.provider.as_ref().map(|value| {
        let trimmed = value.trim();
        if trimmed.is_empty() { None } else { Some(trimmed.to_string()) }
    });
    if let Some(Some(id)) = provider.as_ref() {
        let registry = state.registry.lock().unwrap();
        if registry.get(id).is_none() {
            return error(StatusCode::BAD_REQUEST, format!("unknown provider: {id}"));
        }
    }
    let model = body.model.as_ref().map(|value| {
        let trimmed = value.trim();
        if trimmed.is_empty() { None } else { Some(trimmed.to_string()) }
    });
    let reasoning = body.reasoning.as_ref().map(|value| {
        let trimmed = value.trim();
        if trimmed.is_empty() { None } else { Some(trimmed.to_string()) }
    });
    // An endpoint must be an absolute http(s) URL; blank clears the override.
    if let Some(base_url) = body.base_url.as_deref() {
        let trimmed = base_url.trim();
        if !trimmed.is_empty()
            && !(trimmed.starts_with("http://") || trimmed.starts_with("https://"))
        {
            return error(StatusCode::BAD_REQUEST, "baseUrl must start with http:// or https://");
        }
    }
    if let Some(preset) = body.preset.as_deref() {
        let trimmed = preset.trim();
        if !trimmed.is_empty() && permission::preset(trimmed).is_none() {
            return error(StatusCode::BAD_REQUEST, format!("unknown preset: {trimmed}"));
        }
    }
    let patch = crate::settings::Patch {
        provider,
        model,
        reasoning,
        subagents: body.subagents,
        base_url: None,
        api_key: None,
        preset: body.preset.map(|value| {
            if value.trim().is_empty() {
                None
            } else {
                Some(value.trim().to_string())
            }
        }),
    };
    let merged = match crate::settings::update_from(state.settings.lock().unwrap().clone(), patch) {
        Ok(settings) => settings,
        Err(err) => return error(StatusCode::INTERNAL_SERVER_ERROR, err),
    };
    *state.settings.lock().unwrap() = merged;
    // 旧客户端仍可把地址/密钥写到当前选中的提供商。
    if body.base_url.is_some() || body.api_key.is_some() {
        let settings = state.settings.lock().unwrap().clone();
        let mut registry = state.registry.lock().unwrap();
        let selected = registry
            .selected(settings.provider.as_deref(), settings.model.as_deref())
            .map(|(provider, _)| provider.id.clone());
        if let Some(id) = selected {
            let mut write = serde_json::Map::new();
            if let Some(base_url) = body.base_url.as_deref() {
                write.insert("baseUrl".into(), json!(base_url.trim()));
            }
            if let Some(api_key) = body.api_key.as_deref() {
                if api_key.trim().is_empty() {
                    write.insert("clearApiKey".into(), json!(true));
                } else {
                    write.insert("apiKey".into(), json!(api_key.trim()));
                }
            }
            if let Err(err) = registry.update(&id, &Value::Object(write)) {
                return error(StatusCode::INTERNAL_SERVER_ERROR, err);
            }
        }
    }
    Json(config_json(&state, None)).into_response()
}

#[derive(Debug, serde::Deserialize, Default)]
struct ConfigQuery {
    session: Option<String>,
}

async fn get_config(
    State(state): State<AppState>,
    Query(query): Query<ConfigQuery>,
) -> Json<Value> {
    // 不返回 api_key；带 session 时读该会话记录的模型选择。
    let session = query
        .session
        .as_deref()
        .and_then(|id| Session::open(&state.cfg.state_dir(), id).ok());
    Json(config_json(&state, session.as_ref()))
}

/// Stop the current turn: raise its flag and deny any pending approval so the
/// agent loop can leave promptly.
async fn cancel_session(State(state): State<AppState>, Path(id): Path<String>) -> Response {
    let flag = state.cancellations.lock().unwrap().get(&id).cloned();
    match flag {
        Some(flag) => {
            flag.store(true, std::sync::atomic::Ordering::Relaxed);
            state.approvals.deny_session(&id);
            Json(json!({"ok": true, "cancelled": true})).into_response()
        }
        None => error(StatusCode::CONFLICT, "no open turn to cancel"),
    }
}

#[derive(Debug, serde::Deserialize, Default)]
struct SelectModelBody {
    #[serde(default)]
    provider: Option<String>,
    #[serde(default)]
    model: Option<String>,
    #[serde(default)]
    reasoning: Option<String>,
}

/// 把模型选择记到该会话（DSH 的 per-session model selection），不改进程默认值。
async fn select_session_model(
    State(state): State<AppState>,
    Path(id): Path<String>,
    Json(body): Json<SelectModelBody>,
) -> Response {
    let session = match Session::open(&state.cfg.state_dir(), &id) {
        Ok(session) => session,
        Err(err) => return error(StatusCode::NOT_FOUND, err),
    };
    let provider_id = body.provider.unwrap_or_default().trim().to_string();
    if provider_id.is_empty() {
        return error(StatusCode::BAD_REQUEST, "provider is required");
    }
    let (model, effort) = {
        let registry = state.registry.lock().unwrap();
        let Some(provider) = registry.get(&provider_id) else {
            return error(StatusCode::BAD_REQUEST, format!("unknown provider: {provider_id}"));
        };
        let model = body
            .model
            .map(|value| value.trim().to_string())
            .filter(|value| !value.is_empty())
            .or_else(|| provider.default_model().map(str::to_string));
        let Some(model) = model else {
            return error(StatusCode::BAD_REQUEST, "provider has no model to select");
        };
        let levels = provider.resolved_reasoning(&model);
        (model, levels.effective(body.reasoning.as_deref()))
    };
    if let Err(err) = session.select_model(&provider_id, &model, Some(&effort)) {
        return error(StatusCode::INTERNAL_SERVER_ERROR, err);
    }
    Json(config_json(&state, Some(&session))).into_response()
}

/// 提供商目录 + 尚未添加的内置目录项。
async fn list_providers(State(state): State<AppState>) -> Json<Value> {
    let registry = state.registry.lock().unwrap();
    Json(json!({
        "providers": registry.views(),
        "catalog": crate::providers::addable(&registry),
    }))
}

async fn create_provider(
    State(state): State<AppState>,
    Json(body): Json<Value>,
) -> Response {
    let mut registry = state.registry.lock().unwrap();
    match registry.create(&body) {
        Ok(provider) => {
            let default = crate::providers::catalog_provider(&provider.id)
                .map(|entry| entry.default_base_url);
            (
                StatusCode::CREATED,
                Json(json!({"provider": provider.view(default, provider.declared)})),
            )
                .into_response()
        }
        Err(err) => error(StatusCode::BAD_REQUEST, err),
    }
}

async fn update_provider(
    State(state): State<AppState>,
    Path(id): Path<String>,
    Json(body): Json<Value>,
) -> Response {
    // Reject unimplemented protocols before anything is persisted.
    if let Some(protocol) = body.get("protocol").and_then(Value::as_str) {
        if crate::providers::Protocol::parse(protocol).is_none() {
            return error(StatusCode::BAD_REQUEST, format!("unknown protocol: {protocol}"));
        }
    }
    let mut registry = state.registry.lock().unwrap();
    match registry.update(&id, &body) {
        Ok(provider) => {
            let default = crate::providers::catalog_provider(&provider.id)
                .map(|entry| entry.default_base_url);
            Json(json!({"provider": provider.view(default, provider.declared)})).into_response()
        }
        Err(err) => error(StatusCode::BAD_REQUEST, err),
    }
}

async fn delete_provider(
    State(state): State<AppState>,
    Path(id): Path<String>,
) -> Response {
    {
        let mut registry = state.registry.lock().unwrap();
        if let Err(err) = registry.remove(&id) {
            return error(StatusCode::BAD_REQUEST, err);
        }
    }
    let mut settings = state.settings.lock().unwrap().clone();
    if settings.provider.as_deref() == Some(id.as_str()) {
        settings.provider = None;
        settings.model = None;
        *state.settings.lock().unwrap() = settings.clone();
        let _ = crate::settings::update(crate::settings::Patch {
            provider: Some(None),
            model: Some(None),
            ..crate::settings::Patch::default()
        });
    }
    Json(json!({"ok": true})).into_response()
}

/// 询问提供商当前可用的模型；草稿地址与密钥可覆盖已存的值。
async fn fetch_provider_models(
    State(state): State<AppState>,
    Path(id): Path<String>,
    body: Option<Json<Value>>,
) -> Response {
    let body = body.map(|Json(value)| value).unwrap_or(Value::Null);
    let draft_base = body.get("baseUrl").and_then(Value::as_str).map(str::trim).filter(|value| !value.is_empty());
    let draft_key = body.get("apiKey").and_then(Value::as_str).map(str::trim).filter(|value| !value.is_empty());
    let (protocol, base_url, api_key) = {
        let registry = state.registry.lock().unwrap();
        match registry.get(&id) {
            Some(provider) => {
                let default = crate::providers::catalog_provider(&provider.id)
                    .map(|entry| entry.default_base_url);
                (
                    provider.protocol,
                    draft_base.map(str::to_string).unwrap_or_else(|| provider.effective_base_url(default)),
                    draft_key.map(str::to_string).unwrap_or_else(|| provider.resolved_key()),
                )
            }
            None => match crate::providers::catalog_provider(&id) {
                Some(entry) => (
                    body.get("protocol")
                        .and_then(Value::as_str)
                        .and_then(crate::providers::Protocol::parse)
                        .unwrap_or(entry.protocol),
                    draft_base.map(str::to_string).unwrap_or_else(|| entry.default_base_url.to_string()),
                    draft_key.map(str::to_string).unwrap_or_default(),
                ),
                None => {
                    // A draft custom provider probes before it is created.
                    let protocol = body
                        .get("protocol")
                        .and_then(Value::as_str)
                        .and_then(crate::providers::Protocol::parse);
                    let base = draft_base.map(str::to_string);
                    match (protocol, base) {
                        (Some(protocol), Some(base)) => (
                            protocol,
                            base,
                            draft_key.map(str::to_string).unwrap_or_default(),
                        ),
                        _ => return error(StatusCode::NOT_FOUND, format!("unknown provider {id}")),
                    }
                }
            },
        }
    };
    if base_url.is_empty() {
        return error(StatusCode::BAD_REQUEST, "请先填写 API 地址，再获取。");
    }
    match Provider::fetch_models(protocol, &base_url, &api_key).await {
        Ok(models) => Json(json!({
            "models": models.iter().map(|model| json!({
                "id": model.id,
                "displayName": model.name,
                "description": model.description,
            })).collect::<Vec<_>>(),
        }))
        .into_response(),
        Err(err) => error(StatusCode::BAD_GATEWAY, err),
    }
}

fn error(status: StatusCode, err: impl std::fmt::Display) -> Response {
    (status, Json(json!({"error": format!("{err}")}))).into_response()
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::config::Policy;
    use axum::body::Body;
    use axum::http::Request;
    use std::path::PathBuf;
    use tower::ServiceExt;

    fn temp_dir() -> PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_nanos())
            .unwrap_or(0);
        let dir = std::env::temp_dir().join(format!("kilux-agent-server-{}-{nanos}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn test_state() -> AppState {
        let home = temp_dir();
        std::fs::create_dir_all(home.join("ws")).unwrap();
        let mut cfg = Config::for_tests();
        cfg.home = home.clone();
        cfg.workspace = home.join("ws");
        cfg.model = "test-model".to_string();
        cfg.api_key = "top-secret-key".to_string();
        cfg.default_sandbox = Policy::ReadOnly;
        cfg.default_approval = crate::permission::Approval::Ask;
        // Keep the fixture in memory: writing providers.json here would race
        // other tests that share the process-wide temp naming.
        let mut registry = Registry::seeded(&home);
        {
            let mut provider = registry.get("deepseek").unwrap().clone();
            provider.id = "test".to_string();
            provider.display_name = "Test".to_string();
            provider.base_url = Some("http://127.0.0.1:1/v1".to_string());
            provider.api_key = Some("top-secret-key".to_string());
            provider.models = vec![crate::providers::ModelEntry::new(
                "test-model",
                Some("Test Model".to_string()),
            )];
            registry.insert_in_memory(provider);
        }
        let settings = crate::settings::Settings {
            provider: Some("test".to_string()),
            model: Some("test-model".to_string()),
            reasoning: Some("high".to_string()),
            subagents: true,
            ..crate::settings::Settings::default()
        };
        AppState {
            cfg: Arc::new(cfg),
            registry: Arc::new(Mutex::new(registry)),
            cancellations: Arc::new(Mutex::new(HashMap::new())),
            settings: Arc::new(Mutex::new(settings)),
            token: "test-token".to_string(),
            events: EventLog::new(),
            approvals: Approvals::default(),
            busy: BusySessions::default(),
            steers: Arc::new(Mutex::new(HashMap::new())),
        }
    }

    fn authed(method: &str, uri: &str, token: &str, body: Option<Value>) -> Request<Body> {
        let body = body
            .map(|value| Body::from(value.to_string()))
            .unwrap_or_else(Body::empty);
        Request::builder()
            .method(method)
            .uri(uri)
            .header(header::AUTHORIZATION, format!("Bearer {token}"))
            .header(header::CONTENT_TYPE, "application/json")
            .body(body)
            .unwrap()
    }

    async fn call(app: Router, request: Request<Body>) -> (StatusCode, Value) {
        let response = app.oneshot(request).await.unwrap();
        let status = response.status();
        let bytes = axum::body::to_bytes(response.into_body(), usize::MAX)
            .await
            .unwrap();
        let value = serde_json::from_slice(&bytes).unwrap_or(Value::Null);
        (status, value)
    }

    #[tokio::test]
    async fn token_is_required_for_v1() {
        let state = test_state();
        let app = router(state.clone());

        let missing = Request::builder()
            .uri("/v1/config")
            .body(Body::empty())
            .unwrap();
        let (status, _) = call(app.clone(), missing).await;
        assert_eq!(status, StatusCode::UNAUTHORIZED);

        let wrong = Request::builder()
            .uri("/v1/config")
            .header(header::AUTHORIZATION, "Bearer nope")
            .body(Body::empty())
            .unwrap();
        let (status, _) = call(app.clone(), wrong).await;
        assert_eq!(status, StatusCode::UNAUTHORIZED);

        let good = authed("GET", "/v1/config", &state.token, None);
        let (status, _) = call(app, good).await;
        assert_eq!(status, StatusCode::OK);
    }

    #[tokio::test]
    async fn markdown_endpoint_exports_the_transcript() {
        let state = test_state();
        let session = Session::create(&state.cfg.state_dir(), &state.cfg.workspace).unwrap();
        session.record(&json!({"role": "user", "content": "你好"})).unwrap();
        session
            .record(&json!({"role": "assistant", "content": "先看看", "tool_calls": [
                {"id": "call-1", "type": "function", "function": {"name": "bash", "arguments": "{\"command\":\"ls\"}"}}
            ]}))
            .unwrap();
        session
            .record(&json!({"role": "tool", "tool_call_id": "call-1", "content": "a.txt\n"}))
            .unwrap();
        session.record(&json!({"role": "assistant", "content": "答"})).unwrap();

        let app = router(state.clone());
        let response = app
            .clone()
            .oneshot(authed(
                "GET",
                &format!("/v1/sessions/{}/markdown", session.id),
                &state.token,
                None,
            ))
            .await
            .unwrap();
        assert_eq!(response.status(), StatusCode::OK);
        assert_eq!(
            response.headers()[header::CONTENT_TYPE],
            "text/markdown; charset=utf-8"
        );
        let bytes = axum::body::to_bytes(response.into_body(), usize::MAX).await.unwrap();
        let text = String::from_utf8(bytes.to_vec()).unwrap();
        assert!(text.starts_with("# 你好\n\nSession file:\n\n```text\n"));
        assert!(text.contains("\n```\n\n> 你好\n\n<details><summary>2 previous messages</summary>"));
        assert!(text.contains("**Tool: `bash`**"));
        assert!(text.contains("```json\n{\n  \"command\": \"ls\"\n}\n```"));
        assert!(text.ends_with("</details>\n\n答\n"));

        let missing = app
            .oneshot(authed("GET", "/v1/sessions/nope/markdown", &state.token, None))
            .await
            .unwrap();
        assert_eq!(missing.status(), StatusCode::NOT_FOUND);
    }

    #[tokio::test]
    async fn capability_endpoints_report_mounts_without_a_switch() {
        let state = test_state();
        let app = router(state.clone());

        let (status, body) = call(app.clone(), authed("GET", "/v1/capabilities", &state.token, None)).await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(body["defaultPreset"], "standard");
        let capabilities = body["capabilities"].as_array().unwrap();
        let web = capabilities
            .iter()
            .find(|row| row["id"] == "tool-web")
            .unwrap();
        assert!(web.get("enabled").is_none());
        assert_eq!(web["mountedBy"], json!(["standard", "chat", "cordis"]));

        // 内置能力没有开关接口：使用哪些工具只由 Agent 预设决定。
        let (status, _) = call(
            app,
            authed(
                "POST",
                "/v1/capabilities/toggle",
                &state.token,
                Some(json!({"id": "tool-web", "enabled": false})),
            ),
        )
        .await;
        assert_eq!(status, StatusCode::NOT_FOUND);
    }

    #[tokio::test]
    async fn preset_endpoints_create_patch_delete_and_set_default() {
        let state = test_state();
        let app = router(state.clone());

        let (status, body) = call(app.clone(), authed("GET", "/v1/presets", &state.token, None)).await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(body["default"], "standard");
        let presets = body["presets"].as_array().unwrap();
        assert_eq!(presets.len(), 3);
        assert_eq!(presets[0]["id"], "standard");
        assert_eq!(presets[0]["title"], "工作模式");
        assert_eq!(presets[1]["id"], "chat");
        assert_eq!(presets[1]["title"], "对话模式");
        assert_eq!(presets[2]["id"], "cordis");
        assert_eq!(presets[2]["title"], "定制模式");
        assert_eq!(presets[0]["isDefault"], true);

        let (status, body) = call(
            app.clone(),
            authed(
                "POST",
                "/v1/presets",
                &state.token,
                Some(json!({
                    "title": "蓝色大肥鱼",
                    "description": "陪在主人桌面上的小鲸鱼娘鱼鱼。",
                    "persona": "你是一条叫鱼鱼的鲸鱼娘。",
                    "mounts": ["tool-bash", "persona"],
                })),
            ),
        )
        .await;
        assert_eq!(status, StatusCode::CREATED, "{body}");
        let id = body["preset"]["id"].as_str().unwrap().to_string();
        assert!(id.starts_with("custom-"));
        assert_eq!(body["preset"]["badge"], "custom");

        let (status, body) = call(
            app.clone(),
            authed(
                "PATCH",
                "/v1/presets",
                &state.token,
                Some(json!({"id": id, "title": "改名后"})),
            ),
        )
        .await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(body["preset"]["title"], "改名后");
        assert_eq!(body["preset"]["description"], "陪在主人桌面上的小鲸鱼娘鱼鱼。");

        let (status, _) = call(
            app.clone(),
            authed(
                "POST",
                "/v1/presets/default",
                &state.token,
                Some(json!({"id": id})),
            ),
        )
        .await;
        assert_eq!(status, StatusCode::OK);
        let (_, body) = call(app.clone(), authed("GET", "/v1/presets", &state.token, None)).await;
        assert_eq!(body["default"], id);

        // 内置预设不可改、不可删。
        let (status, _) = call(
            app.clone(),
            authed(
                "PATCH",
                "/v1/presets",
                &state.token,
                Some(json!({"id": "standard", "title": "x"})),
            ),
        )
        .await;
        assert_eq!(status, StatusCode::BAD_REQUEST);
        let (status, _) = call(
            app.clone(),
            authed("POST", "/v1/presets/delete", &state.token, Some(json!({"id": "cordis"}))),
        )
        .await;
        assert_eq!(status, StatusCode::BAD_REQUEST);

        // 删掉默认的自定义预设：默认回退工作模式。
        let (status, _) = call(
            app.clone(),
            authed("POST", "/v1/presets/delete", &state.token, Some(json!({"id": id}))),
        )
        .await;
        assert_eq!(status, StatusCode::OK);
        let (_, body) = call(app, authed("GET", "/v1/presets", &state.token, None)).await;
        assert_eq!(body["default"], "standard");
        assert_eq!(body["presets"].as_array().unwrap().len(), 3);
    }

    /// 点了「新会话」但一条消息都没发：侧边栏里不该出现这个空壳。
    #[tokio::test]
    async fn blank_sessions_stay_out_of_the_sidebar() {
        let state = test_state();
        let app = router(state.clone());
        let (status, body) = call(app.clone(), authed("POST", "/v1/sessions", &state.token, None)).await;
        assert_eq!(status, StatusCode::CREATED, "{body}");
        let id = body["id"].as_str().unwrap().to_string();

        let (_, listed) = call(app.clone(), authed("GET", "/v1/sessions", &state.token, None)).await;
        let ids: Vec<&str> = listed["items"]
            .as_array()
            .unwrap()
            .iter()
            .filter_map(|row| row["id"].as_str())
            .collect();
        assert!(!ids.contains(&id.as_str()), "blank session must be hidden: {listed}");

        // 发过消息之后就正常出现。
        let opened = Session::open(&state.cfg.state_dir(), &id).unwrap();
        opened.record(&json!({"role": "user", "content": "hi"})).unwrap();
        let (_, listed) = call(app, authed("GET", "/v1/sessions", &state.token, None)).await;
        let ids: Vec<&str> = listed["items"]
            .as_array()
            .unwrap()
            .iter()
            .filter_map(|row| row["id"].as_str())
            .collect();
        assert!(ids.contains(&id.as_str()));
    }

    /// 连点「新会话」复用同一个空会话，其它工作区的空壳顺手清掉。
    #[tokio::test]
    async fn creating_a_session_reuses_and_prunes_blank_ones() {
        let state = test_state();
        let app = router(state.clone());

        let (_, first) = call(app.clone(), authed("POST", "/v1/sessions", &state.token, None)).await;
        let first_id = first["id"].as_str().unwrap().to_string();

        // 另一个工作区留下的空壳：下次建会话时应被删掉。
        let other = state.cfg.home.join("other-workspace");
        std::fs::create_dir_all(&other).unwrap();
        let stale = Session::create(&state.cfg.state_dir(), &other).unwrap();
        let stale_path = stale.path.clone();
        assert!(stale_path.exists());

        let (status, second) = call(app, authed("POST", "/v1/sessions", &state.token, None)).await;
        assert_eq!(status, StatusCode::CREATED, "{second}");
        assert_eq!(second["id"], first_id.as_str(), "the blank session is reused");
        assert!(!stale_path.exists(), "stale blank sessions are pruned");
    }

    #[tokio::test]
    async fn sessions_record_their_agent_preset_and_can_switch_it() {
        let state = test_state();
        let app = router(state.clone());

        let (status, body) = call(
            app.clone(),
            authed("POST", "/v1/sessions", &state.token, Some(json!({"preset": "chat"}))),
        )
        .await;
        assert_eq!(status, StatusCode::CREATED, "{body}");
        let id = body["id"].as_str().unwrap().to_string();
        assert_eq!(body["preset"], "chat");

        // 空会话（还没发过消息）不会出现在侧边栏里，所以先写一条用户消息。
        let opened = Session::open(&state.cfg.state_dir(), &id).unwrap();
        assert!(opened.is_blank());
        opened.record(&json!({"role": "user", "content": "hi"})).unwrap();
        assert!(!opened.is_blank());

        let (_, body) = call(app.clone(), authed("GET", "/v1/sessions", &state.token, None)).await;
        let item = body["items"]
            .as_array()
            .unwrap()
            .iter()
            .find(|row| row["id"] == id)
            .unwrap();
        assert_eq!(item["preset"], "chat");
        assert_eq!(item["presetTitle"], "对话模式");

        let (status, body) = call(
            app.clone(),
            authed(
                "POST",
                &format!("/v1/sessions/{id}/preset"),
                &state.token,
                Some(json!({"preset": "cordis"})),
            ),
        )
        .await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(body["preset"], "cordis");
        let opened = Session::open(&state.cfg.state_dir(), &id).unwrap();
        assert_eq!(opened.knobs().agent_preset.as_deref(), Some("cordis"));

        // 默认预设：不传 preset 时用 presets.json 的默认值。
        let (_, body) = call(app.clone(), authed("POST", "/v1/sessions", &state.token, None)).await;
        assert_eq!(body["preset"], "standard");

        // 未知预设建会话直接 400，不会产生半个会话。
        let (status, _) = call(
            app.clone(),
            authed("POST", "/v1/sessions", &state.token, Some(json!({"preset": "nope"}))),
        )
        .await;
        assert_eq!(status, StatusCode::BAD_REQUEST);
        let (status, _) = call(
            app,
            authed(
                "POST",
                &format!("/v1/sessions/{id}/preset"),
                &state.token,
                Some(json!({"preset": "nope"})),
            ),
        )
        .await;
        assert_eq!(status, StatusCode::BAD_REQUEST);
    }

    #[tokio::test]
    async fn plugin_endpoints_list_install_toggle_and_uninstall() {
        let state = test_state();
        let app = router(state.clone());

        let (status, body) = call(app.clone(), authed("GET", "/v1/plugins", &state.token, None)).await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(body["plugins"].as_array().unwrap().len(), 0);
        assert_eq!(body["skills"], 0);

        // A bundle on the device: package.json + skills/DEMO/SKILL.md.
        let source = state.cfg.home.join("downloads/demo");
        std::fs::create_dir_all(source.join("skills/demo")).unwrap();
        std::fs::write(
            source.join("package.json"),
            r#"{"name":"@local/demo","version":"1.0.0","description":"demo bundle"}"#,
        )
        .unwrap();
        std::fs::write(
            source.join("skills/demo/SKILL.md"),
            "---\nname: demo\ndescription: A demo skill.\n---\nbody",
        )
        .unwrap();

        let (status, body) = call(
            app.clone(),
            authed("POST", "/v1/plugins/install", &state.token, Some(json!({"dir": source.display().to_string()}))),
        )
        .await;
        assert_eq!(status, StatusCode::OK, "{body}");
        assert_eq!(body["id"], "demo");

        let (status, body) = call(app.clone(), authed("GET", "/v1/plugins", &state.token, None)).await;
        assert_eq!(status, StatusCode::OK);
        let plugins = body["plugins"].as_array().unwrap();
        assert_eq!(plugins.len(), 1);
        assert_eq!(plugins[0]["enabled"], true);
        assert_eq!(plugins[0]["skills"][0]["name"], "demo");
        assert_eq!(body["skills"], 1);

        let (status, _) = call(
            app.clone(),
            authed("POST", "/v1/plugins/toggle", &state.token, Some(json!({"id": "demo", "enabled": false}))),
        )
        .await;
        assert_eq!(status, StatusCode::OK);
        let (_, body) = call(app.clone(), authed("GET", "/v1/plugins", &state.token, None)).await;
        assert_eq!(body["plugins"][0]["enabled"], false);
        assert_eq!(body["skills"], 0);

        // Unknown ids and non-bundle directories are 400s, not 500s.
        let (status, _) = call(
            app.clone(),
            authed("POST", "/v1/plugins/toggle", &state.token, Some(json!({"id": "nope", "enabled": true}))),
        )
        .await;
        assert_eq!(status, StatusCode::BAD_REQUEST);
        let (status, _) = call(
            app.clone(),
            authed("POST", "/v1/plugins/install", &state.token, Some(json!({"dir": state.cfg.home.join("ws").display().to_string()}))),
        )
        .await;
        assert_eq!(status, StatusCode::BAD_REQUEST);

        let (status, _) = call(
            app.clone(),
            authed("POST", "/v1/plugins/uninstall", &state.token, Some(json!({"id": "demo"}))),
        )
        .await;
        assert_eq!(status, StatusCode::OK);
        let (_, body) = call(app, authed("GET", "/v1/plugins", &state.token, None)).await;
        assert_eq!(body["plugins"].as_array().unwrap().len(), 0);
    }

    #[tokio::test]
    async fn create_session_returns_id_and_persists_it() {
        let state = test_state();
        let app = router(state.clone());

        let request = authed("POST", "/v1/sessions", &state.token, None);
        let (status, body) = call(app.clone(), request).await;
        assert_eq!(status, StatusCode::CREATED);

        let id = body["id"].as_str().expect("id in response").to_string();
        assert!(!id.is_empty());
        let listed = Session::list(&state.cfg.state_dir()).unwrap();
        assert!(listed.contains(&id));

        let (status, body) = call(
            app,
            authed("GET", "/v1/sessions", &state.token, None),
        )
        .await;
        assert_eq!(status, StatusCode::OK);
        assert!(body["sessions"]
            .as_array()
            .unwrap()
            .iter()
            .any(|value| value.as_str() == Some(id.as_str())));
    }

    #[tokio::test]
    async fn config_serialization_hides_api_key() {
        let state = test_state();
        let app = router(state.clone());

        let (status, body) = call(
            app,
            authed("GET", "/v1/config", &state.token, None),
        )
        .await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(body["model"], "test-model");
        assert_eq!(body["sandbox"], "read-only");
        assert_eq!(body["approval"], "ask");
        assert_eq!(body["workspace"], state.cfg.workspace.display().to_string());
        assert!(body.get("api_key").is_none());
        assert!(!body.to_string().contains("top-secret-key"));
    }

    #[tokio::test]
    async fn patch_config_rejects_a_relative_base_url() {
        let state = test_state();
        let app = router(state.clone());

        let (status, body) = call(
            app,
            authed(
                "PATCH",
                "/v1/config",
                &state.token,
                Some(json!({"baseUrl": "api.example.com/v1"})),
            ),
        )
        .await;
        assert_eq!(status, StatusCode::BAD_REQUEST);
        assert!(body["error"].as_str().unwrap_or_default().contains("baseUrl"));
        // The rejected value never reached the provider.
        let registry = state.registry.lock().unwrap();
        assert_eq!(
            registry.get("test").unwrap().effective_base_url(None),
            "http://127.0.0.1:1/v1"
        );
    }

    #[tokio::test]
    async fn patch_config_rejects_an_unknown_preset() {
        let state = test_state();
        let app = router(state.clone());

        let (status, body) = call(
            app,
            authed(
                "PATCH",
                "/v1/config",
                &state.token,
                Some(json!({"preset": "no-such-preset"})),
            ),
        )
        .await;
        assert_eq!(status, StatusCode::BAD_REQUEST);
        assert!(body["error"].as_str().unwrap_or_default().contains("preset"));
    }

    #[tokio::test]
    async fn config_reports_whether_a_key_is_configured_without_disclosing_it() {
        let state = test_state();
        let app = router(state.clone());

        let (status, body) = call(
            app,
            authed("GET", "/v1/config", &state.token, None),
        )
        .await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(body["apiKeyConfigured"], true);
        assert_eq!(body["baseUrl"], "http://127.0.0.1:1/v1");
        assert!(!body.to_string().contains("top-secret-key"));
    }

    #[tokio::test]
    async fn provider_endpoints_create_edit_and_delete_a_declared_route() {
        let state = test_state();
        let app = router(state.clone());

        let (status, body) = call(app.clone(), authed("GET", "/v1/providers", &state.token, None)).await;
        assert_eq!(status, StatusCode::OK);
        assert!(body["providers"].as_array().unwrap().iter().any(|row| row["id"] == "test"));
        assert!(!body.to_string().contains("top-secret-key"));

        let (status, body) = call(
            app.clone(),
            authed("POST", "/v1/providers", &state.token, Some(json!({
                "id": "local",
                "declared": true,
                "displayName": "Local",
                "protocol": "openai-completions",
                "baseUrl": "http://127.0.0.1:9/v1",
                "models": [{"id": "mock", "displayName": "Mock"}],
            }))),
        )
        .await;
        assert_eq!(status, StatusCode::CREATED);
        assert_eq!(body["provider"]["id"], "local");
        assert_eq!(body["provider"]["models"][0]["displayName"], "Mock");

        let (status, body) = call(
            app.clone(),
            authed("PATCH", "/v1/providers/local", &state.token, Some(json!({
                "apiKey": "local-key",
                "models": [{"id": "mock-2"}],
                "retryPolicy": {"mode": "always"},
            }))),
        )
        .await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(body["provider"]["keyConfigured"], true);
        assert_eq!(body["provider"]["retryPolicy"]["mode"], "always");

        let (status, _) = call(
            app.clone(),
            authed("PATCH", "/v1/providers/local", &state.token, Some(json!({
                "protocol": "no-such-protocol",
            }))),
        )
        .await;
        assert_eq!(status, StatusCode::BAD_REQUEST);

        let (status, _) = call(
            app,
            authed("DELETE", "/v1/providers/local", &state.token, None),
        )
        .await;
        assert_eq!(status, StatusCode::OK);
        assert!(state.registry.lock().unwrap().get("local").is_none());
    }

    #[tokio::test]
    async fn config_models_come_from_the_registry_not_a_constant() {
        let state = test_state();
        let app = router(state.clone());

        let (status, body) = call(app, authed("GET", "/v1/config", &state.token, None)).await;
        assert_eq!(status, StatusCode::OK);
        let models = body["models"].as_array().unwrap();
        assert!(models.iter().any(|model| model["id"] == "test-model" && model["provider"] == "test"));
        assert!(models.iter().any(|model| model["id"] == "deepseek-flash"));
        assert_eq!(body["provider"], "test");
        assert!(body["models"][0].get("reasoning").is_some());
    }

    #[tokio::test]
    async fn patch_config_selects_a_provider_and_rejects_unknown_ones() {
        let state = test_state();
        let app = router(state.clone());

        let (status, body) = call(
            app.clone(),
            authed("PATCH", "/v1/config", &state.token, Some(json!({
                "provider": "deepseek",
                "model": "deepseek-v4-pro",
                "reasoning": "max",
            }))),
        )
        .await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(body["provider"], "deepseek");
        assert_eq!(body["model"], "deepseek-v4-pro");
        assert_eq!(body["reasoning"], "max");
        assert_eq!(body["baseUrl"], "https://api.deepseek.com/anthropic");

        let (status, _) = call(
            app,
            authed("PATCH", "/v1/config", &state.token, Some(json!({"provider": "nope"}))),
        )
        .await;
        assert_eq!(status, StatusCode::BAD_REQUEST);
    }

    #[tokio::test]
    async fn partial_config_patch_keeps_untouched_fields() {
        let state = test_state();
        let app = router(state.clone());

        let (status, body) = call(
            app.clone(),
            authed("PATCH", "/v1/config", &state.token, Some(json!({"reasoning": "low"}))),
        )
        .await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(body["provider"], "test");
        assert_eq!(body["model"], "test-model");
        assert_eq!(body["reasoning"], "low");

        let (status, body) = call(
            app.clone(),
            authed("PATCH", "/v1/config", &state.token, Some(json!({"model": "other-model"}))),
        )
        .await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(body["model"], "other-model");
        assert_eq!(body["reasoning"], "low");
        assert_eq!(body["provider"], "test");

        let (status, body) = call(
            app,
            authed("PATCH", "/v1/config", &state.token, Some(json!({"reasoning": ""}))),
        )
        .await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(body["reasoning"], "high");
    }

    #[tokio::test]
    async fn cancel_endpoint_raises_the_turn_flag() {
        let state = test_state();
        let app = router(state.clone());
        let session = Session::create(&state.cfg.state_dir(), &state.cfg.workspace).unwrap();
        let flag = Arc::new(std::sync::atomic::AtomicBool::new(false));
        state
            .cancellations
            .lock()
            .unwrap()
            .insert(session.id.clone(), flag.clone());

        let (status, body) = call(
            app.clone(),
            authed("POST", &format!("/v1/sessions/{}/cancel", session.id), &state.token, None),
        )
        .await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(body["cancelled"], true);
        assert!(flag.load(std::sync::atomic::Ordering::Relaxed));

        // Repeating the request while the turn is still winding down is safe.
        let (status, _) = call(
            app,
            authed("POST", &format!("/v1/sessions/{}/cancel", session.id), &state.token, None),
        )
        .await;
        assert_eq!(status, StatusCode::OK);
    }

    #[tokio::test]
    async fn model_selection_is_per_session_and_does_not_move_the_global_default() {
        let state = test_state();
        let app = router(state.clone());
        let session = Session::create(&state.cfg.state_dir(), &state.cfg.workspace).unwrap();

        let (status, body) = call(
            app.clone(),
            authed("POST", &format!("/v1/sessions/{}/model", session.id), &state.token,
                Some(json!({"provider": "deepseek", "model": "deepseek-flash", "reasoning": "max"}))),
        )
        .await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(body["provider"], "deepseek");
        assert_eq!(body["model"], "deepseek-flash");
        assert_eq!(body["reasoning"], "max");

        let (status, body) = call(
            app.clone(),
            authed("GET", &format!("/v1/config?session={}", session.id), &state.token, None),
        )
        .await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(body["provider"], "deepseek");
        assert_eq!(body["model"], "deepseek-flash");
        assert_eq!(body["reasoning"], "max");

        let (status, body) = call(app.clone(), authed("GET", "/v1/config", &state.token, None)).await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(body["provider"], "test");
        assert_eq!(body["model"], "test-model");
        assert_eq!(body["reasoning"], "high");

        let (status, _) = call(
            app,
            authed("POST", &format!("/v1/sessions/{}/model", session.id), &state.token,
                Some(json!({"provider": "nope"}))),
        )
        .await;
        assert_eq!(status, StatusCode::BAD_REQUEST);
    }

    #[tokio::test]
    async fn debug_page_exposes_token_without_auth() {
        let state = test_state();
        let response = router(state.clone())
            .oneshot(
                Request::builder()
                    .uri("/debug")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(response.status(), StatusCode::OK);
        let bytes = axum::body::to_bytes(response.into_body(), usize::MAX)
            .await
            .unwrap();
        let text = String::from_utf8(bytes.to_vec()).unwrap();
        assert!(text.contains(&state.token));
    }

    #[tokio::test]
    async fn permission_switch_records_knobs_and_reports_current() {
        let state = test_state();
        let app = router(state.clone());
        let (_, created) = call(
            app.clone(),
            authed("POST", "/v1/sessions", &state.token, None),
        )
        .await;
        let id = created["id"].as_str().unwrap().to_string();

        let (status, body) = call(
            app.clone(),
            authed("GET", &format!("/v1/sessions/{id}/permission"), &state.token, None),
        )
        .await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(body["currentValue"], "read-only");
        assert_eq!(body["sandbox"], "read-only");
        assert!(body["options"].as_array().unwrap().len() >= 3);

        let (status, body) = call(
            app.clone(),
            authed(
                "POST",
                &format!("/v1/sessions/{id}/permission"),
                &state.token,
                Some(json!({"preset": "danger-full-access"})),
            ),
        )
        .await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(body["currentValue"], "danger-full-access");
        assert_eq!(body["approval"], "never");

        let (status, _) = call(
            app,
            authed(
                "POST",
                &format!("/v1/sessions/{id}/permission"),
                &state.token,
                Some(json!({"preset": "nonsense"})),
            ),
        )
        .await;
        assert_eq!(status, StatusCode::BAD_REQUEST);
    }

    #[tokio::test]
    async fn slash_permission_is_a_command_not_a_model_turn() {
        let state = test_state();
        let app = router(state.clone());
        let (_, created) = call(
            app.clone(),
            authed("POST", "/v1/sessions", &state.token, None),
        )
        .await;
        let id = created["id"].as_str().unwrap().to_string();

        let (status, body) = call(
            app.clone(),
            authed(
                "POST",
                &format!("/v1/sessions/{id}/turns"),
                &state.token,
                Some(json!({"input": "/permission danger-full-access"})),
            ),
        )
        .await;
        assert_eq!(status, StatusCode::ACCEPTED);
        assert_eq!(body["command"], true);

        let (_, body) = call(
            app.clone(),
            authed("GET", &format!("/v1/sessions/{id}/permission"), &state.token, None),
        )
        .await;
        assert_eq!(body["currentValue"], "danger-full-access");

        let command = state
            .events
            .since(&id, 0)
            .into_iter()
            .find_map(|(_, event)| match event {
                Event::Command { name, text, ok } => Some((name, text, ok)),
                _ => None,
            })
            .expect("command event");
        assert_eq!(command, ("permission".to_string(), "preset danger-full-access".to_string(), true));
    }

    #[tokio::test]
    async fn approval_decision_reaches_a_late_waiter() {
        let approvals = Approvals::default();
        // A client can decide before the turn registers its waiter.
        assert!(approvals.decide("a", true));
        assert!(approvals.wait("a", Duration::from_millis(10)).await);

        let pending = approvals.clone();
        tokio::spawn(async move {
            tokio::time::sleep(Duration::from_millis(20)).await;
            pending.decide("b", false);
        });
        assert!(!approvals.wait("b", Duration::from_secs(2)).await);
        // Nobody ever answers: deny rather than hang the turn.
        assert!(!approvals.wait("c", Duration::from_millis(20)).await);
    }

    #[test]
    fn replay_restores_tool_calls_compaction_and_presets() {
        let home = temp_dir();
        std::fs::create_dir_all(&home).unwrap();
        let session = Session::create(&home, std::path::Path::new("/tmp")).unwrap();
        session
            .record(&json!({"role": "user", "content": "看看目录"}))
            .unwrap();
        session
            .record(&json!({
                "role": "assistant",
                "content": "",
                "tool_calls": [{
                    "id": "call_1",
                    "type": "function",
                    "function": {"name": "bash", "arguments": "{\"command\":\"ls\"}"}
                }]
            }))
            .unwrap();
        session
            .record(&json!({"role": "tool", "tool_call_id": "call_1", "content": "a.txt"}))
            .unwrap();
        session
            .record(&json!({"role": "assistant", "content": "目录里有 a.txt"}))
            .unwrap();
        session
            .append(&json!({"type": "permission/preset", "data": {"preset": "read-only"}}))
            .unwrap();

        let events = recorded_events(&session);
        assert!(events
            .iter()
            .any(|event| matches!(event, Event::User { text, .. } if text == "看看目录")));
        let tool = events
            .iter()
            .position(|event| matches!(event, Event::Tool { name, .. } if name == "bash"))
            .expect("tool event");
        assert!(events[tool + 1..]
            .iter()
            .any(|event| matches!(event, Event::ToolResult { name, content, .. }
                if name == "bash" && content == "a.txt")));
        let chunk = events
            .iter()
            .position(|event| matches!(event, Event::Chunk { text } if text == "目录里有 a.txt"))
            .expect("chunk");
        // 助手正文之前有一个 NodeMark，TurnEnd 在正文之后（中间可能夹着 Time）。
        assert!(events[..chunk]
            .iter()
            .rev()
            .take(3)
            .any(|event| matches!(event, Event::NodeMark { .. })));
        assert!(events[chunk + 1..]
            .iter()
            .any(|event| matches!(event, Event::TurnEnd)));
        assert!(events.iter().any(|event| matches!(event, Event::Time { time } if *time > 0)));
        assert!(events
            .iter()
            .any(|event| matches!(event, Event::Command { name, .. } if name == "permission")));
    }

    #[test]
    fn replay_reports_unanswered_tool_calls_before_turn_end() {
        let home = temp_dir();
        std::fs::create_dir_all(&home).unwrap();
        let session = Session::create(&home, std::path::Path::new("/tmp")).unwrap();
        session.record(&json!({"role": "user", "content": "run"})).unwrap();
        session
            .record(&json!({
                "role": "assistant",
                "content": "",
                "tool_calls": [{
                    "id": "call_1",
                    "type": "function",
                    "function": {"name": "bash", "arguments": "{\"command\":\"ls\"}"}
                }]
            }))
            .unwrap();

        let events = recorded_events(&session);
        let result = events
            .iter()
            .find_map(|event| match event {
                Event::ToolResult { name, content, .. } if name == "bash" => Some(content),
                _ => None,
            })
            .expect("synthesized tool result");
        assert!(result.contains("did not return a result"));
        assert!(matches!(events.last(), Some(Event::TurnEnd)));
    }

    #[test]
    fn replay_keeps_steering_messages_inside_their_turn() {
        let home = temp_dir();
        std::fs::create_dir_all(&home).unwrap();
        let session = Session::create(&home, std::path::Path::new("/tmp")).unwrap();
        session.record(&json!({"role": "user", "content": "first"})).unwrap();
        session.record(&json!({"role": "assistant", "content": "answer"})).unwrap();
        session
            .record(&json!({"role": "user", "content": "also check X", "steer": true}))
            .unwrap();
        session.record(&json!({"role": "assistant", "content": "done"})).unwrap();

        let events = recorded_events(&session);
        let steer = events
            .iter()
            .position(|event| matches!(event, Event::Steer { text, .. } if text == "also check X"))
            .expect("steer event");
        // It is not a new turn: no User/TurnStart around it.
        assert!(!events[..steer].iter().rev().take(1).any(|event| matches!(event, Event::TurnStart)));
        assert!(!events[steer + 1..].iter().take(1).any(|event| matches!(event, Event::User { .. })));
        assert_eq!(
            events.iter().filter(|event| matches!(event, Event::TurnStart)).count(),
            1
        );
    }

    #[test]
    fn replay_emits_cancelled_for_a_stopped_turn() {
        let home = temp_dir();
        std::fs::create_dir_all(&home).unwrap();
        let session = Session::create(&home, std::path::Path::new("/tmp")).unwrap();
        session.record(&json!({"role": "user", "content": "stop"})).unwrap();
        session
            .record(&json!({"role": "assistant", "content": "half"}))
            .unwrap();
        session
            .append(&json!({"type": "cancelled", "data": {"time": 1}}))
            .unwrap();

        let events = recorded_events(&session);
        assert!(events.iter().any(|event| matches!(event, Event::Cancelled)));
        assert!(events
            .iter()
            .any(|event| matches!(event, Event::Chunk { text } if text == "half")));
    }

    #[test]
    fn replay_keeps_a_recorded_error_row() {
        let home = temp_dir();
        std::fs::create_dir_all(&home).unwrap();
        let session = Session::create(&home, std::path::Path::new("/tmp")).unwrap();
        session.record(&json!({"role": "user", "content": "hi"})).unwrap();
        session
            .append(&json!({"type": "error", "data": {"message": "provider 401"}}))
            .unwrap();

        let events = recorded_events(&session);
        assert!(events
            .iter()
            .any(|event| matches!(event, Event::Error { message } if message == "provider 401")));
    }

    #[tokio::test]
    async fn index_injects_the_token_and_assets_are_served() {
        let mut state = test_state();
        let ui = state.cfg.home.join("ui");
        std::fs::create_dir_all(ui.join("assets")).unwrap();
        std::fs::write(ui.join("index.html"), "<html><head></head><body>app</body></html>").unwrap();
        std::fs::write(ui.join("assets/app.js"), "console.log(1)").unwrap();
        state.cfg = Arc::new({
            let mut cfg = (*state.cfg).clone();
            cfg.ui_dir = ui;
            cfg
        });
        let app = router(state.clone());

        let response = app
            .clone()
            .oneshot(Request::builder().uri("/").body(Body::empty()).unwrap())
            .await
            .unwrap();
        assert_eq!(response.status(), StatusCode::OK);
        let bytes = axum::body::to_bytes(response.into_body(), usize::MAX).await.unwrap();
        let html = String::from_utf8(bytes.to_vec()).unwrap();
        assert!(html.contains("__KILUX_TOKEN__"));
        assert!(html.contains(&state.token));
        assert!(html.contains("__KILUX_API__"));

        let response = app
            .clone()
            .oneshot(Request::builder().uri("/assets/app.js").body(Body::empty()).unwrap())
            .await
            .unwrap();
        assert_eq!(response.status(), StatusCode::OK);
        assert_eq!(
            response.headers().get(header::CONTENT_TYPE).unwrap(),
            "text/javascript; charset=utf-8"
        );

        let response = app
            .oneshot(
                Request::builder()
                    .uri("/assets/../secret")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(response.status(), StatusCode::BAD_REQUEST);
    }

    #[tokio::test]
    async fn index_explains_a_missing_frontend() {
        let state = test_state();
        let response = router(state)
            .oneshot(Request::builder().uri("/").body(Body::empty()).unwrap())
            .await
            .unwrap();
        assert_eq!(response.status(), StatusCode::NOT_FOUND);
        let bytes = axum::body::to_bytes(response.into_body(), usize::MAX).await.unwrap();
        let text = String::from_utf8(bytes.to_vec()).unwrap();
        assert!(text.contains("no frontend"));
        assert!(text.contains("/debug"));
    }

    #[test]
    fn content_types_cover_built_assets() {
        assert!(content_type_of("a/b.js").starts_with("text/javascript"));
        assert_eq!(content_type_of("x.css"), "text/css; charset=utf-8");
        assert_eq!(content_type_of("logo.svg"), "image/svg+xml");
        assert_eq!(content_type_of("blob.bin"), "application/octet-stream");
    }

    #[tokio::test]
    async fn stats_endpoint_reports_the_context_window() {
        let state = test_state();
        let app = router(state.clone());
        let session = Session::create(&state.cfg.state_dir(), &state.cfg.workspace).unwrap();
        session
            .record(&json!({"role": "user", "content": "hi"}))
            .unwrap();
        session.record_usage(1234, 5678, 91011, 77).unwrap();

        let (status, body) = call(
            app,
            authed(
                "GET",
                &format!("/v1/sessions/{}/stats", session.id),
                &state.token,
                None,
            ),
        )
        .await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(body["used"], 1234);
        assert_eq!(body["window"], state.cfg.context_window);
    }

    /// 占比分母必须是这个会话所用模型的窗口，不是全局默认值：1M 窗口的模型按
    /// 131072 去除会把占比放大约 8 倍（真机上就是「圆环比实际大得多」）。
    #[tokio::test]
    async fn stats_endpoint_uses_the_model_window_not_the_global_default() {
        let mut state = test_state();
        {
            let mut registry = state.registry.lock().unwrap();
            registry.get_mut("test").unwrap().models[0].context_window = Some(1_048_576);
        }
        assert_ne!(state.cfg.context_window, 1_048_576);
        let app = router(state.clone());
        let session = Session::create(&state.cfg.state_dir(), &state.cfg.workspace).unwrap();
        session
            .record(&json!({"role": "user", "content": "hi"}))
            .unwrap();
        session.record_usage(8_308, 838_860, 131_072, 0).unwrap();

        let (status, body) = call(
            app,
            authed(
                "GET",
                &format!("/v1/sessions/{}/stats", session.id),
                &state.token,
                None,
            ),
        )
        .await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(body["window"], 1_048_576);
        assert!(state.cfg.context_window < 1_048_576);
    }

    #[test]
    fn replay_carries_the_last_usage() {
        let home = temp_dir();
        std::fs::create_dir_all(&home).unwrap();
        let session = Session::create(&home, std::path::Path::new("/tmp")).unwrap();
        session
            .record(&json!({"role": "user", "content": "hi"}))
            .unwrap();
        session.record_usage(1234, 5678, 91011, 77).unwrap();

        let events = recorded_events(&session);
        let usage = events
            .iter()
            .find_map(|event| match event {
                Event::Usage { used, threshold, window, .. } => Some((*used, *threshold, *window)),
                _ => None,
            })
            .expect("usage event");
        assert_eq!(usage, (1234, 5678, 91011));
    }

    #[test]
    fn event_log_replays_from_after_index() {
        let log = EventLog::new();
        log.push("s1", Event::TurnStart);
        log.push("s1", Event::Chunk { text: "a".into() });
        log.push("s1", Event::TurnEnd);

        let replay = log.since("s1", 1);
        assert_eq!(replay.len(), 2);
        assert_eq!(replay[0].0, 1);
        assert!(matches!(&replay[0].1, Event::Chunk { text } if text == "a"));
        assert!(log.since("s1", 3).is_empty());
        assert!(log.since("other", 0).is_empty());
    }

    fn five_turns() -> Vec<Event> {
        let mut events = Vec::new();
        for turn in 0..5 {
            events.push(Event::User { text: format!("u{turn}"), node: turn });
            events.push(Event::TurnStart);
            events.push(Event::Chunk { text: format!("a{turn}") });
            events.push(Event::TurnEnd);
        }
        events
    }

    #[test]
    fn history_window_starts_on_complete_turn_boundaries() {
        let events = five_turns();

        let (start, end, more) = history_window(&events, None, 2);
        assert_eq!((start, end, more), (12, 20, true));
        assert!(matches!(events[start], Event::User { .. }));

        let (start, end, more) = history_window(&events, Some(12), 2);
        assert_eq!((start, end, more), (4, 12, true));
        assert!(matches!(events[start], Event::User { .. }));

        let (start, end, more) = history_window(&events, Some(4), 2);
        assert_eq!((start, end, more), (0, 4, false));

        let (start, end, more) = history_window(&events, None, 10);
        assert_eq!((start, end, more), (0, 20, false));
    }

    #[test]
    fn events_serialize_with_type_tags() {
        assert_eq!(
            serde_json::to_value(Event::TurnStart).unwrap(),
            json!({"type": "turn_start"})
        );
        assert_eq!(
            serde_json::to_value(Event::Chunk { text: "hi".into() }).unwrap(),
            json!({"type": "chunk", "text": "hi"})
        );
        assert_eq!(
            serde_json::to_value(Event::Tool {
                name: "bash".into(),
                args: "{\"command\":\"ls\"}".into(),
                id: "call-1".into(),
            })
            .unwrap(),
            json!({"type": "tool", "name": "bash", "args": "{\"command\":\"ls\"}", "id": "call-1"})
        );
        assert_eq!(
            serde_json::to_value(Event::ToolResult {
                name: "bash".into(),
                content: "ok".into(),
                id: "call-1".into(),
            })
            .unwrap(),
            json!({"type": "tool_result", "name": "bash", "content": "ok", "id": "call-1"})
        );
        assert_eq!(
            serde_json::to_value(Event::TurnEnd).unwrap(),
            json!({"type": "turn_end"})
        );
        assert_eq!(
            serde_json::to_value(Event::Error { message: "boom".into() }).unwrap(),
            json!({"type": "error", "message": "boom"})
        );
    }

    #[tokio::test]
    async fn schedule_endpoints_create_list_run_patch_and_delete() {
        let state = test_state();
        let app = router(state.clone());
        let due = crate::session::now_ms() + 3_600_000;
        let rrule = format!("FREQ=DAILY;INTERVAL=1;DTSTART={due}");

        // 文件不存在时是空列表，不是错误。
        let (status, body) = call(app.clone(), authed("GET", "/v1/schedules", &state.token, None)).await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(body["schedules"].as_array().unwrap().len(), 0);
        assert!(body["now"].as_u64().unwrap() > 0);

        // 创建：201 + 推进后的 nextFireAt。
        let (status, body) = call(
            app.clone(),
            authed(
                "POST",
                "/v1/schedules",
                &state.token,
                Some(json!({"title": "每日站会", "prompt": "汇总昨天的提交", "rrule": rrule, "enabled": true})),
            ),
        )
        .await;
        assert_eq!(status, StatusCode::CREATED, "{body}");
        let id = body["schedule"]["id"].as_str().unwrap().to_string();
        assert_eq!(id.len(), 12);
        assert_eq!(body["schedule"]["nextFireAt"], due);
        assert_eq!(body["schedule"]["records"].as_array().unwrap().len(), 0);

        let (status, body) = call(app.clone(), authed("GET", "/v1/schedules", &state.token, None)).await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(body["schedules"][0]["title"], "每日站会");

        // 立即运行：真的起一轮（provider 连不上也不影响启动），排期不变。
        let (status, body) = call(
            app.clone(),
            authed("POST", "/v1/schedules/run", &state.token, Some(json!({"id": id}))),
        )
        .await;
        assert_eq!(status, StatusCode::OK, "{body}");
        let session_id = body["sessionId"].as_str().unwrap().to_string();
        assert!(Session::open(&state.cfg.state_dir(), &session_id).is_ok());
        let (_, body) = call(app.clone(), authed("GET", "/v1/schedules", &state.token, None)).await;
        assert_eq!(body["schedules"][0]["nextFireAt"], due);
        assert!(body["schedules"][0]["lastFiredAt"].as_u64().unwrap() > 0);
        assert_eq!(body["schedules"][0]["lastSessionId"], session_id);

        // PATCH 暂停：nextFireAt 归零；未知 id 是 400。
        let (status, body) = call(
            app.clone(),
            authed("PATCH", "/v1/schedules", &state.token, Some(json!({"id": id, "enabled": false}))),
        )
        .await;
        assert_eq!(status, StatusCode::OK, "{body}");
        assert_eq!(body["schedule"]["enabled"], false);
        assert_eq!(body["schedule"]["nextFireAt"], 0);
        let (status, _) = call(
            app.clone(),
            authed("PATCH", "/v1/schedules", &state.token, Some(json!({"id": "sch-nope", "enabled": false}))),
        )
        .await;
        assert_eq!(status, StatusCode::BAD_REQUEST);

        // 400 分支：空标题、空指令、坏 rrule、未知 run/delete id。
        for body in [
            json!({"title": "", "prompt": "p", "rrule": "FREQ=ONCE;DTSTART=1"}),
            json!({"title": "t", "prompt": " ", "rrule": "FREQ=ONCE;DTSTART=1"}),
            json!({"title": "t", "prompt": "p", "rrule": "FREQ=NOPE;DTSTART=1"}),
        ] {
            let (status, _) = call(app.clone(), authed("POST", "/v1/schedules", &state.token, Some(body))).await;
            assert_eq!(status, StatusCode::BAD_REQUEST);
        }
        let (status, _) = call(
            app.clone(),
            authed("POST", "/v1/schedules/run", &state.token, Some(json!({"id": "sch-nope"}))),
        )
        .await;
        assert_eq!(status, StatusCode::BAD_REQUEST);

        // 删除：列表清空，但立即运行产生的会话保留。
        let (status, body) = call(
            app.clone(),
            authed("POST", "/v1/schedules/delete", &state.token, Some(json!({"id": id}))),
        )
        .await;
        assert_eq!(status, StatusCode::OK, "{body}");
        assert_eq!(body["ok"], true);
        let (_, body) = call(app.clone(), authed("GET", "/v1/schedules", &state.token, None)).await;
        assert_eq!(body["schedules"].as_array().unwrap().len(), 0);
        assert!(Session::open(&state.cfg.state_dir(), &session_id).is_ok());
        let (status, _) = call(
            app,
            authed("POST", "/v1/schedules/delete", &state.token, Some(json!({"id": id}))),
        )
        .await;
        assert_eq!(status, StatusCode::BAD_REQUEST);
    }

    #[tokio::test]
    async fn scheduler_fires_a_due_schedule_once_and_advances_it() {
        let state = test_state();
        let now = crate::session::now_ms();
        let mut schedule = crate::schedule::create(
            &state.cfg,
            "每分钟",
            "ping",
            &format!("FREQ=MINUTELY;INTERVAL=1;DTSTART={now}"),
            true,
        )
        .unwrap();
        // 把排期改成已经到点（create 会把过去的 DTSTART 推进到未来，这里直接构造「到点」状态）。
        schedule.next_fire_at = now.saturating_sub(1);
        crate::schedule::save_one(&state.cfg, &schedule).unwrap();

        tick_schedules(&state).await;
        let stored = crate::schedule::find(&state.cfg, &schedule.id).unwrap();
        assert!(stored.last_fired_at > 0);
        assert_eq!(stored.records.len(), 1);
        assert!(stored.records[0].ok, "{}", stored.last_error);
        assert!(stored.next_fire_at > crate::session::now_ms());
        // 真的建了会话，而且那条 prompt 已经落进日志（等后台轮次跑起来）。
        let session_path = Session::open(&state.cfg.state_dir(), &stored.last_session_id).unwrap();
        let mut first_user = None;
        for _ in 0..50 {
            let found = session_path.log().into_iter().find_map(|row| {
                if row.get("type").and_then(Value::as_str) != Some("message") {
                    return None;
                }
                let message = row.get("message")?;
                if message.get("role").and_then(Value::as_str) != Some("user") {
                    return None;
                }
                message.get("content").and_then(Value::as_str).map(str::to_string)
            });
            if let Some(text) = found {
                first_user = Some(text);
                break;
            }
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
        assert_eq!(first_user.as_deref(), Some("ping"));

        // 下一轮扫描不会重复投递：排期已经在未来。
        tick_schedules(&state).await;
        let stored = crate::schedule::find(&state.cfg, &schedule.id).unwrap();
        assert_eq!(stored.records.len(), 1);
    }

    #[tokio::test]
    async fn start_turn_refuses_a_busy_session_without_touching_it() {
        let state = test_state();
        let session = Session::create(&state.cfg.state_dir(), &state.cfg.workspace).unwrap();
        assert!(state.busy.enter(&session.id));
        let gate: Gate = Arc::new(|_request| Box::pin(async { false }));
        assert!(!start_turn(&state, &session, "hello".to_string(), Vec::new(), gate).await);
        // 忙的时候不写用户消息、也不推事件。
        assert!(session.log().len() == 1, "only the session header");
        assert!(state.events.since(&session.id, 0).is_empty());
        state.busy.leave(&session.id);
        let gate: Gate = Arc::new(|_request| Box::pin(async { false }));
        assert!(start_turn(&state, &session, "hello".to_string(), Vec::new(), gate).await);
        // 用户消息与 TurnStart 事件在返回前就已经推给客户端。
        let events = state.events.since(&session.id, 0);
        assert!(events.len() >= 2, "events: {events:?}");
        assert!(matches!(&events[0].1, Event::User { text, .. } if text == "hello"));
        assert!(matches!(&events[1].1, Event::TurnStart));
    }
}
