//! The approval gate: how a sandbox refusal becomes a user decision.
//!
//! `serve` answers through the UI (`POST /v1/approvals`), `run` asks on the
//! terminal, and `--yes` never asks at all. The turn loop only sees a
//! `Gate`, so it does not care which of them is mounted.

use futures_util::future::BoxFuture;
use std::sync::Arc;

/// One gated action waiting for an answer.
#[derive(Debug, Clone, serde::Serialize, serde::Deserialize)]
pub struct ApprovalRequest {
    pub id: String,
    /// Tool the model called.
    pub tool: String,
    /// Raw JSON arguments, as the model sent them.
    pub args: String,
    /// Why the standing sandbox could not run it.
    pub reason: String,
}

/// Answer one request; `true` runs the action with full access.
pub type Gate = Arc<dyn Fn(ApprovalRequest) -> BoxFuture<'static, bool> + Send + Sync>;

/// Approve everything, for `--yes` and for a child that inherits full access.
pub fn auto() -> Gate {
    Arc::new(|_request| Box::pin(async { true }))
}

/// Ask on the terminal; an unreadable stdin denies.
pub fn console() -> Gate {
    Arc::new(|request| {
        Box::pin(async move {
            eprintln!("\n── approval ──────────────────────────────");
            eprintln!("tool   {}", request.tool);
            eprintln!("args   {}", request.args);
            eprintln!("reason {}", request.reason);
            eprintln!("Run it with full access? [y]es / [N]o: ");
            let answer = tokio::task::spawn_blocking(|| {
                let mut line = String::new();
                let _ = std::io::stdin().read_line(&mut line);
                line
            })
            .await
            .unwrap_or_default();
            matches!(answer.trim(), "y" | "Y" | "yes" | "a" | "A")
        })
    })
}
