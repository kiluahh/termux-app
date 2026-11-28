//! Permission presets: one sandbox mode plus one approval policy.
//!
//! Mirrors `@deepseek-ai/dsh-permission-presets`: the preset is durable
//! per-session intent (`permission/preset`), the two knobs are recorded as
//! their own whole-value events (`sandbox/mode`, `approval/policy`), and the
//! effective values are folded from the log over the daemon defaults. A
//! selection that matches no table entry is reported as `custom` instead of
//! failing.

use crate::config::Policy;
use crate::session::Session;
use anyhow::{bail, Result};
use serde_json::{json, Value};

/// How a gated action resolves when the sandbox cannot confine it.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Approval {
    /// Ask the user before the action runs.
    Ask,
    /// Run without asking.
    Never,
}

impl Approval {
    pub fn parse(value: &str) -> Approval {
        match value.trim().to_ascii_lowercase().as_str() {
            "never" => Approval::Never,
            _ => Approval::Ask,
        }
    }

    pub fn as_str(self) -> &'static str {
        match self {
            Approval::Ask => "ask",
            Approval::Never => "never",
        }
    }
}

/// One preset's knob bundle and client presentation.
#[derive(Debug, Clone, Copy)]
pub struct Preset {
    /// Preset key, also the value the UI submits.
    pub key: &'static str,
    pub sandbox: Policy,
    pub approval: Approval,
    /// Label the client shows; the raw key when absent.
    pub name: &'static str,
    pub description: &'static str,
}

/// `custom` is the derived not-a-preset state; it can never name a table entry.
pub const CUSTOM: &str = "custom";

/// The shipped preset table, in contribution order.
pub const PRESETS: &[Preset] = &[
    Preset {
        key: "read-only",
        sandbox: Policy::ReadOnly,
        approval: Approval::Ask,
        name: "read-only",
        description: "Read files and answer questions; every write and every shell command needs approval.",
    },
    Preset {
        key: "workspace-write",
        sandbox: Policy::WorkspaceWrite,
        approval: Approval::Ask,
        name: "workspace-write",
        description: "Write inside the workspace; shell commands need approval.",
    },
    Preset {
        key: "danger-full-access",
        sandbox: Policy::DangerFullAccess,
        approval: Approval::Never,
        name: "danger-full-access",
        description: "Full file access without approval prompts.",
    },
];

/// One preset by key.
pub fn preset(key: &str) -> Option<&'static Preset> {
    PRESETS.iter().find(|preset| preset.key == key)
}

/// The preset the daemon starts new sessions from.
pub fn default_preset(cfg: &crate::config::Config) -> &'static str {
    derive(cfg.default_sandbox, cfg.default_approval).0
}

/// Effective knob values for one session, plus the preset name they match.
#[derive(Debug, Clone, Copy)]
pub struct Access {
    pub sandbox: Policy,
    pub approval: Approval,
    /// Matching preset key, or [`CUSTOM`].
    pub preset: &'static str,
}

impl Access {
    /// Whether a gated action may run without asking the user.
    pub fn auto_allow(&self, cfg: &crate::config::Config) -> bool {
        cfg.auto_yes || self.approval == Approval::Never
    }
}

/// Fold a session's recorded knobs over the daemon defaults.
pub fn current(cfg: &crate::config::Config, session: &Session) -> Access {
    let knobs = session.knobs();
    let sandbox = knobs
        .sandbox
        .as_deref()
        .map(Policy::parse)
        .unwrap_or(cfg.default_sandbox);
    let approval = knobs
        .approval
        .as_deref()
        .map(Approval::parse)
        .unwrap_or(cfg.default_approval);
    let deriver = knobs.preset.as_deref().and_then(preset);
    let (preset, sandbox, approval) = match deriver {
        // A still-matching last selection wins shared-bundle ties.
        Some(chosen) if chosen.sandbox == sandbox && chosen.approval == approval => {
            (chosen.key, sandbox, approval)
        }
        _ => derive(sandbox, approval),
    };
    Access { sandbox, approval, preset }
}

/// Resolve the preset matching one knob pair, or [`CUSTOM`].
fn derive(sandbox: Policy, approval: Approval) -> (&'static str, Policy, Approval) {
    for preset in PRESETS {
        if preset.sandbox == sandbox && preset.approval == approval {
            return (preset.key, sandbox, approval);
        }
    }
    (CUSTOM, sandbox, approval)
}

/// Record a preset switch through its durable identity and canonical knobs.
/// Selecting the effective preset again appends nothing.
pub fn set(cfg: &crate::config::Config, session: &Session, key: &str) -> Result<Access> {
    let Some(spec) = preset(key) else {
        bail!(
            "unknown preset \"{key}\" (available: {})",
            PRESETS.iter().map(|preset| preset.key).collect::<Vec<_>>().join(", ")
        )
    };
    let before = current(cfg, session);
    if before.preset != spec.key {
        session.append(&json!({"type": "permission/preset", "data": {"preset": spec.key}}))?;
    }
    if before.sandbox != spec.sandbox {
        session.append(&json!({"type": "sandbox/mode", "data": {"mode": spec.sandbox.as_str()}}))?;
    }
    if before.approval != spec.approval {
        session.append(&json!({"type": "approval/policy", "data": {"policy": spec.approval.as_str()}}))?;
    }
    Ok(Access { sandbox: spec.sandbox, approval: spec.approval, preset: spec.key })
}

/// The process catalog the client renders: selectable options in declaration
/// order plus the configured default.
pub fn catalog(cfg: &crate::config::Config) -> Value {
    let options: Vec<Value> = PRESETS
        .iter()
        .map(|preset| {
            json!({
                "value": preset.key,
                "name": preset.name,
                "description": preset.description,
            })
        })
        .collect();
    json!({
        "options": options,
        "defaultOptions": options,
        "defaultPreset": default_preset(cfg),
    })
}

/// The option a client renders for one value, including derived `custom`.
#[allow(dead_code)]
pub fn option(key: &str) -> Value {
    match preset(key) {
        Some(preset) => json!({
            "value": preset.key,
            "name": preset.name,
            "description": preset.description,
        }),
        None => json!({
            "value": CUSTOM,
            "name": "Custom",
            "description": "Current sandbox and approval settings do not match a preset.",
        }),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::config::Config;

    fn config() -> Config {
        Config::for_tests()
    }

    #[test]
    fn derives_each_shipped_preset() {
        for preset in PRESETS {
            let (key, _, _) = derive(preset.sandbox, preset.approval);
            assert_eq!(key, preset.key);
        }
    }

    #[test]
    fn reports_custom_for_an_unmatched_pair() {
        let (key, _, _) = derive(Policy::DangerFullAccess, Approval::Ask);
        assert_eq!(key, CUSTOM);
        assert_eq!(option(CUSTOM)["name"], "Custom");
    }

    #[test]
    fn records_only_the_knobs_that_change() {
        let dir = std::env::temp_dir().join(format!("kilux-agent-perm-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let cfg = config();
        let session = Session::create(&dir, std::path::Path::new("/tmp")).unwrap();

        let access = set(&cfg, &session, "workspace-write").unwrap();
        assert_eq!(access.preset, "workspace-write");
        assert_eq!(access.sandbox, Policy::WorkspaceWrite);
        // Daemon defaults already are workspace-write + ask: nothing recorded.
        assert_eq!(session.knobs(), Default::default());

        set(&cfg, &session, "danger-full-access").unwrap();
        let folded = current(&cfg, &session);
        assert_eq!(folded.preset, "danger-full-access");
        assert_eq!(folded.sandbox, Policy::DangerFullAccess);
        assert_eq!(folded.approval, Approval::Never);

        set(&cfg, &session, "read-only").unwrap();
        assert_eq!(current(&cfg, &session).sandbox, Policy::ReadOnly);
    }
}
