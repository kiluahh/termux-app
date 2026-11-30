//! Append-only JSONL session store under `~/.kilux/sessions/`.

use anyhow::{bail, Context, Result};
use serde_json::{json, Value};
use std::fs::{self, OpenOptions};
use std::io::Write;
use std::path::{Path, PathBuf};

/// One durable session: a single append-only file.
pub struct Session {
    pub id: String,
    pub path: PathBuf,
}

/// 当前时间（毫秒），写入 reasoning 等带时间的行。
pub fn now_ms() -> u64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|duration| duration.as_millis() as u64)
        .unwrap_or(0)
}

/// One Session's model selection (provider, model id, reasoning effort).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ModelSelection {
    pub provider: String,
    pub model: String,
    pub reasoning: Option<String>,
}

impl Session {
    /// Create a fresh session file with a sortable id.
    /// @param state_dir - root holding `sessions/`.
    /// @param workspace - project directory this Session works in.
    pub fn create(state_dir: &Path, workspace: &Path) -> Result<Session> {
        let dir = state_dir.join("sessions");
        fs::create_dir_all(&dir).with_context(|| format!("create {}", dir.display()))?;
        let nanos = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|d| d.as_nanos())
            .unwrap_or(0);
        let id = format!("{nanos:x}");
        let path = dir.join(format!("{id}.jsonl"));
        OpenOptions::new()
            .create_new(true)
            .write(true)
            .open(&path)
            .with_context(|| format!("create session {}", path.display()))?;
        let session = Session { id, path };
        session.append(&json!({
            "type": "session",
            "id": session.id,
            "created": chrono_like_now(),
            "workspace": workspace.display().to_string(),
        }))?;
        Ok(session)
    }

    /// Project directory recorded when the Session was created.
    /// @param fallback - daemon workspace used by Sessions written before this field existed.
    /// @returns the recorded workspace, or `fallback`.
    pub fn workspace(&self, fallback: &Path) -> std::path::PathBuf {
        let Ok(text) = fs::read_to_string(&self.path) else { return fallback.to_path_buf() };
        for line in text.lines().take(4) {
            let Ok(value) = serde_json::from_str::<Value>(line) else { continue };
            if value.get("type").and_then(Value::as_str) != Some("session") {
                continue;
            }
            if let Some(path) = value.get("workspace").and_then(Value::as_str) {
                if !path.is_empty() {
                    return PathBuf::from(path);
                }
            }
            break;
        }
        fallback.to_path_buf()
    }

    /// Reopen an existing session by id.
    pub fn open(state_dir: &Path, id: &str) -> Result<Session> {
        if id.is_empty() || id.contains(['/', '.', '\\']) {
            bail!("invalid session id: {id}");
        }
        let path = state_dir.join("sessions").join(format!("{id}.jsonl"));
        if !path.exists() {
            bail!("no such session: {id}");
        }
        Ok(Session { id: id.to_string(), path })
    }

    /// One row per stored session: id, a title taken from the first user
    /// message, and the file's modification time in milliseconds.
    pub fn summaries(state_dir: &Path) -> Result<Vec<Value>> {
        let dir = state_dir.join("sessions");
        let mut rows = Vec::new();
        let Ok(entries) = fs::read_dir(&dir) else { return Ok(rows) };
        for entry in entries.flatten() {
            let path = entry.path();
            let Some(stem) = path.file_name().and_then(|n| n.to_str()).and_then(|n| n.strip_suffix(".jsonl"))
            else { continue };
            let updated = fs::metadata(&path)
                .and_then(|meta| meta.modified())
                .ok()
                .and_then(|time| time.duration_since(std::time::UNIX_EPOCH).ok())
                .map(|d| d.as_millis())
                .unwrap_or(0);
            let handle = Session { id: stem.to_string(), path: path.clone() };
            // 空会话不进列表：它就是「点了新会话但什么都没发」留下的壳（DSH 的 blank）。
            if handle.is_blank() {
                continue;
            }
            let meta = handle.meta();
            let title = meta
                .get("title")
                .and_then(Value::as_str)
                .map(str::to_string)
                .unwrap_or_else(|| title_of(&path));
            rows.push(json!({
                "id": stem,
                "title": title,
                "updatedAt": updated,
                "workspace": workspace_of(&path),
                "pinned": meta.get("pinned").and_then(Value::as_bool).unwrap_or(false),
                "archived": meta.get("archived").and_then(Value::as_bool).unwrap_or(false),
            }));
        }
        rows.sort_by(|left, right| {
            let pinned_left = left["pinned"].as_bool().unwrap_or(false);
            let pinned_right = right["pinned"].as_bool().unwrap_or(false);
            pinned_right.cmp(&pinned_left).then_with(|| {
                right["updatedAt"].as_u64().unwrap_or(0).cmp(&left["updatedAt"].as_u64().unwrap_or(0))
            })
        });
        Ok(rows)
    }

    /// Duplicate the session id list, newest first.
    pub fn list(state_dir: &Path) -> Result<Vec<String>> {
        let dir = state_dir.join("sessions");
        let mut ids = Vec::new();
        if let Ok(entries) = fs::read_dir(&dir) {
            for entry in entries.flatten() {
                let name = entry.file_name().to_string_lossy().to_string();
                if let Some(stem) = name.strip_suffix(".jsonl") {
                    ids.push(stem.to_string());
                }
            }
        }
        ids.sort_unstable();
        ids.reverse();
        Ok(ids)
    }

    /// Append one JSON object as a line and fsync it.
    pub fn append(&self, value: &Value) -> Result<()> {
        let mut file = OpenOptions::new()
            .append(true)
            .open(&self.path)
            .with_context(|| format!("append {}", self.path.display()))?;
        let line = serde_json::to_string(value)?;
        file.write_all(line.as_bytes())?;
        file.write_all(b"\n")?;
        file.sync_data()?;
        Ok(())
    }

    /// Every conversation message recorded so far (system prompt excluded).
    pub fn messages(&self) -> Result<Vec<Value>> {
        Ok(self.rows()?.into_iter().filter_map(|row| row.message).collect())
    }

    /// Display title: a user-edited title, else the first user message.
    pub fn title(&self) -> String {
        self.meta()
            .get("title")
            .and_then(Value::as_str)
            .map(str::to_string)
            .unwrap_or_else(|| title_of(&self.path))
    }

    /// The model's current surface: the checkpoint left by the latest
    /// compaction followed by the messages recorded after it.
    ///
    /// DSH keeps the whole log and shadows the compacted span, so replay is
    /// exact while the prompt only carries the summary plus the live tail.
    pub fn surface(&self) -> Result<Vec<Value>> {
        let rows = self.rows()?;
        let latest = rows.iter().rev().find_map(|row| row.compaction.clone());
        let start = latest.as_ref().map(|compaction| compaction.shadowed_through).unwrap_or(0);
        let mut out = Vec::new();
        if let Some(compaction) = &latest {
            out.push(json!({
                "role": "user",
                "content": crate::compaction::checkpoint_message(&compaction.summary),
            }));
        }
        let mut seen = 0usize;
        for row in rows {
            let Some(message) = row.message else { continue };
            if seen >= start {
                out.push(message);
            }
            seen += 1;
        }
        Ok(out)
    }

    /// The latest compaction record, if the log holds one.
    pub fn latest_compaction(&self) -> Result<Option<Compaction>> {
        Ok(self
            .rows()?
            .into_iter()
            .filter_map(|row| row.compaction)
            .next_back())
    }

    /// One compaction record by its log seq.
    pub fn compaction_at(&self, seq: usize) -> Result<Option<Compaction>> {
        Ok(self
            .rows()?
            .into_iter()
            .filter(|row| row.index == seq)
            .filter_map(|row| row.compaction)
            .next())
    }

    /// Record one finished compaction: the summary and the span it shadows.
    pub fn record_compaction(&self, compaction: &Compaction) -> Result<()> {
        self.append(&json!({
            "type": "compaction",
            "data": {
                "summary": compaction.summary,
                "shadowedThrough": compaction.shadowed_through,
                "shadowedItems": compaction.shadowed_items,
                "shadowedTokens": compaction.shadowed_tokens,
                "time": compaction.time,
            }
        }))
    }

    /// 记一个旋钮行（`type` + `data`）；权限与 Agent 预设都走这里，客户端回放时按 type 折叠。
    pub fn record_knob(&self, kind: &str, value: &str) -> Result<()> {
        self.append(&json!({"type": kind, "data": {"preset": value}}))
    }

    /// Permission knobs recorded by presets, latest value per knob.
    pub fn knobs(&self) -> Knobs {
        let mut knobs = Knobs::default();
        for row in self.rows().unwrap_or_default() {
            match row.kind.as_str() {
                "permission/preset" => knobs.preset = row.data_string("preset"),
                "sandbox/mode" => knobs.sandbox = row.data_string("mode"),
                "approval/policy" => knobs.approval = row.data_string("policy"),
                "agent/preset" => knobs.agent_preset = row.data_string("preset"),
                _ => {}
            }
        }
        knobs
    }

    /// Copy the first `through` log rows into a fresh session.
    ///
    /// `through` is the inclusive log index of the message to branch at; -1
    /// copies everything recorded so far. Only `message` and `compaction` rows
    /// travel: permission knobs and usage belong to the original run.
    pub fn fork(&self, state_dir: &Path, workspace: &Path, through: i64) -> Result<Session> {
        let rows = self.log();
        let limit = if through < 0 { rows.len() } else { (through as usize + 1).min(rows.len()) };
        let forked = Session::create(state_dir, workspace)?;
        for row in rows.iter().take(limit) {
            let kind = row.get("type").and_then(Value::as_str).unwrap_or_default();
            if kind != "message" && kind != "compaction" {
                continue;
            }
            forked.append(row)?;
        }
        Ok(forked)
    }

    /// Every recorded log row as raw JSON, in file order (for replay).
    pub fn log(&self) -> Vec<Value> {
        let text = fs::read_to_string(&self.path).unwrap_or_default();
        text.lines()
            .filter_map(|line| serde_json::from_str::<Value>(line).ok())
            .collect()
    }

    /// 一条消息都没发过的会话（DSH 的 blank）：只有 session/model/pin 这类元数据行。
    ///
    /// 侧边栏不列它们，新建会话时也优先复用/清理它们——否则每点一次「新会话」
    /// 都会在列表里留下一个空壳。
    pub fn is_blank(&self) -> bool {
        !self.log().iter().any(|row| {
            match row.get("type").and_then(Value::as_str).unwrap_or_default() {
                "message" => row
                    .get("message")
                    .and_then(|message| message.get("role"))
                    .and_then(Value::as_str)
                    .is_some_and(|role| role != "system"),
                "reasoning" | "usage" | "compaction" | "error" | "cancelled" => true,
                _ => false,
            }
        })
    }

    /// Every parsed log row, in file order.
    fn rows(&self) -> Result<Vec<Row>> {
        let text = fs::read_to_string(&self.path).unwrap_or_default();
        let mut rows = Vec::new();
        for (index, line) in text.lines().enumerate() {
            let Ok(value) = serde_json::from_str::<Value>(line) else { continue };
            let kind = value.get("type").and_then(Value::as_str).unwrap_or_default().to_string();
            let message = if kind == "message" {
                value.get("message").filter(|message| {
                    message.get("role").and_then(Value::as_str) != Some("system")
                }).cloned()
            } else {
                None
            };
            let compaction = if kind == "compaction" {
                let data = value.get("data");
                Some(Compaction {
                    seq: index,
                    summary: data
                        .and_then(|data| data.get("summary"))
                        .and_then(Value::as_str)
                        .unwrap_or_default()
                        .to_string(),
                    shadowed_through: data
                        .and_then(|data| data.get("shadowedThrough"))
                        .and_then(Value::as_u64)
                        .unwrap_or(0) as usize,
                    shadowed_items: data
                        .and_then(|data| data.get("shadowedItems"))
                        .and_then(Value::as_u64)
                        .unwrap_or(0) as usize,
                    shadowed_tokens: data
                        .and_then(|data| data.get("shadowedTokens"))
                        .and_then(Value::as_u64)
                        .unwrap_or(0) as usize,
                    time: data
                        .and_then(|data| data.get("time"))
                        .and_then(Value::as_u64)
                        .unwrap_or(0),
                })
            } else {
                None
            };
            rows.push(Row { index, kind, value, message, compaction });
        }
        Ok(rows)
    }

    /// Record the provider-reported pressure of one request.
    pub fn record_usage(&self, used: usize, threshold: usize, window: usize, cache_hit: usize) -> Result<()> {
        self.append(&json!({
            "type": "usage",
            "data": {"used": used, "threshold": threshold, "window": window, "cacheHit": cache_hit},
        }))
    }

    /// Mark this session as read now (the client just displayed it).
    ///
    /// The timestamp lives in a sidecar file rather than the transcript: a
    /// `read` row would bump the log's mtime *after* the timestamp it stores,
    /// which is exactly the write `unread()` would then report.
    pub fn mark_read(&self, at: u64) -> Result<()> {
        let path = self.read_path();
        if let Some(parent) = path.parent() {
            fs::create_dir_all(parent)?;
        }
        // Store the log length too: byte-for-byte growth is a deterministic
        // unread signal where file mtimes can share one timestamp tick.
        let len = fs::metadata(&self.path).map(|meta| meta.len()).unwrap_or(0);
        fs::write(&path, format!("{at} {len}"))?;
        Ok(())
    }

    /// `(timestamp, log length at read time)`; length is 0 for old sidecars.
    fn read_state(&self) -> Option<(u64, u64)> {
        let text = fs::read_to_string(self.read_path()).ok()?;
        let mut parts = text.split_whitespace();
        let at = parts.next()?.parse::<u64>().ok()?;
        let len = parts.next().and_then(|value| value.parse::<u64>().ok()).unwrap_or(0);
        Some((at, len))
    }

    fn read_path(&self) -> PathBuf {
        self.path.with_extension("read")
    }

    /// Last read timestamp, or 0 when the client never reported one. Old logs
    /// that already carry a `read` row are still honoured.
    pub fn last_read(&self) -> u64 {
        if let Some((at, _)) = self.read_state() {
            return at;
        }
        self.log()
            .iter()
            .filter(|row| row.get("type").and_then(Value::as_str) == Some("read"))
            .filter_map(|row| row.get("data")?.get("at")?.as_u64())
            .last()
            .unwrap_or(0)
    }

    /// True when the transcript changed after the last read (new output arrived).
    pub fn unread(&self) -> bool {
        let Ok(meta) = fs::metadata(&self.path) else { return false };
        if let Some((_, len)) = self.read_state() {
            if len > 0 {
                return meta.len() > len;
            }
        }
        let modified = meta
            .modified()
            .ok()
            .and_then(|time| time.duration_since(std::time::UNIX_EPOCH).ok())
            .map(|duration| duration.as_millis() as u64)
            .unwrap_or(0);
        modified > self.last_read() + 1
    }

    /// Record this session's model selection (DSH keeps it per Session rather
    /// than in the global settings).
    pub fn select_model(&self, provider: &str, model: &str, reasoning: Option<&str>) -> Result<()> {
        self.append(&json!({
            "type": "model",
            "data": {"provider": provider, "model": model, "reasoning": reasoning},
        }))
    }

    /// Latest selection recorded for this session, if any.
    pub fn model_selection(&self) -> Option<ModelSelection> {
        let mut found: Option<ModelSelection> = None;
        for row in self.log() {
            if row.get("type").and_then(Value::as_str) != Some("model") {
                continue;
            }
            let data = row.get("data")?;
            let provider = data.get("provider").and_then(Value::as_str)?.to_string();
            let model = data.get("model").and_then(Value::as_str)?.to_string();
            let reasoning = data
                .get("reasoning")
                .and_then(Value::as_str)
                .filter(|value| !value.is_empty())
                .map(str::to_string);
            found = Some(ModelSelection { provider, model, reasoning });
        }
        found
    }

    /// 用户改过的标题、置顶、归档三项元信息（最后写的赢）。
    pub fn meta(&self) -> Value {
        let mut title: Option<String> = None;
        let mut pinned = false;
        let mut archived = false;
        for row in self.log() {
            let data = row.get("data");
            match row.get("type").and_then(Value::as_str).unwrap_or_default() {
                "title" => {
                    if let Some(value) = data.and_then(|d| d.get("title")).and_then(Value::as_str) {
                        title = Some(value.to_string());
                    }
                }
                "pin" => pinned = data.and_then(|d| d.get("pinned")).and_then(Value::as_bool).unwrap_or(false),
                "archive" => archived = data.and_then(|d| d.get("archived")).and_then(Value::as_bool).unwrap_or(false),
                _ => {}
            }
        }
        json!({"title": title, "pinned": pinned, "archived": archived})
    }

    /// Change the working directory recorded in the session header.
    ///
    /// Draft sessions have no messages yet, so rewriting the first JSONL row is
    /// safe and keeps sidebar grouping (which reads the header) truthful.
    pub fn set_workspace(&self, workspace: &Path) -> Result<()> {
        let text = fs::read_to_string(&self.path)
            .with_context(|| format!("read {}", self.path.display()))?;
        let mut lines = text.lines();
        let first = lines.next().context("session file is empty")?;
        let mut header: Value = serde_json::from_str(first).context("parse session header")?;
        if header.get("type").and_then(Value::as_str) != Some("session") {
            anyhow::bail!("first session row is not a session header");
        }
        header["workspace"] = json!(workspace.display().to_string());
        let mut out = serde_json::to_string(&header)?;
        out.push('\n');
        for line in lines {
            out.push_str(line);
            out.push('\n');
        }
        let tmp = self.path.with_extension("jsonl.tmp");
        fs::write(&tmp, out).with_context(|| format!("write {}", tmp.display()))?;
        fs::rename(&tmp, &self.path)
            .with_context(|| format!("rename {} -> {}", tmp.display(), self.path.display()))?;
        Ok(())
    }

    /// Record a user-edited title.
    pub fn set_title(&self, title: &str) -> Result<()> {
        self.append(&json!({"type": "title", "data": {"title": title}}))
    }

    /// Record the pinned flag.
    pub fn set_pinned(&self, pinned: bool) -> Result<()> {
        self.append(&json!({"type": "pin", "data": {"pinned": pinned}}))
    }

    /// Record the archived flag.
    pub fn set_archived(&self, archived: bool) -> Result<()> {
        self.append(&json!({"type": "archive", "data": {"archived": archived}}))
    }

    /// Remove the session file from disk.
    pub fn delete(&self) -> Result<()> {
        let _ = fs::remove_file(self.read_path());
        fs::remove_file(&self.path).with_context(|| format!("delete {}", self.path.display()))
    }

    /// 会话规模：轮数、步数、最近一次请求的 prompt tokens 与缓存命中。
    pub fn stats(&self) -> Value {
        let mut turns = 0usize;
        let mut steps = 0usize;
        let mut used = 0usize;
        let mut cache_hit = 0usize;
        for row in self.log() {
            match row.get("type").and_then(Value::as_str).unwrap_or_default() {
                "message" => match row.get("message").and_then(|m| m.get("role")).and_then(Value::as_str) {
                    Some("user") => turns += 1,
                    Some("assistant") => steps += 1,
                    _ => {}
                },
                "usage" => {
                    let data = row.get("data");
                    used = data.and_then(|d| d.get("used")).and_then(Value::as_u64).unwrap_or(0) as usize;
                    cache_hit = data.and_then(|d| d.get("cacheHit")).and_then(Value::as_u64).unwrap_or(0) as usize;
                }
                _ => {}
            }
        }
        json!({"turns": turns, "steps": steps, "used": used, "cacheHit": cache_hit})
    }

    /// Record one conversation message.
    pub fn record(&self, message: &Value) -> Result<()> {
        self.append(&json!({
            "type": "message",
            "message": message,
            "time": now_ms(),
        }))
    }
}

/// Permission knobs a session has recorded; `None` means "daemon default".
#[derive(Debug, Default, Clone, PartialEq, Eq)]
pub struct Knobs {
    /// 权限预设（read-only / workspace-write / danger-full-access）。
    pub preset: Option<String>,
    pub sandbox: Option<String>,
    pub approval: Option<String>,
    /// Agent 预设（standard / chat / cordis / custom-…），与权限预设无关。
    pub agent_preset: Option<String>,
}

/// One durable compaction: the summary plus the span it shadows.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Compaction {
    /// Log index of the `compaction` row itself.
    pub seq: usize,
    pub summary: String,
    /// Messages recorded before the checkpoint; the surface starts here.
    pub shadowed_through: usize,
    /// Messages the summary replaced.
    pub shadowed_items: usize,
    /// Approximate tokens the summary replaced.
    pub shadowed_tokens: usize,
    pub time: u64,
}

/// One parsed log row, with the projections the surface needs.
struct Row {
    index: usize,
    kind: String,
    value: Value,
    message: Option<Value>,
    compaction: Option<Compaction>,
}

impl Row {
    /// One `data` field as a string.
    fn data_string(&self, key: &str) -> Option<String> {
        self.value
            .get("data")
            .and_then(|data| data.get(key))
            .and_then(Value::as_str)
            .map(str::to_string)
    }
}

/// Workspace recorded in one session file's header, or an empty string.
fn workspace_of(path: &Path) -> String {
    let Ok(text) = fs::read_to_string(path) else { return String::new() };
    for line in text.lines().take(4) {
        let Ok(value) = serde_json::from_str::<Value>(line) else { continue };
        if value.get("type").and_then(Value::as_str) == Some("session") {
            return value
                .get("workspace")
                .and_then(Value::as_str)
                .unwrap_or_default()
                .to_string();
        }
    }
    String::new()
}

/// Title of one session file: its first user message, trimmed to one line.
fn title_of(path: &Path) -> String {
    let Ok(text) = fs::read_to_string(path) else { return "新会话".to_string() };
    for line in text.lines() {
        let Ok(value) = serde_json::from_str::<Value>(line) else { continue };
        if value.get("type").and_then(Value::as_str) != Some("message") {
            continue;
        }
        let Some(message) = value.get("message") else { continue };
        if message.get("role").and_then(Value::as_str) != Some("user") {
            continue;
        }
        let content = match message.get("content") {
            Some(Value::String(text)) => text.clone(),
            Some(Value::Array(parts)) => parts
                .iter()
                .filter_map(|part| part.get("text").and_then(Value::as_str))
                .collect::<Vec<_>>()
                .join(" "),
            _ => String::new(),
        };
        let trimmed = content.split_whitespace().collect::<Vec<_>>().join(" ");
        if trimmed.is_empty() {
            continue;
        }
        let mut title: String = trimmed.chars().take(40).collect();
        if trimmed.chars().count() > 40 {
            title.push('…');
        }
        return title;
    }
    "新会话".to_string()
}

fn chrono_like_now() -> String {
    let secs = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0);
    format!("{secs}")
}

#[cfg(test)]
mod tests {
    use super::*;

    fn session() -> Session {
        let nanos = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|d| d.as_nanos())
            .unwrap_or(0);
        let dir = std::env::temp_dir().join(format!("kilux-agent-session-{}-{nanos}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        Session::create(&dir, std::path::Path::new("/tmp")).unwrap()
    }

    #[test]
    fn surface_shadows_only_the_compacted_span() {
        let session = session();
        for text in ["one", "two", "three", "four"] {
            session.record(&json!({"role": "user", "content": text})).unwrap();
        }
        session
            .record_compaction(&Compaction {
                seq: 0,
                summary: "## Primary Request\n- keep going".to_string(),
                shadowed_through: 2,
                shadowed_items: 2,
                shadowed_tokens: 8,
                time: 1,
            })
            .unwrap();

        let surface = session.surface().unwrap();
        assert_eq!(surface.len(), 3);
        let head = surface[0]["content"].as_str().unwrap();
        assert!(head.contains("<compacted-summary>"));
        assert_eq!(surface[1]["content"], "three");
        assert_eq!(surface[2]["content"], "four");
        // Replay still sees every original message.
        assert_eq!(session.messages().unwrap().len(), 4);
    }

    #[test]
    fn a_second_compaction_shadows_from_the_first_boundary() {
        let session = session();
        for text in ["a", "b", "c", "d", "e"] {
            session.record(&json!({"role": "user", "content": text})).unwrap();
        }
        for (summary, through, items) in [("first", 2, 2), ("second", 4, 3)] {
            session
                .record_compaction(&Compaction {
                    seq: 0,
                    summary: summary.to_string(),
                    shadowed_through: through,
                    shadowed_items: items,
                    shadowed_tokens: 3,
                    time: 1,
                })
                .unwrap();
        }
        let surface = session.surface().unwrap();
        assert_eq!(surface.len(), 2);
        assert!(surface[0]["content"].as_str().unwrap().contains("second"));
        assert_eq!(surface[1]["content"], "e");
    }

    #[test]
    fn marking_read_does_not_make_the_session_unread() {
        let session = session();
        session.record(&json!({"role": "user", "content": "hi"})).unwrap();
        let now = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap()
            .as_millis() as u64;
        session.mark_read(now).unwrap();
        assert!(!session.unread());
        assert_eq!(session.last_read(), now);
    }

    #[test]
    fn output_after_mark_read_is_unread() {
        let session = session();
        session.record(&json!({"role": "user", "content": "hi"})).unwrap();
        let now = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap()
            .as_millis() as u64;
        session.mark_read(now).unwrap();
        session.record(&json!({"role": "assistant", "content": "done"})).unwrap();
        assert!(session.unread());
    }

    #[test]
    fn set_workspace_rewrites_only_the_header() {
        let nanos = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let home = std::env::temp_dir().join(format!("kilux-agent-workspace-{}-{nanos}", std::process::id()));
        let first = home.join("first");
        let second = home.join("second");
        std::fs::create_dir_all(&first).unwrap();
        std::fs::create_dir_all(&second).unwrap();
        let session = Session::create(&home, &first).unwrap();
        session.record(&json!({"role": "user", "content": "keep"})).unwrap();

        session.set_workspace(&second).unwrap();

        assert_eq!(session.workspace(&first), second);
        assert_eq!(session.log().len(), 2);
        assert_eq!(session.log()[1]["message"]["content"], "keep");
        let summary = Session::summaries(&home).unwrap().remove(0);
        assert_eq!(summary["workspace"], second.display().to_string());
    }

    #[test]
    fn knobs_fold_latest_values_and_ignore_unknown_rows() {
        let session = session();
        assert_eq!(session.knobs(), Knobs::default());
        session
            .append(&json!({"type": "sandbox/mode", "data": {"mode": "read-only"}}))
            .unwrap();
        session
            .append(&json!({"type": "permission/preset", "data": {"preset": "read-only"}}))
            .unwrap();
        session
            .append(&json!({"type": "sandbox/mode", "data": {"mode": "workspace-write"}}))
            .unwrap();
        let knobs = session.knobs();
        assert_eq!(knobs.sandbox.as_deref(), Some("workspace-write"));
        assert_eq!(knobs.preset.as_deref(), Some("read-only"));
        assert_eq!(knobs.approval, None);
    }

    #[test]
    fn compaction_lookup_by_seq_and_latest() {
        let session = session();
        session.record(&json!({"role": "user", "content": "x"})).unwrap();
        session
            .record_compaction(&Compaction {
                seq: 0,
                summary: "s".to_string(),
                shadowed_through: 1,
                shadowed_items: 1,
                shadowed_tokens: 1,
                time: 7,
            })
            .unwrap();
        let latest = session.latest_compaction().unwrap().expect("compaction");
        assert_eq!(latest.summary, "s");
        assert_eq!(latest.time, 7);
        let seq = latest.seq;
        let stored = session.compaction_at(seq).unwrap();
        assert_eq!(stored, Some(latest));
        assert_eq!(session.compaction_at(seq + 100).unwrap(), None);
    }
}
