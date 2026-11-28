//! Kiluxd configuration: `~/.kilux/config.toml` plus environment overrides.

use anyhow::{Context, Result};
use std::path::{Path, PathBuf};

/// File-effect sandbox mode. Mirrors the three modes the UI exposes.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Policy {
    /// Reads only; every write or command is denied.
    ReadOnly,
    /// Writes are confined to the workspace root; commands need approval.
    WorkspaceWrite,
    /// No confinement and no approval prompts.
    DangerFullAccess,
}

impl Policy {
    pub fn parse(value: &str) -> Policy {
        match value.trim().to_ascii_lowercase().as_str() {
            "read-only" | "readonly" | "ro" => Policy::ReadOnly,
            "danger-full-access" | "danger" | "full" => Policy::DangerFullAccess,
            _ => Policy::WorkspaceWrite,
        }
    }

    pub fn as_str(self) -> &'static str {
        match self {
            Policy::ReadOnly => "read-only",
            Policy::WorkspaceWrite => "workspace-write",
            Policy::DangerFullAccess => "danger-full-access",
        }
    }
}

/// Effective runtime configuration.
#[derive(Debug, Clone)]
pub struct Config {
    pub home: PathBuf,
    pub base_url: String,
    pub model: String,
    pub api_key: String,
    pub max_steps: usize,
    pub workspace: PathBuf,
    /// Sandbox mode a session starts from when the log records no override.
    pub default_sandbox: Policy,
    /// Approval policy a session starts from when the log records no override.
    pub default_approval: crate::permission::Approval,
    /// Auto-approve every gated action (non-interactive runs).
    pub auto_yes: bool,
    /// Model context window, which sets the compaction threshold.
    pub context_window: usize,
    /// Output tokens the provider reserves from the same window.
    pub max_output_tokens: usize,
    /// Request pressure at which automatic compaction runs.
    pub compact_threshold_ratio: f64,
    /// Recent tail kept verbatim, as a fraction of the context window.
    pub compact_retain_ratio: f64,
    /// Whether the turn loop compacts on its own.
    pub compact_auto: bool,
    /// Directory holding the built frontend; `serve` hosts it at `/`.
    pub ui_dir: PathBuf,
}

#[derive(Debug, Default, serde::Deserialize)]
struct FileConfig {
    #[serde(default)]
    provider: ProviderSection,
    #[serde(default)]
    agent: AgentSection,
    #[serde(default)]
    policy: PolicySection,
    #[serde(default)]
    context: ContextSection,
}

#[derive(Debug, Default, serde::Deserialize)]
struct ProviderSection {
    base_url: Option<String>,
    model: Option<String>,
    api_key: Option<String>,
}

#[derive(Debug, Default, serde::Deserialize)]
struct AgentSection {
    max_steps: Option<usize>,
    workspace: Option<String>,
}

#[derive(Debug, Default, serde::Deserialize)]
struct PolicySection {
    mode: Option<String>,
    approval: Option<String>,
}

#[derive(Debug, Default, serde::Deserialize)]
struct ContextSection {
    window: Option<usize>,
    max_output_tokens: Option<usize>,
    compact_threshold_ratio: Option<f64>,
    compact_retain_ratio: Option<f64>,
    compact_auto: Option<bool>,
}

pub(crate) fn home_dir() -> PathBuf {
    std::env::var_os("HOME")
        .map(PathBuf::from)
        .unwrap_or_else(|| PathBuf::from("/data/data/com.termux/files/home"))
}

impl Config {
    /// Load configuration, creating `~/.kilux` when absent.
    pub fn load() -> Result<Config> {
        let home = home_dir();
        let dir = home.join(".kilux");
        std::fs::create_dir_all(&dir).with_context(|| format!("create {}", dir.display()))?;
        let path = dir.join("config.toml");
        let file: FileConfig = if path.exists() {
            let text = std::fs::read_to_string(&path)
                .with_context(|| format!("read {}", path.display()))?;
            toml::from_str(&text).with_context(|| format!("parse {}", path.display()))?
        } else {
            FileConfig::default()
        };

        let workspace = std::env::var("KILUX_WORKSPACE")
            .ok()
            .or(file.agent.workspace)
            .map(PathBuf::from)
            .unwrap_or_else(|| home.join("kilux-workspace"));
        std::fs::create_dir_all(&workspace)
            .with_context(|| format!("create workspace {}", workspace.display()))?;
        let workspace = std::fs::canonicalize(&workspace).unwrap_or(workspace);

        let base_url = std::env::var("KILUX_BASE_URL")
            .ok()
            .or(file.provider.base_url)
            .unwrap_or_else(|| "https://api.deepseek.com/v1".to_string());
        let model = std::env::var("KILUX_MODEL")
            .ok()
            .or(file.provider.model)
            .unwrap_or_else(|| "deepseek-chat".to_string());
        let api_key = std::env::var("DEEPSEEK_API_KEY")
            .ok()
            .or(file.provider.api_key)
            .unwrap_or_default();
        let max_steps = std::env::var("KILUX_MAX_STEPS")
            .ok()
            .and_then(|v| v.parse().ok())
            .or(file.agent.max_steps)
            .unwrap_or(50);
        let default_sandbox = Policy::parse(
            &std::env::var("KILUX_POLICY")
                .ok()
                .or(file.policy.mode)
                .unwrap_or_else(|| "workspace-write".to_string()),
        );
        let default_approval = crate::permission::Approval::parse(
            &std::env::var("KILUX_APPROVAL")
                .ok()
                .or(file.policy.approval)
                .unwrap_or_else(|| "ask".to_string()),
        );
        let context_window = std::env::var("KILUX_CONTEXT_WINDOW")
            .ok()
            .and_then(|value| value.parse().ok())
            .or(file.context.window)
            .unwrap_or(131_072);
        let max_output_tokens = std::env::var("KILUX_MAX_OUTPUT_TOKENS")
            .ok()
            .and_then(|value| value.parse().ok())
            .or(file.context.max_output_tokens)
            .unwrap_or(8_192);

        Ok(Config {
            home,
            base_url,
            model,
            api_key,
            max_steps,
            workspace,
            default_sandbox,
            default_approval,
            auto_yes: false,
            context_window,
            max_output_tokens,
            compact_threshold_ratio: file.context.compact_threshold_ratio.unwrap_or(0.8),
            compact_retain_ratio: file.context.compact_retain_ratio.unwrap_or(0.16),
            compact_auto: file.context.compact_auto.unwrap_or(true),
            ui_dir: std::env::var("KILUX_UI_DIR")
                .ok()
                .map(PathBuf::from)
                .unwrap_or_else(|| dir.join("ui")),
        })
    }

    /// Configuration for unit tests: a temp home, no key, defaults elsewhere.
    #[cfg(test)]
    pub fn for_tests() -> Config {
        let nanos = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|d| d.as_nanos())
            .unwrap_or(0);
        let home = std::env::temp_dir().join(format!("kilux-agent-test-{}-{nanos}", std::process::id()));
        let workspace = home.join("workspace");
        let _ = std::fs::create_dir_all(&workspace);
        Config {
            home: home.clone(),
            base_url: "http://127.0.0.1:1/v1".to_string(),
            model: "deepseek-v4.1-flash".to_string(),
            api_key: String::new(),
            max_steps: 4,
            workspace,
            default_sandbox: Policy::WorkspaceWrite,
            default_approval: crate::permission::Approval::Ask,
            auto_yes: false,
            context_window: 131_072,
            max_output_tokens: 8_192,
            compact_threshold_ratio: 0.8,
            compact_retain_ratio: 0.16,
            compact_auto: true,
            ui_dir: home.join("ui"),
        }
    }

    /// Directory holding sessions, logs and the config file.
    pub fn state_dir(&self) -> PathBuf {
        self.home.join(".kilux")
    }

    /// Whether `path` stays inside the workspace.
    #[allow(dead_code)]
    pub fn inside_workspace(&self, path: &Path) -> bool {
        path.starts_with(&self.workspace)
    }
}
