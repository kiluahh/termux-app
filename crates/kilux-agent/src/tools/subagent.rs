//! `subagent` tool: run one task in a fresh child kilux-agent process.
//!
//! The child is this same binary with `run --yes --quiet`. Its workspace is
//! pinned through `KILUX_WORKSPACE`; the parent's permission knobs are inherited unchanged.
//! Nesting is capped by `KILUX_SUBAGENT_DEPTH`.

use crate::config::Config;
use crate::permission::Access;
use anyhow::{bail, Context, Result};
use serde_json::{json, Value};
use std::path::{Path, PathBuf};
use std::time::Duration;

/// Maximum subagent depth. The root agent is depth 0, its child depth 1.
pub(crate) const MAX_SUBAGENT_DEPTH: usize = 2;
/// Wall-clock budget for one child run.
const SUBAGENT_TIMEOUT: Duration = Duration::from_secs(300);
/// How much child stdout is handed back to the model.
const MAX_STDOUT_CHARS: usize = 30_000;
/// Child stdout budget for this tool, below the global per-call truncation.
const CHILD_MAX_STEPS: usize = 20;

pub fn schema() -> Value {
    super::schema(
        "subagent",
        "Delegate one self-contained task to a fresh kilux-agent subagent and return its final output. Use it for work that would otherwise flood this conversation with noise. The subagent inherits the current policy and workspace.",
        json!({
            "task": {"type": "string", "description": "Complete, self-contained instructions for the subagent."},
            "cwd": {"type": "string", "description": "Optional working directory, relative to the workspace and inside it."}
        }),
        &["task"],
    )
}

/// Run `args.task` in a child process and render its exit status and output.
pub async fn run(cfg: &Config, args: &Value, access: Access) -> Result<String> {
    let task = args
        .get("task")
        .and_then(Value::as_str)
        .ok_or_else(|| anyhow::anyhow!("missing `task`"))?;
    if task.trim().is_empty() {
        bail!("`task` must not be empty");
    }

    let depth = current_depth();
    check_depth(depth)?;

    let workspace = resolve_cwd(cfg, args.get("cwd").and_then(Value::as_str))?;
    let exe = std::env::current_exe().context("locate current kilux-agent binary")?;
    let max_steps = cfg.max_steps.min(CHILD_MAX_STEPS);

    let child = tokio::process::Command::new(&exe)
        .arg("run")
        .arg("--yes")
        .arg("--quiet")
        .arg(task)
        .current_dir(&workspace)
        .env("KILUX_WORKSPACE", &workspace)
        .env("KILUX_MAX_STEPS", max_steps.to_string())
        .env("KILUX_SUBAGENT_DEPTH", (depth + 1).to_string())
        // The child inherits the parent's folded knobs, not the profile default.
        .env("KILUX_POLICY", access.sandbox.as_str())
        .env("KILUX_APPROVAL", "never")
        .stdin(std::process::Stdio::null())
        .output();

    let output = match tokio::time::timeout(SUBAGENT_TIMEOUT, child).await {
        Err(_) => bail!("subagent timed out after {}s", SUBAGENT_TIMEOUT.as_secs()),
        Ok(Err(err)) => bail!("spawn subagent {}: {err}", exe.display()),
        Ok(Ok(output)) => output,
    };

    let stdout = String::from_utf8_lossy(&output.stdout);
    let stderr = String::from_utf8_lossy(&output.stderr);
    let code = output.status.code().unwrap_or(-1);

    let mut rendered = format!(
        "[subagent exit {code}]\n{}",
        truncate_chars(stdout.trim_end(), MAX_STDOUT_CHARS)
    );
    if !stderr.trim().is_empty() {
        rendered.push_str("\n[stderr]\n");
        rendered.push_str(stderr.trim_end());
    }
    Ok(rendered)
}

/// Current nesting depth, set by the parent through `KILUX_SUBAGENT_DEPTH`.
pub(crate) fn current_depth() -> usize {
    std::env::var("KILUX_SUBAGENT_DEPTH")
        .ok()
        .and_then(|value| value.trim().parse().ok())
        .unwrap_or(0)
}

/// Pure guard so the depth rule can be tested without spawning anything.
pub(crate) fn check_depth(depth: usize) -> Result<()> {
    if depth >= MAX_SUBAGENT_DEPTH {
        bail!("subagent nesting limit reached (depth {depth} >= {MAX_SUBAGENT_DEPTH})");
    }
    Ok(())
}

/// Resolve an optional `cwd` against the workspace and keep it fenced in.
fn resolve_cwd(cfg: &Config, raw: Option<&str>) -> Result<PathBuf> {
    let Some(raw) = raw.map(str::trim).filter(|value| !value.is_empty()) else {
        return Ok(cfg.workspace.clone());
    };
    let candidate = Path::new(raw);
    let joined = if candidate.is_absolute() {
        candidate.to_path_buf()
    } else {
        cfg.workspace.join(candidate)
    };
    let resolved = std::fs::canonicalize(&joined)
        .with_context(|| format!("resolve subagent cwd {}", joined.display()))?;
    if !resolved.starts_with(&cfg.workspace) {
        bail!(
            "subagent cwd {} is outside the workspace {}",
            resolved.display(),
            cfg.workspace.display()
        );
    }
    if !resolved.is_dir() {
        bail!("subagent cwd {} is not a directory", resolved.display());
    }
    Ok(resolved)
}

/// Cut `text` to at most `max` characters, noting how much was dropped.
fn truncate_chars(text: &str, max: usize) -> String {
    let total = text.chars().count();
    if total <= max {
        return text.to_string();
    }
    let kept: String = text.chars().take(max).collect();
    format!("{kept}\n…[truncated {} chars]", total - max)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn depth_limit_is_two() {
        assert!(check_depth(0).is_ok());
        assert!(check_depth(1).is_ok());
        assert!(check_depth(2).is_err());
        assert!(check_depth(3).is_err());
    }

    #[test]
    fn depth_error_mentions_nesting_limit() {
        let err = check_depth(2).unwrap_err().to_string();
        assert!(
            err.contains("subagent nesting limit reached"),
            "unexpected message: {err}"
        );
    }

    #[test]
    fn truncates_child_output_by_chars() {
        let text = truncate_chars("abcdef", 3);
        assert!(text.starts_with("abc"));
        assert!(text.contains("truncated 3 chars"));
    }
}
