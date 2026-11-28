//! File tools: read, write and exact-match edit, fenced to the workspace.

use crate::config::{Config, Policy};
use super::Escalation;
use anyhow::{bail, Context, Result};
use serde_json::{json, Value};
use std::path::{Component, Path, PathBuf};

pub fn read_schema() -> Value {
    super::schema(
        "read",
        "Read a text file and return it with line numbers.",
        json!({
            "path": {"type": "string", "description": "File path, absolute or relative to the workspace."},
            "offset": {"type": "integer", "description": "1-based first line to return."},
            "limit": {"type": "integer", "description": "Maximum number of lines (default 2000)."}
        }),
        &["path"],
    )
}

pub fn write_schema() -> Value {
    super::schema(
        "write",
        "Create or overwrite a text file, creating parent directories as needed.",
        json!({
            "path": {"type": "string", "description": "File path inside the workspace."},
            "content": {"type": "string", "description": "Full file content."}
        }),
        &["path", "content"],
    )
}

pub fn edit_schema() -> Value {
    super::schema(
        "edit",
        "Replace exactly one occurrence of `old_string` with `new_string` in a file. Fails when old_string is missing or ambiguous.",
        json!({
            "path": {"type": "string", "description": "File path inside the workspace."},
            "old_string": {"type": "string", "description": "Exact text to replace, including indentation."},
            "new_string": {"type": "string", "description": "Replacement text."},
            "replace_all": {"type": "boolean", "description": "Replace every occurrence instead of exactly one."}
        }),
        &["path", "old_string", "new_string"],
    )
}

pub fn read(cfg: &Config, args: &Value, _sandbox: Policy) -> Result<String> {
    // Reading is never gated: every sandbox mode permits it, matching DSH.
    let path = resolve(cfg, required_str(args, "path")?, Policy::DangerFullAccess)?;
    let text = std::fs::read_to_string(&path)
        .with_context(|| format!("read {}", path.display()))
        .unwrap_or_else(|err| format!("ERROR: {err:#}"));
    let offset = args.get("offset").and_then(Value::as_u64).unwrap_or(1).max(1) as usize;
    let limit = args.get("limit").and_then(Value::as_u64).unwrap_or(2000).min(5000) as usize;
    let mut out = String::new();
    for (index, line) in text.lines().enumerate() {
        let number = index + 1;
        if number < offset || number >= offset + limit {
            continue;
        }
        out.push_str(&format!("{number:>6}| {line}\n"));
    }
    if out.is_empty() {
        out.push_str(&format!("[empty or offset past end: {} lines]\n", text.lines().count()));
    }
    Ok(out)
}

pub fn write(cfg: &Config, args: &Value, sandbox: Policy) -> Result<String> {
    if sandbox == Policy::ReadOnly {
        return Err(Escalation::new("the read-only sandbox forbids writes; approve to write with full access"));
    }
    let path = resolve(cfg, required_str(args, "path")?, sandbox)?;
    let content = required_str(args, "content")?;
    if let Some(parent) = path.parent() {
        std::fs::create_dir_all(parent).with_context(|| format!("create {}", parent.display()))?;
    }
    std::fs::write(&path, content).with_context(|| format!("write {}", path.display()))?;
    Ok(format!("wrote {} bytes to {}", content.len(), path.display()))
}

pub fn edit(cfg: &Config, args: &Value, sandbox: Policy) -> Result<String> {
    if sandbox == Policy::ReadOnly {
        return Err(Escalation::new("the read-only sandbox forbids edits; approve to edit with full access"));
    }
    let path = resolve(cfg, required_str(args, "path")?, sandbox)?;
    let old = required_str(args, "old_string")?;
    let new = required_str(args, "new_string")?;
    let replace_all = args.get("replace_all").and_then(Value::as_bool).unwrap_or(false);
    let text = std::fs::read_to_string(&path)
        .with_context(|| format!("read {}", path.display()))?;
    let count = text.matches(old).count();
    if count == 0 {
        bail!("old_string not found in {}", path.display());
    }
    if count > 1 && !replace_all {
        bail!("old_string occurs {count} times; pass replace_all=true or add context");
    }
    let updated = if replace_all {
        text.replace(old, new)
    } else {
        text.replacen(old, new, 1)
    };
    std::fs::write(&path, updated).with_context(|| format!("write {}", path.display()))?;
    Ok(format!("edited {} ({count} match(es))", path.display()))
}

fn required_str<'a>(args: &'a Value, key: &str) -> Result<&'a str> {
    args.get(key)
        .and_then(Value::as_str)
        .ok_or_else(|| anyhow::anyhow!("missing `{key}`"))
}

/// Resolve a tool path against the workspace and enforce the fence.
pub fn resolve(cfg: &Config, raw: &str, sandbox: Policy) -> Result<PathBuf> {
    let candidate = PathBuf::from(raw);
    let absolute = if candidate.is_absolute() {
        candidate
    } else {
        cfg.workspace.join(candidate)
    };
    let mut normalized = PathBuf::new();
    for component in absolute.components() {
        match component {
            Component::ParentDir => {
                normalized.pop();
            }
            Component::CurDir => {}
            other => normalized.push(other.as_os_str()),
        }
    }
    if sandbox != Policy::DangerFullAccess && !normalized.starts_with(&cfg.workspace) {
        return Err(Escalation::new(format!(
            "path {} is outside the workspace {}; approve to write there with full access",
            normalized.display(),
            cfg.workspace.display()
        )));
    }
    Ok(normalized)
}

#[allow(dead_code)]
fn is_within(root: &Path, path: &Path) -> bool {
    path.starts_with(root)
}
