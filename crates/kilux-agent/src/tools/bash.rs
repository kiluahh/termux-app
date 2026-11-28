//! `bash` tool: run one shell command inside the workspace.

use crate::config::{Config, Policy};
use super::Escalation;
use anyhow::{bail, Result};
use serde_json::{json, Value};
use std::time::Duration;

pub fn schema() -> Value {
    super::schema(
        "bash",
        "Run a bash command inside the workspace and return its stdout, stderr and exit code. Use it for shell commands, scripts, package checks and other shell work.",
        json!({
            "command": {"type": "string", "description": "Shell command to run with `bash -lc`."},
            "timeout_ms": {"type": "integer", "description": "Optional timeout in milliseconds (default 120000)."}
        }),
        &["command"],
    )
}

pub async fn run(cfg: &Config, args: &Value, sandbox: Policy) -> Result<String> {
    let command = args
        .get("command")
        .and_then(Value::as_str)
        .ok_or_else(|| anyhow::anyhow!("missing `command`"))?;
    let timeout_ms = args
        .get("timeout_ms")
        .and_then(Value::as_u64)
        .unwrap_or(120_000)
        .min(600_000);

    // A shell command cannot be confined on Android (no seccomp/landlock for
    // an unprivileged app), so any sandbox narrower than full access is a
    // reason to ask rather than a promise to contain.
    match sandbox {
        Policy::DangerFullAccess => {}
        Policy::ReadOnly => {
            return Err(Escalation::new(
                "the read-only sandbox cannot run shell commands; approve to run it with full access",
            ))
        }
        Policy::WorkspaceWrite => {
            return Err(Escalation::new(format!(
                "the workspace-write sandbox cannot confine `{command}`; approve to run it with full access",
            )))
        }
    }

    let mut process = tokio::process::Command::new("bash");
    process
        .arg("-lc")
        .arg(command)
        .current_dir(&cfg.workspace)
        .stdin(std::process::Stdio::null())
        .kill_on_drop(true);
    let child = process.output();

    let output = match tokio::time::timeout(Duration::from_millis(timeout_ms), child).await {
        Err(_) => bail!("command timed out after {timeout_ms}ms"),
        Ok(Err(err)) => bail!("spawn bash: {err}"),
        Ok(Ok(output)) => output,
    };

    let stdout = String::from_utf8_lossy(&output.stdout);
    let stderr = String::from_utf8_lossy(&output.stderr);
    let code = output.status.code().unwrap_or(-1);
    let mut rendered = String::new();
    if !stdout.trim().is_empty() {
        rendered.push_str(stdout.trim_end());
        rendered.push('\n');
    }
    if !stderr.trim().is_empty() {
        rendered.push_str("[stderr]\n");
        rendered.push_str(stderr.trim_end());
        rendered.push('\n');
    }
    rendered.push_str(&format!("[exit {code}]"));
    Ok(rendered)
}

