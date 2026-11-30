//! The turn loop: model stream → tool calls → tool results → next step.
//!
//! Every durable fact goes through [`Session`]; the loop itself only decides
//! what to send the model next. Context pressure is handled by
//! [`crate::compaction`] before each step, exactly where DSH arms its
//! `agent/pre-step` listener, and a tool that the standing sandbox cannot run
//! stops at the gate before it runs with wider access.

use crate::approval::{ApprovalRequest, Gate};
use crate::compaction;
use crate::config::Config;
use crate::permission::{self, Access};
use crate::prompt;
use crate::provider::Provider;
use crate::session::{Compaction, Session};
use crate::tools::{self, Outcome};
use anyhow::Result;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;

/// Cooperative cancellation requested by the composer's Stop button.
#[derive(Debug)]
pub struct Cancelled;

impl std::fmt::Display for Cancelled {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        formatter.write_str("cancelled by the user")
    }
}

impl std::error::Error for Cancelled {}

fn cancelled_error() -> anyhow::Error {
    anyhow::Error::new(Cancelled)
}

/// Resolves once the turn's cancellation flag is raised.
async fn wait_cancelled(flag: Arc<AtomicBool>) {
    while !flag.load(Ordering::Relaxed) {
        tokio::time::sleep(std::time::Duration::from_millis(50)).await;
    }
}

/// 一轮运行中的可观察事件（`serve` 把它转成 SSE）。
#[derive(Debug, Clone)]
pub enum AgentEvent {
    Chunk(String),
    /// Chain-of-thought delta (`delta.reasoning_content`).
    Reasoning(String),
    Tool { name: String, args: String, id: String },
    ToolResult { name: String, content: String, id: String },
    /// A gated action is waiting for the user.
    Approval { request: ApprovalRequest },
    /// The answer to that request, echoed so every client can close the card.
    ApprovalSettled { id: String, approved: bool },
    /// The surface was just replaced by a checkpoint.
    Compacted { compaction: Compaction },
    /// Prompt pressure after a request: `used` of `threshold` tokens in a
    /// `window`-token context.
    Usage { used: usize, threshold: usize, window: usize },
    TurnEnd,
}

/// 一条随用户消息发送的附件。文件留在本机，只在拼请求时读进上下文；
/// 会话日志只记名字和路径，回放时不会把整份文件再显示一遍。
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Attachment {
    pub name: String,
    pub path: String,
    /// Provider MIME (`image/png`, `text/plain`, …); empty falls back to the
    /// file extension.
    #[serde(default)]
    pub mime: String,
}

/// 事件回调；`run` 不关心接收端是谁。
pub type EventSink = Arc<dyn Fn(AgentEvent) + Send + Sync>;

/// 正在跑的轮次里，用户插话先排在这里，到下一个步骤边界才落库。
///
/// 对应 DSH 的 agent inbox `next-step`：`steer()` 只入队，`preStep()` 在步骤
/// 边界 `claim()`，然后 `step()` 才 `append('user/message')`。直接写日志会把
/// 一行 user 插到 `tool_calls` 和它的 `tool_result` 之间，provider 对每个
/// tool_use 要求紧跟着唯一一条结果，于是整条历史被判成非法。
pub type SteerQueue = Arc<std::sync::Mutex<Vec<String>>>;

/// 把队列里的插话落成 `steer` 行。只在步骤边界调用：那时上一步的整批工具
/// 结果都已经写完了，所以插话永远排在它们后面。
fn record_pending_steers(session: &Session, steers: &SteerQueue) -> Result<usize> {
    let pending: Vec<String> = {
        let mut queue = steers.lock().unwrap_or_else(|poison| poison.into_inner());
        std::mem::take(&mut *queue)
    };
    if pending.is_empty() {
        return Ok(0);
    }
    let total = pending.len();
    for (index, text) in pending.iter().enumerate() {
        let message = json!({"role": "user", "content": text, "steer": true});
        if let Err(err) = session.record(&message) {
            // 没写成功的放回队首，下一次步骤边界再试，不吞掉用户的话。
            let mut queue = steers.lock().unwrap_or_else(|poison| poison.into_inner());
            let mut rest = pending[index..].to_vec();
            rest.extend(std::mem::take(&mut *queue));
            *queue = rest;
            return Err(err);
        }
    }
    Ok(total)
}

/// Run one user turn to completion, persisting every message.
pub async fn run(
    cfg: &Config,
    provider: &Provider,
    session: &Session,
    task: &str,
    attachments: &[Attachment],
    on_event: Option<EventSink>,
    gate: Gate,
    cancel: Option<Arc<AtomicBool>>,
    steers: Option<SteerQueue>,
) -> Result<()> {
    let sink: EventSink = on_event.unwrap_or_else(|| Arc::new(|_| {}));
    let emit = |event: AgentEvent| sink(event);

    let mut user = json!({"role": "user", "content": task});
    if !attachments.is_empty() {
        user["attachments"] = serde_json::to_value(attachments)?;
    }
    session.record(&user)?;

    // 组合系统：会话记的 Agent 预设 → 实际挂载的会话能力 → 工具表 / 提示词段。
    // 挂载只看会话记录的 Agent 预设；技能目录只在「技能发现」挂载时才算。
    let mounted = mounted_capabilities(cfg, session);
    let skills = if mounted.contains("skill-filesystem") {
        crate::skill::discover(cfg)
    } else {
        Vec::new()
    };
    let schemas = tools::schemas_mounted(cfg, &mounted, &skills);
    let allowed = tools::names(&schemas);
    let spec = compaction::spec(cfg);
    // 全局能力：内置插件没有开关，自动压缩只看配置，用量统计始终记录。
    let compaction_on = cfg.compact_auto;
    let usage_on = true;
    let mut used_tokens = 0usize;

    for step in 1..=cfg.max_steps {
        if cancel.as_ref().is_some_and(|flag| flag.load(Ordering::Relaxed)) {
            return Err(cancelled_error());
        }
        // DSH 的 pre-step：插话这一步才落库，因此它永远排在上一步的工具结果
        // 之后，不会出现在 tool_calls 和 tool_result 之间。
        if let Some(queue) = steers.as_ref() {
            record_pending_steers(session, queue)?;
        }
        // Pressure is checked before the request, like DSH's pre-step hook.
        // A resumed session has no live usage yet, so the replay estimate
        // seeds the measurement until the provider reports its own count.
        let mut messages = request_messages(cfg, session, &skills)?;
        let pressure = used_tokens.max(compaction::estimate_messages(&messages));
        used_tokens = pressure;
        if compaction_on && compaction::needed(spec, pressure) {
            match compact(cfg, provider, session, &sink, Some(pressure)).await {
                Ok(Some(compaction)) => {
                    emit(AgentEvent::Compacted { compaction });
                    // Rebuild from the replacement surface; the next response
                    // replaces this estimate with the provider's own count.
                    messages = request_messages(cfg, session, &skills)?;
                    used_tokens = compaction::estimate_messages(&messages)
                        .min(spec.threshold_tokens.saturating_sub(1));
                }
                // A sub-threshold configuration or nothing safe to shadow must
                // not kill the turn: DSH warns and continues as well.
                Ok(None) => {}
                Err(err) => eprintln!("kilux-agent: automatic compaction failed: {err:#}; continuing the turn"),
            }
        }

        // Accumulate locally as well as forwarding: if the request is
        // interrupted, the part the user already saw must still reach the log
        // (DSH keeps the interrupted assistant).
        let mut partial_content = String::new();
        let mut partial_reasoning = String::new();
        let streamed = {
            let mut streaming = |text: &str| {
                partial_content.push_str(text);
                emit(AgentEvent::Chunk(text.to_string()));
            };
            let mut thinking = |text: &str| {
                partial_reasoning.push_str(text);
                emit(AgentEvent::Reasoning(text.to_string()));
            };
            let stream = provider.stream(&messages, &schemas, &mut streaming, &mut thinking);
            tokio::pin!(stream);
            if let Some(flag) = cancel.as_ref() {
                tokio::select! {
                    result = &mut stream => result,
                    _ = wait_cancelled(flag.clone()) => Err(cancelled_error()),
                }
            } else {
                stream.await
            }
        };
        if let Err(err) = streamed {
            // Preserve whatever was already rendered before failing/stopping.
            record_partial(session, &partial_reasoning, &partial_content)?;
            return Err(err);
        }
        if cancel.as_ref().is_some_and(|flag| flag.load(Ordering::Relaxed)) {
            record_partial(session, &partial_reasoning, &partial_content)?;
            return Err(cancelled_error());
        }
        let result = streamed.expect("checked above");
        // 思维链单独落一行：重开会话时「思考」块还能显示。
        if !result.reasoning.trim().is_empty() {
            // reasoning 是原始行：不能走 record()（那会把内容再包一层 message）。
            session.append(&json!({
                "type": "reasoning",
                "data": {"text": result.reasoning, "time": crate::session::now_ms()},
            }))?;
        }
        if let Some(prompt_tokens) = result.prompt_tokens {
            used_tokens = prompt_tokens;
            if usage_on {
                // 落一行 usage：重开会话时回放它，底部的上下文占比才不会消失。
                session.record_usage(used_tokens, spec.threshold_tokens, cfg.context_window, result.cache_hit_tokens)?;
                emit(AgentEvent::Usage {
                    used: used_tokens,
                    threshold: spec.threshold_tokens,
                    window: cfg.context_window,
                });
            }
        }

        let mut assistant = json!({"role": "assistant", "content": result.content});
        if !result.tool_calls.is_empty() {
            let calls: Vec<Value> = result
                .tool_calls
                .iter()
                .map(|call| {
                    json!({
                        "id": call.id,
                        "type": "function",
                        "function": {"name": call.name, "arguments": call.arguments}
                    })
                })
                .collect();
            assistant["tool_calls"] = Value::Array(calls);
        }
        session.record(&assistant)?;

        if result.tool_calls.is_empty() {
            // 插话刚好赶在收尾时：这一轮不结束，再走一步把它接上。DSH 同样
            // 只在 next-step 为空时才允许 turn 结束，否则刚才那句话永远没人答。
            if step < cfg.max_steps {
                if let Some(queue) = steers.as_ref() {
                    if record_pending_steers(session, queue)? > 0 {
                        continue;
                    }
                }
            }
            emit(AgentEvent::TurnEnd);
            return Ok(());
        }

        for call in result.tool_calls {
            if cancel.as_ref().is_some_and(|flag| flag.load(Ordering::Relaxed)) {
                return Err(cancelled_error());
            }
            let access = permission::current(cfg, session);
            let args: Value = serde_json::from_str(&call.arguments).unwrap_or_else(|_| json!({}));
            if provider.verbose {
                eprintln!("▸ {}({})", call.name, brief(&call.arguments));
            }
            emit(AgentEvent::Tool {
                name: call.name.clone(),
                args: call.arguments.clone(),
                id: call.id.clone(),
            });
            // schema 里没有的工具说明被预设/能力关掉了；模型硬调也要给明确拒绝。
            let output = if !allowed.iter().any(|name| name == &call.name) {
                match crate::capability::tool_capability(&call.name) {
                    Some(client_capability) => format!(
                        "ERROR: tool `{}` is disabled by builtin plugin {client_capability}",
                        call.name
                    ),
                    None => format!("ERROR: unknown tool `{}`", call.name),
                }
            } else if let Some(flag) = cancel.as_ref() {
                // A running tool (web search, a long shell command) must stop
                // with the turn; dropping its future aborts HTTP and kills the
                // bash child via kill_on_drop.
                tokio::select! {
                    output = run_tool(cfg, session, access, &call.name, &call.arguments, &args, &emit, &gate) => output,
                    _ = wait_cancelled(flag.clone()) => return Err(cancelled_error()),
                }
            } else {
                run_tool(cfg, session, access, &call.name, &call.arguments, &args, &emit, &gate).await
            };
            emit(AgentEvent::ToolResult {
                name: call.name.clone(),
                content: output.clone(),
                id: call.id.clone(),
            });
            let tool_message = json!({
                "role": "tool",
                "tool_call_id": call.id,
                "content": output,
            });
            session.record(&tool_message)?;
        }

        if step == cfg.max_steps {
            anyhow::bail!("step limit reached ({}); session {}", cfg.max_steps, session.id);
        }
    }
    emit(AgentEvent::TurnEnd);
    Ok(())
}

/// The system prompt plus the session surface, rebuilt each step so a
/// permission switch reaches the model without rewriting durable history.
fn request_messages(cfg: &Config, session: &Session, skills: &[crate::skill::Skill]) -> Result<Vec<Value>> {
    let access = permission::current(cfg, session);
    let preset = crate::preset::resolve(cfg, session.knobs().agent_preset.as_deref());
    let mounted = mounted_capabilities(cfg, session);
    let schemas = tools::schemas_mounted(cfg, &mounted, skills);
    let allowed = tools::names(&schemas);
    let mut system = prompt::system_prompt(cfg, access, &allowed);
    // 能力贡献的提示词段（工作区指令 / 角色设定 / 时间）接在系统提示词后面。
    let mut sections = vec![system.clone()];
    sections.extend(prompt::mounted_extensions(cfg, &mounted, &preset.persona));
    system = sections.join("\n\n");
    let mut messages = Vec::new();
    messages.push(json!({"role": "system", "content": system}));
    messages.extend(
        repair_dangling_tool_calls(session.surface()?)
            .into_iter()
            .map(strip_steer_flag)
            .map(|message| expand_attachments(cfg, message)),
    );
    // DSH 把技能目录作为一条 user 消息放在末尾：每步都能看到，但不写进日志。
    if let Some(catalog) = crate::skill::catalog_message(skills) {
        messages.push(catalog);
    }
    Ok(messages)
}

/// 附件只在发往模型时展开：会话里仍保留干净的用户文字，UI 不会出现路径或
/// 整份文件。文本按 `<attachment name="...">` 包裹；二进制文件给一行说明，
/// 避免把不可读字节塞进上下文。
fn expand_attachments(cfg: &Config, message: Value) -> Value {
    if message.get("role").and_then(Value::as_str) != Some("user") {
        return message;
    }
    let Some(attachments) = message.get("attachments").and_then(Value::as_array) else {
        return message;
    };
    if attachments.is_empty() {
        return message;
    }
    let mut content = message
        .get("content")
        .and_then(Value::as_str)
        .unwrap_or_default()
        .to_string();
    let mut images: Vec<Value> = Vec::new();
    for attachment in attachments {
        let name = attachment.get("name").and_then(Value::as_str).unwrap_or("attachment");
        let raw = attachment.get("path").and_then(Value::as_str).unwrap_or_default();
        let Some(path) = upload_path(cfg, raw) else {
            content.push_str(&format!(
                "\n\n[attachment {name} is outside the upload directory and was not read]"
            ));
            continue;
        };
        let declared = attachment.get("mime").and_then(Value::as_str).unwrap_or_default();
        if let Some(mime) = image_mime(name, declared) {
            match std::fs::metadata(&path) {
                Ok(meta) if meta.len() > MAX_IMAGE_BYTES as u64 => {
                    content.push_str(&format!(
                        "\n\n[image {name} is larger than {} bytes and was not attached]",
                        MAX_IMAGE_BYTES
                    ));
                }
                Ok(meta) => match std::fs::read(&path) {
                    Ok(bytes) => {
                        use base64::Engine;
                        content.push_str(&format!(
                            "\n\n[Image \"{}\" ({} bytes, {})]",
                            attachment_label(name),
                            meta.len(),
                            mime
                        ));
                        images.push(json!({
                            "name": name,
                            "mime": mime,
                            "data": base64::engine::general_purpose::STANDARD.encode(&bytes),
                        }));
                    }
                    Err(err) => content.push_str(&format!(
                        "\n\n[image {name} could not be read: {err}]"
                    )),
                },
                Err(err) => content.push_str(&format!(
                    "\n\n[image {name} could not be read: {err}]"
                )),
            }
            continue;
        }
        // 非图片文件按 DSH 的做法：原样保存，只给模型一行只读路径，让它在
        // 需要时用文件工具读取；不把整份内容塞进上下文。
        match std::fs::metadata(&path) {
            Ok(meta) => content.push_str(&format!(
                "\n\n[File \"{}\" ({} bytes): verbatim read-only copy saved at \"{}\". Read that path with your file tools when its contents are needed; copy it to a writable location before modifying it.]",
                attachment_label(name),
                meta.len(),
                path.display()
            )),
            Err(err) => content.push_str(&format!(
                "\n\n[file {name} could not be read: {err}]"
            )),
        }
    }
    let mut message = message;
    if let Some(object) = message.as_object_mut() {
        object.insert("content".to_string(), Value::String(content));
        object.remove("attachments");
        if !images.is_empty() {
            object.insert("images".to_string(), Value::Array(images));
        }
    }
    message
}

const MAX_IMAGE_BYTES: usize = 4 * 1024 * 1024;

/// Only the formats the provider protocols accept as inline images.
fn image_mime(name: &str, declared: &str) -> Option<&'static str> {
    let declared = declared.trim().to_ascii_lowercase();
    let lower = name.to_ascii_lowercase();
    let known = if declared == "image/png" || lower.ends_with(".png") {
        Some("image/png")
    } else if declared == "image/jpeg" || lower.ends_with(".jpg") || lower.ends_with(".jpeg") {
        Some("image/jpeg")
    } else if declared == "image/webp" || lower.ends_with(".webp") {
        Some("image/webp")
    } else if declared == "image/gif" || lower.ends_with(".gif") {
        Some("image/gif")
    } else {
        None
    };
    known
}

/// Only files the app copied into `~/.kilux/uploads` may be attached; the
/// canonical check also rejects a symlink that points outside that directory.
fn upload_path(cfg: &Config, raw: &str) -> Option<std::path::PathBuf> {
    let root = std::fs::canonicalize(cfg.home.join(".kilux/uploads")).ok()?;
    let path = std::fs::canonicalize(raw).ok()?;
    (path.starts_with(&root) && path.is_file()).then_some(path)
}

fn attachment_label(text: &str) -> String {
    text.replace('"', "'").replace('\n', " ")
}

/// Persist the part of a stream the user already saw when the turn stops or
/// fails before the normal assistant row is written.
fn record_partial(session: &Session, reasoning: &str, content: &str) -> Result<()> {
    if !reasoning.trim().is_empty() {
        session.append(&json!({
            "type": "reasoning",
            "data": {"text": reasoning, "time": crate::session::now_ms()},
        }))?;
    }
    if !content.trim().is_empty() {
        session.record(&json!({"role": "assistant", "content": content}))?;
    }
    Ok(())
}

/// Steering messages carry a log-only marker; no provider accepts the field.
fn strip_steer_flag(mut message: Value) -> Value {
    if let Some(object) = message.as_object_mut() {
        object.remove("steer");
    }
    message
}

/// A turn killed between recording an assistant `tool_calls` row and its tool
/// results leaves an invalid exchange behind: every provider protocol requires
/// one result per call, and rejecting the request forever is indistinguishable
/// from a hung session. Before every request, fill each missing result with an
/// explicit error so the model can see the failure and continue.
///
/// Ordering is repaired at the same time. Older builds wrote steering rows
/// straight into the log, which could land a `user` message between a
/// `tool_calls` row and its result; the result then looked missing, a synthetic
/// one was emitted first, and the real one showed up a second time under the
/// same id, which providers reject outright (`each tool_use must have a single
/// result`). Results are therefore collected by id regardless of what sits
/// between them, emitted once, right after their assistant row, and any tool
/// row that no `tool_calls` row claims is dropped.
fn repair_dangling_tool_calls(messages: Vec<Value>) -> Vec<Value> {
    use std::collections::{HashMap, HashSet};

    let mut results: HashMap<String, Value> = HashMap::new();
    for message in &messages {
        if message.get("role").and_then(Value::as_str) != Some("tool") {
            continue;
        }
        let Some(id) = message.get("tool_call_id").and_then(Value::as_str) else { continue };
        if id.is_empty() {
            continue;
        }
        results.entry(id.to_string()).or_insert_with(|| message.clone());
    }

    let mut emitted: HashSet<String> = HashSet::new();
    let mut out = Vec::with_capacity(messages.len());
    for message in messages {
        // Tool rows only travel with their assistant row, never on their own.
        if message.get("role").and_then(Value::as_str) == Some("tool") {
            continue;
        }
        let calls: Vec<String> = message
            .get("tool_calls")
            .and_then(Value::as_array)
            .map(|calls| {
                calls
                    .iter()
                    .filter_map(|call| call.get("id").and_then(Value::as_str))
                    .filter(|id| !id.is_empty())
                    .map(str::to_string)
                    .collect()
            })
            .unwrap_or_default();
        out.push(message);
        for id in calls {
            if !emitted.insert(id.clone()) {
                continue;
            }
            out.push(match results.get(&id) {
                Some(result) => result.clone(),
                None => json!({
                    "role": "tool",
                    "tool_call_id": id,
                    "content": "ERROR: this tool call did not return a result (the turn was interrupted). The tool may not have run; do not assume it did.",
                }),
            });
        }
    }
    out
}

/// 会话实际挂载的会话能力：会话记录的 Agent 预设 → 它的 mounts。
fn mounted_capabilities(cfg: &Config, session: &Session) -> std::collections::BTreeSet<String> {
    let preset = crate::preset::resolve(cfg, session.knobs().agent_preset.as_deref());
    crate::preset::mounted(cfg, &preset)
}

/// Execute one call, asking the gate when the standing sandbox refuses it.
async fn run_tool(
    cfg: &Config,
    session: &Session,
    access: Access,
    name: &str,
    raw_args: &str,
    args: &Value,
    emit: &impl Fn(AgentEvent),
    gate: &Gate,
) -> String {
    let outcome = match tokio::time::timeout(
        std::time::Duration::from_secs(600),
        tools::execute(name, args, cfg, access, false),
    )
    .await
    {
        Ok(outcome) => outcome,
        Err(_) => return format!("ERROR: tool `{name}` timed out after 600s without returning"),
    };
    match outcome {
        Outcome::Content(text) => text,
        Outcome::Escalate(reason) => {
            if !access.auto_allow(cfg) {
                let request = ApprovalRequest {
                    id: format!("{}-{}", session.id, unix_millis()),
                    tool: name.to_string(),
                    args: raw_args.to_string(),
                    reason: reason.clone(),
                };
                emit(AgentEvent::Approval { request: request.clone() });
                let approved = gate(request.clone()).await;
                emit(AgentEvent::ApprovalSettled { id: request.id, approved });
                if !approved {
                    return format!("ERROR: denied by the user — {reason}");
                }
            }
            match tokio::time::timeout(
                std::time::Duration::from_secs(600),
                tools::execute(name, args, cfg, access, true),
            )
            .await
            {
                Err(_) => format!("ERROR: tool `{name}` timed out after 600s without returning"),
                Ok(Outcome::Content(text)) => text,
                Ok(Outcome::Escalate(reason)) => {
                    format!("ERROR: still refused with full access — {reason}")
                }
            }
        }
    }
}

/// Replace the compacted span with a checkpoint.
///
/// `used_tokens` is the provider-reported pressure that triggered the call;
/// `None` forces a manual compaction regardless of pressure.
pub async fn compact(
    cfg: &Config,
    provider: &Provider,
    session: &Session,
    emit: &EventSink,
    used_tokens: Option<usize>,
) -> Result<Option<Compaction>> {
    let surface = session.surface()?;
    let has_checkpoint = session.latest_compaction()?.is_some();
    let spec = compaction::spec(cfg);
    let Some((start, end)) = compaction::select_range(&surface, spec.retain_tokens) else {
        if used_tokens.is_some() {
            // Nothing safe to summarize: say so instead of silently growing.
            anyhow::bail!(
                "no safe compaction range: {} messages on the surface",
                surface.len()
            );
        }
        return Ok(None);
    };
    let span = &surface[start..=end];
    let access = permission::current(cfg, session);
    let system = prompt::system_prompt(cfg, access, &[]);
    let messages = compaction::summarization_messages(&system, span);
    let mut discard = |_: &str| {};
    let mut ignore_reasoning = |_text: &str| {};
    let result = provider
        .stream(&messages, &[], &mut discard, &mut ignore_reasoning)
        .await?;
    let summary = result.content.trim().to_string();
    if summary.is_empty() {
        anyhow::bail!("summarization produced no text summary content");
    }

    let base = session
        .latest_compaction()?
        .map(|previous| previous.shadowed_through)
        .unwrap_or(0);
    let shadowed_items = span.len();
    let record = Compaction {
        seq: 0,
        summary,
        // The checkpoint message itself is not a recorded message, so a
        // surface that starts with one shadows one fewer log row.
        shadowed_through: base + shadowed_items - usize::from(has_checkpoint),
        shadowed_items,
        shadowed_tokens: span
            .iter()
            .map(compaction::estimate_tokens)
            .sum::<usize>(),
        time: unix_millis(),
    };
    session.record_compaction(&record)?;
    // Re-read so the returned record carries its log seq for clients.
    let stored = session.latest_compaction()?.unwrap_or(record);
    emit(AgentEvent::Usage {
        used: compaction::estimate_messages(&session.surface()?),
        threshold: spec.threshold_tokens,
        window: cfg.context_window,
    });
    Ok(Some(stored))
}

fn unix_millis() -> u64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

fn brief(arguments: &str) -> String {
    let mut text = arguments.replace('\n', " ");
    text.truncate(160);
    text
}

#[cfg(test)]
mod tests {
    use super::{expand_attachments, repair_dangling_tool_calls};
    use crate::config::Config;
    use serde_json::json;

    #[test]
    fn partial_stream_is_recorded_for_replay() {
        let nanos = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let home = std::env::temp_dir().join(format!("kilux-partial-{nanos}"));
        std::fs::create_dir_all(&home).unwrap();
        let session = crate::session::Session::create(&home, std::path::Path::new("/tmp")).unwrap();
        super::record_partial(&session, "thinking", "half an answer").unwrap();
        let rows = session.log();
        assert!(rows.iter().any(|row| row["type"] == "reasoning"
            && row["data"]["text"] == "thinking"));
        assert!(rows.iter().any(|row| row["type"] == "message"
            && row["message"]["role"] == "assistant"
            && row["message"]["content"] == "half an answer"));
    }

    #[test]
    fn steering_marker_never_reaches_a_provider() {
        let message = super::strip_steer_flag(json!({
            "role": "user",
            "content": "also check X",
            "steer": true,
        }));
        assert_eq!(message, json!({"role": "user", "content": "also check X"}));
    }

    #[test]
    fn interrupted_tool_call_gets_an_error_result() {
        let messages = vec![
            json!({"role": "user", "content": "run it"}),
            json!({"role": "assistant", "content": "", "tool_calls": [
                {"id": "call-1", "type": "function", "function": {"name": "bash", "arguments": "{}"}}
            ]}),
            json!({"role": "user", "content": "next"}),
        ];
        let repaired = repair_dangling_tool_calls(messages);
        assert_eq!(repaired.len(), 4);
        assert_eq!(repaired[2]["role"], "tool");
        assert_eq!(repaired[2]["tool_call_id"], "call-1");
        assert!(repaired[2]["content"].as_str().unwrap().contains("interrupted"));
        assert_eq!(repaired[3]["content"], "next");
    }

    /// 旧版把插话直接写进日志，于是历史里出现
    /// assistant(tool_calls X) → user(插话) → tool(X)。修复后结果必须紧跟在
    /// assistant 后面且只有一条，插话排到它之后。
    #[test]
    fn a_steer_between_a_tool_call_and_its_result_is_moved_after_the_result() {
        let messages = vec![
            json!({"role": "user", "content": "run it"}),
            json!({"role": "assistant", "content": "", "tool_calls": [
                {"id": "call-1", "type": "function", "function": {"name": "bash", "arguments": "{}"}}
            ]}),
            json!({"role": "user", "content": "用户名kilua"}),
            json!({"role": "tool", "tool_call_id": "call-1", "content": "real output"}),
        ];
        let repaired = repair_dangling_tool_calls(messages);
        assert_eq!(repaired.len(), 4);
        assert_eq!(repaired[2]["role"], "tool");
        assert_eq!(repaired[2]["tool_call_id"], "call-1");
        assert_eq!("real output", repaired[2]["content"]);
        assert_eq!(repaired[3]["content"], "用户名kilua");
        let results = repaired.iter()
            .filter(|message| message["tool_call_id"] == "call-1")
            .count();
        assert_eq!(1, results, "one tool_use may only carry one result");
    }

    /// 同一条历史被反复修复时，重复的结果行也只留第一条。
    #[test]
    fn duplicate_tool_results_are_collapsed() {
        let messages = vec![
            json!({"role": "assistant", "content": "", "tool_calls": [
                {"id": "a", "type": "function", "function": {"name": "bash", "arguments": "{}"}}
            ]}),
            json!({"role": "tool", "tool_call_id": "a", "content": "first"}),
            json!({"role": "tool", "tool_call_id": "a", "content": "second"}),
        ];
        let repaired = repair_dangling_tool_calls(messages);
        assert_eq!(repaired.len(), 2);
        assert_eq!(repaired[1]["content"], "first");
    }

    /// 没有 tool_calls 认领的结果行会让 provider 直接拒收，丢掉。
    #[test]
    fn orphan_tool_results_are_dropped() {
        let messages = vec![
            json!({"role": "user", "content": "hi"}),
            json!({"role": "tool", "tool_call_id": "ghost", "content": "stray"}),
        ];
        let repaired = repair_dangling_tool_calls(messages);
        assert_eq!(repaired.len(), 1);
        assert_eq!(repaired[0]["content"], "hi");
    }

    /// 插话排队后由步骤边界统一落库：行是 steer、内容不丢，队列清空。
    #[test]
    fn pending_steers_are_recorded_at_the_step_boundary() {
        let home = std::env::temp_dir().join(format!("kilux-steer-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&home);
        std::fs::create_dir_all(&home).unwrap();
        let session = crate::session::Session::create(&home, std::path::Path::new("/tmp")).unwrap();
        let queue: super::SteerQueue = std::sync::Arc::new(std::sync::Mutex::new(vec![
            "first".to_string(),
            "second".to_string(),
        ]));

        let recorded = super::record_pending_steers(&session, &queue).unwrap();
        assert_eq!(2, recorded);
        assert!(queue.lock().unwrap().is_empty());
        let rows: Vec<serde_json::Value> = session.log().into_iter()
            .filter(|row| row["type"] == "message")
            .map(|row| row["message"].clone())
            .collect();
        assert_eq!(2, rows.len());
        assert_eq!(rows[0], json!({"role": "user", "content": "first", "steer": true}));
        assert_eq!(rows[1], json!({"role": "user", "content": "second", "steer": true}));

        // 没东西可落时不写空行。
        assert_eq!(0, super::record_pending_steers(&session, &queue).unwrap());
        assert_eq!(2, session.log().iter().filter(|row| row["type"] == "message").count());
        let _ = std::fs::remove_dir_all(&home);
    }

    #[test]
    fn answered_tool_calls_are_left_alone() {
        let messages = vec![
            json!({"role": "assistant", "content": "", "tool_calls": [
                {"id": "a", "type": "function", "function": {"name": "bash", "arguments": "{}"}},
                {"id": "b", "type": "function", "function": {"name": "read", "arguments": "{}"}}
            ]}),
            json!({"role": "tool", "tool_call_id": "a", "content": "one"}),
            json!({"role": "tool", "tool_call_id": "b", "content": "two"}),
        ];
        let repaired = repair_dangling_tool_calls(messages);
        assert_eq!(repaired.len(), 3);
        assert_eq!(repaired[1]["content"], "one");
        assert_eq!(repaired[2]["content"], "two");
    }

    #[test]
    fn a_partially_answered_exchange_only_fills_the_missing_call() {
        let messages = vec![
            json!({"role": "assistant", "content": "", "tool_calls": [
                {"id": "a", "type": "function", "function": {"name": "bash", "arguments": "{}"}},
                {"id": "b", "type": "function", "function": {"name": "read", "arguments": "{}"}}
            ]}),
            json!({"role": "tool", "tool_call_id": "a", "content": "one"}),
        ];
        let repaired = repair_dangling_tool_calls(messages);
        assert_eq!(repaired.len(), 3);
        assert_eq!(repaired[2]["tool_call_id"], "b");
        assert_eq!(repaired[2]["role"], "tool");
    }
    fn attachment_fixture() -> (Config, std::path::PathBuf) {
        let cfg = Config::for_tests();
        let dir = cfg.home.join(".kilux/uploads");
        std::fs::create_dir_all(&dir).unwrap();
        let path = dir.join("note.txt");
        std::fs::write(&path, "hello attachment").unwrap();
        (cfg, path)
    }

    #[test]
    fn a_text_attachment_becomes_a_read_only_path_handle() {
        let (cfg, path) = attachment_fixture();
        let message = json!({
            "role": "user",
            "content": "read this",
            "attachments": [{"name": "note.txt", "path": path}],
        });
        let expanded = expand_attachments(&cfg, message);
        let content = expanded["content"].as_str().unwrap();
        assert!(content.starts_with("read this"));
        assert!(content.contains("verbatim read-only copy saved at"));
        assert!(content.contains("note.txt"));
        assert!(!content.contains("hello attachment"));
        assert!(expanded.get("attachments").is_none());
    }

    #[test]
    fn an_image_attachment_becomes_a_provider_image_block() {
        let cfg = Config::for_tests();
        let dir = cfg.home.join(".kilux/uploads");
        std::fs::create_dir_all(&dir).unwrap();
        let path = dir.join("pixel.png");
        let png = [0x89u8, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A];
        std::fs::write(&path, png).unwrap();
        let message = json!({
            "role": "user",
            "content": "",
            "attachments": [{"name": "pixel.png", "path": path, "mime": "image/png"}],
        });
        let expanded = expand_attachments(&cfg, message);
        let images = expanded["images"].as_array().unwrap();
        assert_eq!(images.len(), 1);
        assert_eq!(images[0]["mime"], "image/png");
        assert_eq!(images[0]["data"], "iVBORw0KGgo=");
        assert!(expanded.get("attachments").is_none());
    }

    #[test]
    fn an_attachment_outside_uploads_is_not_read() {
        let cfg = Config::for_tests();
        let path = cfg.home.join("secret.txt");
        std::fs::write(&path, "TOP-SECRET-BODY").unwrap();
        let message = json!({
            "role": "user",
            "content": "read this",
            "attachments": [{"name": "secret.txt", "path": path}],
        });
        let expanded = expand_attachments(&cfg, message);
        let content = expanded["content"].as_str().unwrap();
        assert!(content.contains("outside the upload directory"));
        assert!(!content.contains("TOP-SECRET-BODY"));
    }

}
