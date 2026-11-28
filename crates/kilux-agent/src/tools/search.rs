//! Search tools: `glob` for names and `grep` for content.

use crate::config::Config;
use anyhow::{Context, Result};
use globset::{Glob, GlobSetBuilder};
use ignore::WalkBuilder;
use regex::Regex;
use serde_json::{json, Value};
use std::path::PathBuf;

const SKIP_DIRS: [&str; 6] = [".git", "node_modules", "target", ".gradle", "build", ".venv"];

pub fn glob_schema() -> Value {
    super::schema(
        "glob",
        "Find files whose path matches a glob pattern (e.g. `**/*.rs`, `src/*.ts`). Returns workspace-relative paths.",
        json!({
            "pattern": {"type": "string", "description": "Glob pattern matched against workspace-relative paths."},
            "path": {"type": "string", "description": "Optional directory to search under (default: workspace root)."},
            "limit": {"type": "integer", "description": "Maximum results (default 200)."}
        }),
        &["pattern"],
    )
}

pub fn grep_schema() -> Value {
    super::schema(
        "grep",
        "Search file contents with a regular expression and return matching lines as `path:line: text`.",
        json!({
            "pattern": {"type": "string", "description": "Rust/PCRE-style regular expression."},
            "path": {"type": "string", "description": "Optional directory to search under (default: workspace root)."},
            "include": {"type": "string", "description": "Optional glob filter for file names, e.g. `*.rs`."},
            "limit": {"type": "integer", "description": "Maximum matching lines (default 200)."}
        }),
        &["pattern"],
    )
}

fn root_of(cfg: &Config, args: &Value) -> Result<PathBuf> {
    match args.get("path").and_then(Value::as_str) {
        Some(raw) => super::fs::resolve(cfg, raw, crate::config::Policy::DangerFullAccess),
        None => Ok(cfg.workspace.clone()),
    }
}

fn walker(root: &PathBuf) -> WalkBuilder {
    let mut builder = WalkBuilder::new(root);
    builder
        .hidden(true)
        .git_ignore(true)
        .git_global(false)
        .git_exclude(true)
        .follow_links(false);
    builder
}

pub fn glob(cfg: &Config, args: &Value) -> Result<String> {
    let pattern = args
        .get("pattern")
        .and_then(Value::as_str)
        .ok_or_else(|| anyhow::anyhow!("missing `pattern`"))?;
    let root = root_of(cfg, args)?;
    let limit = args.get("limit").and_then(Value::as_u64).unwrap_or(200).min(2000) as usize;

    let glob = Glob::new(pattern).context("invalid glob pattern")?;
    let mut set = GlobSetBuilder::new();
    set.add(glob);
    let set = set.build().context("build glob set")?;

    let mut hits = Vec::new();
    for entry in walker(&root).build().flatten() {
        if the_dir_is_skipped(&entry) {
            continue;
        }
        if !entry.file_type().map(|t| t.is_file()).unwrap_or(false) {
            continue;
        }
        let path = entry.path();
        let relative = path.strip_prefix(&cfg.workspace).unwrap_or(path);
        if set.is_match(relative) {
            hits.push(relative.display().to_string());
            if hits.len() >= limit {
                break;
            }
        }
    }
    if hits.is_empty() {
        return Ok("no files matched".to_string());
    }
    hits.sort();
    Ok(hits.join("\n"))
}

pub fn grep(cfg: &Config, args: &Value) -> Result<String> {
    let pattern = args
        .get("pattern")
        .and_then(Value::as_str)
        .ok_or_else(|| anyhow::anyhow!("missing `pattern`"))?;
    let root = root_of(cfg, args)?;
    let include = args.get("include").and_then(Value::as_str);
    let limit = args.get("limit").and_then(Value::as_u64).unwrap_or(200).min(2000) as usize;
    let regex = Regex::new(pattern).context("invalid regex")?;

    let include_set = match include {
        Some(pat) => {
            let mut builder = GlobSetBuilder::new();
            builder.add(Glob::new(pat).context("invalid include glob")?);
            Some(builder.build().context("build include set")?)
        }
        None => None,
    };

    let mut out = Vec::new();
    for entry in walker(&root).build().flatten() {
        if the_dir_is_skipped(&entry) {
            continue;
        }
        if !entry.file_type().map(|t| t.is_file()).unwrap_or(false) {
            continue;
        }
        let path = entry.path();
        if let Some(set) = &include_set {
            let name = path.file_name().map(|n| n.to_string_lossy().to_string()).unwrap_or_default();
            if !set.is_match(&name) {
                continue;
            }
        }
        let Ok(metadata) = std::fs::metadata(path) else { continue };
        if metadata.len() > 2_000_000 {
            continue;
        }
        let Ok(text) = std::fs::read_to_string(path) else { continue };
        let relative = path.strip_prefix(&cfg.workspace).unwrap_or(path).display().to_string();
        for (index, line) in text.lines().enumerate() {
            if regex.is_match(line) {
                out.push(format!("{relative}:{}: {}", index + 1, line.trim_end()));
                if out.len() >= limit {
                    break;
                }
            }
        }
        if out.len() >= limit {
            break;
        }
    }
    if out.is_empty() {
        return Ok("no matches".to_string());
    }
    Ok(out.join("\n"))
}

fn the_dir_is_skipped(entry: &ignore::DirEntry) -> bool {
    let is_dir = entry.file_type().map(|t| t.is_dir()).unwrap_or(false);
    if !is_dir {
        return false;
    }
    let name = entry.file_name().to_string_lossy();
    SKIP_DIRS.contains(&name.as_ref())
}
